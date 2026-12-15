package dev.latch.browser.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.mutableIntStateOf
import java.util.concurrent.Executors

data class HistoryEntry(val url: String, val title: String, val visits: Int, val lastVisit: Long)

/** Simple SQLite browsing history. Writes go to a single background thread. */
object HistoryStore {
    private lateinit var appContext: Context
    private val helpers = HashMap<String, SQLiteOpenHelper>()
    private val io = Executors.newSingleThreadExecutor()

    /** Bumped whenever history changes so Compose screens can refresh. */
    val version = mutableIntStateOf(0)

    fun init(ctx: Context) {
        if (::appContext.isInitialized) return
        appContext = ctx.applicationContext
        helper("default")
    }

    private fun fileName(profileId: String): String =
        if (profileId == "default") "history.db" else "history_${profileId.filter { it.isLetterOrDigit() || it == '-' }}.db"

    private fun helper(profileId: String = Prefs.activeProfileId): SQLiteOpenHelper = synchronized(helpers) {
        helpers.getOrPut(profileId) {
            val filename = fileName(profileId)
            object : SQLiteOpenHelper(appContext, filename, null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE history(url TEXT PRIMARY KEY, title TEXT, visits INTEGER, last INTEGER)")
                db.execSQL("CREATE INDEX idx_last ON history(last)")
            }

            override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}
            }.also { it.setWriteAheadLoggingEnabled(true) }
        }
    }

    private fun bump() { sitesStale = true; android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ } }

    // ---------------------------------------------------------------- address completion
    //
    // The sites you actually go to, best first, kept in memory so that finishing an address as it's typed is
    // a scan of a short list and never a database query per keystroke. A site's weight is its visits, fading
    // with a 30-day half-life-ish curve, so last month's habit loses to this week's.

    @Volatile private var sites: List<Pair<String, Double>> = emptyList()
    @Volatile private var sitesStale = true
    @Volatile private var sitesLoading = false
    @Volatile private var sitesProfile = "default"

    /** Sites worth offering before there is any history. */
    private val known = listOf(
        "google.com", "youtube.com", "wikipedia.org", "github.com", "reddit.com", "amazon.com", "x.com", "instagram.com", "facebook.com",
        "duckduckgo.com", "netflix.com", "twitch.tv", "stackoverflow.com", "linkedin.com", "whatsapp.com", "openstreetmap.org", "news.ycombinator.com",
    )

    /** Rebuilds the list if history changed since it was built. Cheap to call often. */
    fun warmSites() {
        if (sitesProfile != Prefs.activeProfileId) { sitesProfile = Prefs.activeProfileId; sitesStale = true }
        if (!sitesStale || sitesLoading || !::appContext.isInitialized) return
        sitesLoading = true
        io.execute {
            runCatching {
                val db = helper(sitesProfile).readableDatabase
                val now = System.currentTimeMillis()
                val score = HashMap<String, Double>()
                db.rawQuery("SELECT url,visits,last FROM history", null).use { c ->
                    while (c.moveToNext()) {
                        val host = hostOf(c.getString(0)) ?: continue
                        val days = (now - c.getLong(2)) / 86_400_000.0
                        val w = c.getInt(1) * Math.exp(-days / 30.0)
                        score[host] = (score[host] ?: 0.0) + w
                        // ...and under its name without the subdomain, a touch lower so the exact host wins a tie.
                        val dot = host.indexOf('.')
                        if (dot > 0 && host.indexOf('.', dot + 1) > 0) host.substring(dot + 1).let { parent -> score[parent] = (score[parent] ?: 0.0) + w * 0.9 }
                    }
                }
                sites = score.entries.sortedByDescending { it.value }.map { it.key to it.value }
                sitesStale = false
            }
            sitesLoading = false
        }
    }

    private fun hostOf(url: String): String? {
        val start = url.indexOf("://").takeIf { it > 0 }?.plus(3) ?: return null
        var end = url.length
        for (i in start until url.length) { val ch = url[i]; if (ch == '/' || ch == '?' || ch == '#' || ch == ':') { end = i; break } }
        return url.substring(start, end).lowercase().removePrefix("www.").takeIf { it.contains('.') }
    }

    /**
     * What [typed] is most likely the start of: the text with the rest of a site's address added
     * ("git" → "github.com"), or null. Only finishes host names, from two characters on.
     */
    fun complete(typed: String, extra: List<String> = emptyList()): String? {
        if (typed.length < 2 || typed.any { it == ' ' || it == '/' || it == '?' }) return null
        val bare = typed.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.")
        if (bare.isEmpty() || bare.contains(':')) return null
        val hit = sites.firstOrNull { it.first.length > bare.length && it.first.startsWith(bare) }?.first
            ?: extra.firstOrNull { it.length > bare.length && it.startsWith(bare) }
            ?: known.firstOrNull { it.length > bare.length && it.startsWith(bare) }
            ?: return null
        return typed + hit.substring(bare.length)
    }

    fun visit(url: String, title: String?, profileId: String = Prefs.activeProfileId) {
        if (!url.startsWith("http")) return
        io.execute {
            // No UPSERT ("ON CONFLICT … DO UPDATE"): it needs SQLite 3.24, and Android 8–10 ship older
            // versions, where it threw on the first page visited and took the whole app down.
            // Update the existing row, or insert a new one; [io] is a single thread, so nothing races.
            runCatching {
                val db = helper(profileId).writableDatabase
                val now = System.currentTimeMillis()
                db.beginTransaction()
                try {
                    db.execSQL(
                        "UPDATE history SET visits=visits+1, last=?, title=CASE WHEN ?<>'' THEN ? ELSE title END WHERE url=?",
                        arrayOf<Any>(now, title ?: "", title ?: "", url)
                    )
                    val updated = db.rawQuery("SELECT changes()", null).use { it.moveToFirst() && it.getInt(0) > 0 }
                    if (!updated) db.execSQL("INSERT INTO history(url,title,visits,last) VALUES(?,?,1,?)", arrayOf<Any>(url, title ?: "", now))
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                bump()
            }.onFailure { android.util.Log.w("Latch", "Couldn't save a history visit", it) }
        }
    }

    fun setTitle(url: String, title: String, profileId: String = Prefs.activeProfileId) {
        if (title.isBlank() || !url.startsWith("http")) return
        io.execute {
            helper(profileId).writableDatabase.update("history", ContentValues().apply { put("title", title) }, "url=?", arrayOf(url))
        }
    }

    private fun query(sql: String, args: Array<String>, profileId: String = Prefs.activeProfileId): List<HistoryEntry> {
        val out = ArrayList<HistoryEntry>()
        helper(profileId).readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out += HistoryEntry(c.getString(0), c.getString(1) ?: "", c.getInt(2), c.getLong(3))
        }
        return out
    }

    fun recent(limit: Int = 50, profileId: String = Prefs.activeProfileId): List<HistoryEntry> =
        query("SELECT url,title,visits,last FROM history ORDER BY last DESC LIMIT $limit", emptyArray(), profileId)

    fun search(q: String, limit: Int = 6, profileId: String = Prefs.activeProfileId): List<HistoryEntry> {
        val like = "%${q.replace("%", "")}%"
        return query(
            "SELECT url,title,visits,last FROM history WHERE url LIKE ? OR title LIKE ? ORDER BY visits DESC, last DESC LIMIT $limit",
            arrayOf(like, like), profileId
        )
    }

    fun delete(url: String, profileId: String = Prefs.activeProfileId) = io.execute { helper(profileId).writableDatabase.delete("history", "url=?", arrayOf(url)); bump() }
    fun clear(profileId: String = Prefs.activeProfileId) = io.execute { helper(profileId).writableDatabase.delete("history", null, null); bump() }
    fun count(profileId: String = Prefs.activeProfileId): Int = helper(profileId).readableDatabase.rawQuery("SELECT COUNT(*) FROM history", null).use { it.moveToFirst(); it.getInt(0) }

    /** Deletes a profile's whole history database. The default profile can't be removed. */
    fun deleteProfile(profileId: String) {
        if (profileId == "default") return
        val h = synchronized(helpers) { helpers.remove(profileId) }
        io.execute {
            runCatching { h?.close() }
            val name = fileName(profileId)
            listOf(name, "$name-wal", "$name-shm").forEach { runCatching { appContext.getDatabasePath(it).delete() } }
            if (sitesProfile == profileId) { sites = emptyList(); sitesStale = true }
            bump()
        }
    }

    fun flush() {
        val done = java.util.concurrent.CountDownLatch(1)
        io.execute { done.countDown() }
        runCatching { done.await(2, java.util.concurrent.TimeUnit.SECONDS) }
    }

    fun exportAll(): org.json.JSONArray {
        val out = org.json.JSONArray()
        val ids = listOf("default") + Prefs.profiles.map { it.id }
        ids.forEach { profile ->
            val entries = org.json.JSONArray()
            helper(profile).readableDatabase.rawQuery("SELECT url,title,visits,last FROM history ORDER BY last DESC", null).use { c ->
                while (c.moveToNext()) entries.put(org.json.JSONObject().put("url", c.getString(0)).put("title", c.getString(1)).put("visits", c.getInt(2)).put("last", c.getLong(3)))
            }
            out.put(org.json.JSONObject().put("profileId", profile).put("entries", entries))
        }
        return out
    }

    fun importAll(data: org.json.JSONArray) {
        val done = java.util.concurrent.CountDownLatch(1)
        var failure: Throwable? = null
        io.execute {
            try {
                for (i in 0 until data.length()) {
                    val profile = data.optJSONObject(i) ?: continue
                    val id = profile.optString("profileId", "default").takeIf { p -> p == "default" || Prefs.profiles.any { it.id == p } } ?: continue
                    val db = helper(id).writableDatabase
                    val entries = profile.optJSONArray("entries") ?: continue
                    db.beginTransaction()
                    try {
                        db.delete("history", null, null)
                        for (j in 0 until entries.length()) {
                            val row = entries.optJSONObject(j) ?: continue
                            val values = ContentValues().apply {
                                put("url", row.optString("url")); put("title", row.optString("title")); put("visits", row.optInt("visits", 1)); put("last", row.optLong("last"))
                            }
                            db.insertWithOnConflict("history", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                }
            } catch (e: Throwable) { failure = e }
            finally { done.countDown() }
        }
        check(done.await(30, java.util.concurrent.TimeUnit.SECONDS)) { "History restore timed out." }
        failure?.let { throw it }
        sitesStale = true
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }
}
