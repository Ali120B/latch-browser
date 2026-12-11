package dev.latch.browser.browser

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import dev.latch.browser.MainActivity
import dev.latch.browser.PwaActivity
import dev.latch.browser.R
import dev.latch.browser.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import org.mozilla.geckoview.WebNotification
import org.mozilla.geckoview.WebNotificationDelegate
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.roundToInt

object Downloads {
    data class Item(val id: Long, val name: String, val uri: String, val mime: String, val size: Long, val time: Long, val source: String)

    enum class State { RUNNING, PAUSED, CANCELLED, FAILED, DONE }

    /** One download in progress, paused, or one that failed recently. */
    data class Task(
        val id: Long,
        val name: String,
        val mime: String,
        val source: String,
        val total: Long,
        val written: Long = 0,
        val startedAt: Long = System.currentTimeMillis(),
        val updatedAt: Long = startedAt,
        val state: State = State.RUNNING,
        val error: String? = null,
        val speed: Long = 0,
        val etaSec: Long? = null,
        /** MediaStore content URI (API 29+) or a FileProvider URI, so a failure can be reopened. */
        val outUri: String? = null,
        /** Absolute path, for Android 8/9 where the file is Latch's own. */
        val filePath: String? = null,
        val private: Boolean = false,
    ) {
        val percent: Int? get() = if (total > 0) ((written * 100) / total).toInt().coerceIn(0, 100) else null
        val canRetry: Boolean get() = source.startsWith("http")
    }

    /** The bytes already on disk for a resume. */
    private class Dest(val uri: Uri, val file: File?, val offset: Long)

    val items = mutableStateListOf<Item>()
    /** Running and paused downloads by id. Written on the main thread, read by the UI and the foreground service. */
    val active = mutableStateMapOf<Long, Task>()
    /** Recent failures, newest first. Persisted, so Retry and Remove survive a restart. */
    val failed = mutableStateListOf<Task>()

    private val main = Handler(Looper.getMainLooper())
    private var loaded = false
    private var tasksLoaded = false
    private val nextId = AtomicLong(System.currentTimeMillis())
    private val nextNotifId = AtomicInteger(20_000)
    private val notifIds = ConcurrentHashMap<Long, Int>()
    /** Input streams kept so a cancel can unblock the worker's read immediately. */
    private val streams = ConcurrentHashMap<Long, InputStream>()
    private val cancelled = ConcurrentHashMap.newKeySet<Long>()
    private val paused = ConcurrentHashMap.newKeySet<Long>()
    /** Ids with a live worker thread. A restored task is paused with no worker until Resume. */
    private val workers = ConcurrentHashMap.newKeySet<Long>()
    private var lastPersistAt = 0L
    private const val FAILED_MAX = 20
    private const val PREFS_ACTIVE = "downloadsActive"
    private const val PREFS_FAILED = "downloadsFailed"

    private fun load() {
        if (loaded) return
        loaded = true
        val arr = runCatching { JSONArray(Prefs.getString("downloads") ?: "[]") }.getOrDefault(JSONArray())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            items += Item(o.getLong("id"), o.getString("name"), o.getString("uri"), o.optString("mime"), o.optLong("size"), o.optLong("time"), o.optString("source"))
        }
    }

    fun all(): List<Item> { load(); return items }

    /** Called once when Latch starts: brings back interrupted downloads and unresolved failures. */
    fun init(ctx: Context) {
        load()
        if (tasksLoaded) return
        tasksLoaded = true
        val act = runCatching { JSONArray(Prefs.getString(PREFS_ACTIVE) ?: "[]") }.getOrDefault(JSONArray())
        for (i in 0 until act.length()) {
            val t = runCatching { taskFrom(act.getJSONObject(i)) }.getOrNull() ?: continue
            if (t.private) continue
            // The worker is gone with the old process. Keep the partial file and let the user resume it.
            active[t.id] = t.copy(
                state = State.PAUSED,
                error = "Interrupted when Latch closed · tap Resume",
                speed = 0,
                etaSec = null,
            )
        }
        val bad = runCatching { JSONArray(Prefs.getString(PREFS_FAILED) ?: "[]") }.getOrDefault(JSONArray())
        for (i in 0 until bad.length()) {
            val t = runCatching { taskFrom(bad.getJSONObject(i)) }.getOrNull() ?: continue
            if (!t.private) failed += t.copy(state = State.FAILED)
        }
        persistTasks(force = true)
    }

    private fun persist() {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("uri", it.uri).put("mime", it.mime).put("size", it.size).put("time", it.time).put("source", it.source)) }
        Prefs.putString("downloads", arr.toString())
    }

    private fun taskJson(t: Task): JSONObject = JSONObject().apply {
        put("id", t.id); put("name", t.name); put("mime", t.mime); put("source", t.source)
        put("total", t.total); put("written", t.written)
        put("startedAt", t.startedAt); put("updatedAt", t.updatedAt)
        put("state", t.state.name)
        if (t.error != null) put("error", t.error)
        if (t.outUri != null) put("outUri", t.outUri)
        if (t.filePath != null) put("filePath", t.filePath)
        put("private", t.private)
    }

    private fun taskFrom(o: JSONObject) = Task(
        id = o.getLong("id"),
        name = o.optString("name"),
        mime = o.optString("mime"),
        source = o.optString("source"),
        total = o.optLong("total", -1L),
        written = o.optLong("written", 0L),
        startedAt = o.optLong("startedAt", System.currentTimeMillis()),
        updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
        state = runCatching { State.valueOf(o.optString("state")) }.getOrDefault(State.PAUSED),
        error = if (o.isNull("error")) null else o.optString("error").takeIf { it.isNotBlank() },
        outUri = if (o.isNull("outUri")) null else o.optString("outUri").takeIf { it.isNotBlank() },
        filePath = if (o.isNull("filePath")) null else o.optString("filePath").takeIf { it.isNotBlank() },
        private = o.optBoolean("private"),
    )

    /** Persist running/paused tasks (for a resume after Android kills Latch) and failures. Main thread only. */
    private fun persistTasks(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPersistAt < 1_500) return
        lastPersistAt = now
        val arr = JSONArray()
        active.values.filter { !it.private }.forEach { arr.put(taskJson(it)) }
        Prefs.putString(PREFS_ACTIVE, arr.toString())
        persistFailed()
    }

    private fun persistFailed() {
        val arr = JSONArray()
        failed.filter { !it.private }.forEach { arr.put(taskJson(it)) }
        Prefs.putString(PREFS_FAILED, arr.toString())
    }

    /** Write the current state now, e.g. when Latch goes to the background. */
    fun flush() { if (tasksLoaded) persistTasks(force = true) }

    fun hasActive(): Boolean = active.isNotEmpty()

    fun notificationId(id: Long): Int = notifIds.getOrPut(id) { nextNotifId.getAndIncrement() }

    fun formatBytes(ctx: Context, n: Long): String = Formatter.formatShortFileSize(ctx, n.coerceAtLeast(0))

    /** "less than a minute left", "about 3 min left", "about 1 h 12 min left". */
    fun etaText(sec: Long?): String? = when {
        sec == null || sec <= 0 -> null
        sec < 60 -> "less than a minute left"
        sec < 3600 -> "about ${(sec + 59) / 60} min left"
        sec < 86_400 -> "about ${sec / 3600} h ${(sec % 3600) / 60} min left"
        else -> "about ${sec / 86_400} d left"
    }

    /** "42% · 12 MB of 29 MB" or "12 MB downloaded". */
    fun progressText(ctx: Context, t: Task): String {
        val sizes = if (t.total > 0) "${formatBytes(ctx, t.written)} of ${formatBytes(ctx, t.total)}"
        else "${formatBytes(ctx, t.written)} downloaded"
        return t.percent?.let { "$it% · $sizes" } ?: sizes
    }

    /** Speed and time left, for the second line of a row or notification. */
    fun speedText(ctx: Context, t: Task): String = listOfNotNull(
        t.speed.takeIf { it > 0 }?.let { "${formatBytes(ctx, it)}/s" },
        etaText(t.etaSec),
    ).joinToString(" · ")

    private fun header(r: WebResponse, name: String) = r.headers.entries.firstOrNull { it.key.equals(name, true) }?.value

    private fun fileName(r: WebResponse, mime: String): String {
        val cd = header(r, "content-disposition")
        if (cd != null) {
            Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)""").find(cd)?.let { return URLDecoder.decode(it.groupValues[1], "UTF-8").trim('"') }
            Regex("""filename\s*=\s*"?([^";]+)"?""").find(cd)?.let { return it.groupValues[1].trim() }
        }
        var n = if (r.uri.startsWith("http")) URLUtil.guessFileName(r.uri, cd, mime) else "download"
        if (!n.contains('.')) MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { n += ".$it" }
        return n.replace(Regex("""[\\/:*?"<>|]"""), "_")
    }

    /** Download a URL through Gecko's network stack (keeps cookies), e.g. from a long-press menu. */
    fun fetch(ctx: Context, url: String, referrer: String?, private: Boolean) {
        val req = WebRequest.Builder(url).apply { if (referrer != null && referrer.startsWith("http")) referrer(referrer) }.build()
        Browser.host?.snack("Downloading…")
        GeckoWebExecutor(Engine.runtime).fetch(req, if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE)
            .accept({ r -> if (r != null) save(ctx, r, private) else failFetch(ctx, url, Exception("Nothing to download"), private) },
                { e -> failFetch(ctx, url, e ?: Exception("Download failed"), private) })
    }

    fun save(ctx: Context, r: WebResponse, private: Boolean) {
        load()
        val body = r.body ?: run { Browser.host?.snack("Nothing to download"); return }
        val mime = header(r, "content-type")?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val name = fileName(r, mime)
        val total = header(r, "content-length")?.toLongOrNull() ?: -1L
        saveStream(ctx, body, name, mime, total, r.uri, private)
    }

    fun saveStream(ctx: Context, body: InputStream, name: String, mime: String, total: Long, source: String, private: Boolean) {
        load()
        val id = nextId.incrementAndGet()
        val task = Task(id, name, mime, source, total, private = private)
        streams[id] = body
        workers += id
        main.post {
            if (cancelled.contains(id)) { cleanupQuietly(body); workers.remove(id); return@post }
            active[id] = task
            Notifier.ensureChannels(ctx)
            Browser.host?.snack("Downloading $name")
            persistTasks(force = true)
            DownloadService.ensure(ctx)
            thread(name = "download-$id") {
                try { runDownload(ctx, task, body, null, 0) }
                finally { workers.remove(id) }
            }
        }
    }

    /**
     * Reads [body] into [dest] (created when null). [startAt] is the number of bytes already in the
     * destination; [append] must be true when those bytes are kept.
     */
    private fun runDownload(ctx: Context, task: Task, body: InputStream, dest: Dest?, startAt: Long) {
        val id = task.id
        val resolver = ctx.contentResolver
        var target = dest
        var written = startAt
        var speed = 0.0
        var lastBytes = startAt
        var lastSample = System.currentTimeMillis()
        var lastUi = 0L
        try {
            val d = target ?: createDest(ctx, task).also { target = it }
            // Remember where the bytes are going before the first chunk: if Android kills Latch right away,
            // the next start can still find (and resume) this file.
            main.post {
                active[id]?.let { active[id] = it.copy(outUri = d.uri.toString(), filePath = d.file?.absolutePath) }
                persistTasks(force = true)
            }
            val append = startAt > 0
            openOutput(ctx, d, append).use { out ->
                body.use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled.contains(id)) throw CancelledDownload()
                        // Pause keeps the stream and the partial file open; the read loop simply waits.
                        while (paused.contains(id)) {
                            if (cancelled.contains(id)) throw CancelledDownload()
                            Thread.sleep(250)
                        }
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); written += n
                        val now = System.currentTimeMillis()
                        if (now - lastSample >= 500) {
                            val instant = (written - lastBytes) * 1000.0 / (now - lastSample).coerceAtLeast(1)
                            speed = if (speed <= 0.0) instant else speed * 0.7 + instant * 0.3
                            lastBytes = written
                            lastSample = now
                            if (now - lastUi >= 500) {
                                lastUi = now
                                val update = task.copy(
                                    written = written,
                                    updatedAt = now,
                                    speed = speed.roundToInt().toLong(),
                                    etaSec = if (task.total > 0 && speed > 1) ((task.total - written) / speed).toLong().coerceAtLeast(0) else null,
                                    outUri = d.uri.toString(),
                                    filePath = d.file?.absolutePath,
                                )
                                main.post {
                                    // A cancel or pause may have changed the task while this update was queued.
                                    if (active[id]?.state == State.RUNNING) {
                                        active[id] = update
                                        persistTasks()
                                        DownloadService.refresh(ctx)
                                        // The foreground service owns the running notification (one summary, no
                                        // duplicate). Only fall back to a per-download notification if it could
                                        // not start (for example a retry launched from the background).
                                        if (!DownloadService.isRunning) Notifier.progress(ctx, update)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (cancelled.contains(id)) throw CancelledDownload()
            if (task.total > 0 && written < task.total) throw IOException("The site closed the connection before the file finished.")
            if (Build.VERSION.SDK_INT >= 29) {
                val rows = resolver.update(d.uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                if (rows <= 0) throw IOException("Couldn't finish saving the file.")
            }
            val item = Item(id, task.name, d.uri.toString(), task.mime, written, System.currentTimeMillis(), task.source.take(500))
            main.post {
                active.remove(id)
                streams.remove(id)
                cancelled.remove(id); paused.remove(id)
                if (!task.private) { items.add(0, item); persist() }
                persistTasks(force = true)
                DownloadService.refresh(ctx)
                Browser.host?.snack("Downloaded ${task.name}", "Open") { open(ctx, item) }
                Notifier.done(ctx, id, item)
            }
        } catch (e: CancelledDownload) {
            target?.let { deletePartial(ctx, it) }
            main.post {
                active.remove(id)
                streams.remove(id)
                cancelled.remove(id); paused.remove(id)
                persistTasks(force = true)
                DownloadService.refresh(ctx)
                Notifier.cancel(ctx, id)
            }
        } catch (e: Exception) {
            if (cancelled.contains(id) || e is CancelledDownload) {
                // Closing the stream to cancel makes read() throw: that is a cancel, not a failure.
                target?.let { deletePartial(ctx, it) }
                main.post {
                    active.remove(id)
                    streams.remove(id)
                    cancelled.remove(id); paused.remove(id)
                    persistTasks(force = true)
                    DownloadService.refresh(ctx)
                    Notifier.cancel(ctx, id)
                }
                return
            }
            // A response body that stops early often throws a bare "Unknown error". If the file is short of the
            // advertised length, say what actually happened.
            val error = if (task.total > 0 && written < task.total && e is IOException)
                "The site closed the connection before the file finished."
            else friendly(e)
            // Keep the partial file when there is something to resume from. Retry continues it with a Range
            // request instead of starting over; Dismiss or Cancel deletes it.
            val keep = target != null && written > 0 && task.source.startsWith("http") && task.total != 0L
            if (!keep) target?.let { deletePartial(ctx, it) }
            val failedTask = task.copy(
                written = written, state = State.FAILED, error = error, updatedAt = System.currentTimeMillis(),
                outUri = if (keep) target?.uri?.toString() else null,
                filePath = if (keep) target?.file?.absolutePath else null,
            )
            main.post {
                active.remove(id)
                streams.remove(id)
                cancelled.remove(id); paused.remove(id)
                failed.add(0, failedTask)
                while (failed.size > FAILED_MAX) failed.removeAt(failed.lastIndex)
                persistTasks(force = true)
                DownloadService.refresh(ctx)
                Browser.host?.snack("Download failed: $error")
                Notifier.failed(ctx, failedTask)
            }
        }
    }

    private class CancelledDownload : Exception("Cancelled")

    private fun createDest(ctx: Context, task: Task): Dest {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, task.name)
                put(MediaStore.Downloads.MIME_TYPE, task.mime)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Storage unavailable")
            return Dest(uri, null, 0)
        }
        val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!.apply { mkdirs() }
        var f = File(dir, task.name); var i = 1
        while (f.exists()) f = File(dir, task.name.substringBeforeLast('.') + " ($i)." + task.name.substringAfterLast('.', "bin")).also { i++ }
        return Dest(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f), f, 0)
    }

    /** Reopen the file a previous attempt wrote, to resume from its real size. */
    private fun reopenDest(ctx: Context, task: Task): Dest? {
        if (!task.filePath.isNullOrBlank()) {
            val f = File(task.filePath)
            if (!f.exists()) return null
            return Dest(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f), f, f.length())
        }
        val out = task.outUri ?: return null
        if (Build.VERSION.SDK_INT < 29) return null
        val uri = Uri.parse(out)
        val size = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: return null
        return Dest(uri, null, size)
    }

    /** A resumed task whose partial file already has every byte: just publish it as a finished download. */
    private fun finishExisting(ctx: Context, task: Task, dest: Dest, size: Long) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29 && dest.file == null) {
                ctx.contentResolver.update(dest.uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            }
        }
        val item = Item(task.id, task.name, dest.uri.toString(), task.mime, size, System.currentTimeMillis(), task.source.take(500))
        main.post {
            active.remove(task.id)
            streams.remove(task.id)
            cancelled.remove(task.id); paused.remove(task.id)
            if (!task.private) { items.add(0, item); persist() }
            persistTasks(force = true)
            DownloadService.refresh(ctx)
            Browser.host?.snack("Downloaded ${task.name}", "Open") { open(ctx, item) }
            Notifier.done(ctx, task.id, item)
        }
    }

    private fun openOutput(ctx: Context, dest: Dest, append: Boolean): OutputStream {
        dest.file?.let { return FileOutputStream(it, append) }
        val mode = if (append) "wa" else "wt"
        return ctx.contentResolver.openOutputStream(dest.uri, mode) ?: throw IOException("Storage unavailable")
    }

    private fun deletePartial(ctx: Context, dest: Dest) {
        runCatching { if (dest.file != null) dest.file.delete() }
        if (dest.file == null && Build.VERSION.SDK_INT >= 29) runCatching { ctx.contentResolver.delete(dest.uri, null, null) }
    }

    private fun deleteTaskPartial(ctx: Context, task: Task) {
        if (!task.filePath.isNullOrBlank()) runCatching { File(task.filePath).delete() }
        val out = task.outUri
        if (task.filePath.isNullOrBlank() && out != null && Build.VERSION.SDK_INT >= 29) {
            runCatching { ctx.contentResolver.delete(Uri.parse(out), null, null) }
        }
    }

    private fun cleanupQuietly(body: InputStream) {
        runCatching { body.close() }
    }

    private fun friendly(e: Throwable): String = when (e) {
        is SecurityException -> "Couldn't write to Downloads"
        is java.net.UnknownHostException -> "No connection"
        is java.net.SocketTimeoutException -> "The connection timed out"
        is IOException -> e.message?.takeIf { it.isNotBlank() } ?: "The connection was interrupted"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Something went wrong"
    }

    private fun failFetch(ctx: Context, url: String, e: Throwable, private: Boolean) {
        val name = runCatching {
            Uri.parse(url).lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        }.getOrNull()?.let { URLDecoder.decode(it, "UTF-8") } ?: runCatching { Uri.parse(url).host }.getOrNull() ?: "Download"
        val error = friendly(e)
        val task = Task(
            nextId.incrementAndGet(), name, "", url, -1,
            startedAt = System.currentTimeMillis(), state = State.FAILED, error = error, private = private,
        )
        main.post {
            failed.add(0, task)
            while (failed.size > FAILED_MAX) failed.removeAt(failed.lastIndex)
            persistFailed()
            Browser.host?.snack("Download failed: $error")
            Notifier.failed(ctx, task)
        }
    }

    /** Stops a running download, closes its stream, and deletes the half-written file. */
    fun cancel(ctx: Context, id: Long, quiet: Boolean = false) {
        val task = active[id] ?: return
        cancelled += id
        paused.remove(id)
        runCatching { streams.remove(id)?.close() }
        active.remove(id)
        deleteTaskPartial(ctx, task)
        main.post {
            persistTasks(force = true)
            DownloadService.refresh(ctx)
            Notifier.cancel(ctx, id)
            if (!quiet) Browser.host?.snack("Download cancelled: ${task.name.take(40)}")
        }
    }

    fun cancelAll(ctx: Context) {
        val ids = active.keys.toList()
        if (ids.isEmpty()) return
        ids.forEach { cancel(ctx, it, quiet = true) }
        Browser.host?.snack("Downloads cancelled")
    }

    /** Keeps the partial file and the open stream; the worker's read loop waits until resume. */
    fun pause(ctx: Context, id: Long, quiet: Boolean = false) {
        val task = active[id] ?: return
        if (task.state == State.PAUSED) return
        paused += id
        val update = task.copy(state = State.PAUSED, updatedAt = System.currentTimeMillis())
        active[id] = update
        main.post {
            persistTasks(force = true)
            DownloadService.refresh(ctx)
            if (!DownloadService.isRunning) Notifier.progress(ctx, update)
            if (!quiet) Browser.host?.snack("Paused ${task.name.take(40)}")
        }
    }

    /**
     * Resumes a paused download. A live worker just carries on; a task restored after the process died
     * starts a fresh worker that asks the server for the bytes after the ones already on disk.
     */
    fun resume(ctx: Context, id: Long, quiet: Boolean = false) {
        val task = active[id] ?: return
        if (task.state != State.PAUSED) return
        if (workers.contains(id)) {
            paused.remove(id)
            val update = task.copy(state = State.RUNNING, error = null, updatedAt = System.currentTimeMillis())
            active[id] = update
            main.post {
                persistTasks(force = true)
                DownloadService.refresh(ctx)
                if (!DownloadService.isRunning) Notifier.progress(ctx, update)
                if (!quiet) Browser.host?.snack("Resumed ${task.name.take(40)}")
            }
            return
        }
        restart(ctx, task, quiet)
    }

    /** Start a worker for a restored/failed task, continuing the partial file with a Range request. */
    private fun restart(ctx: Context, task: Task, quiet: Boolean) {
        if (!task.source.startsWith("http")) {
            Browser.host?.snack("Can't resume this download")
            return
        }
        val id = task.id
        if (!workers.add(id)) return
        cancelled.remove(id); paused.remove(id)
        val started = task.copy(state = State.RUNNING, error = null, speed = 0, etaSec = null, updatedAt = System.currentTimeMillis())
        active[id] = started
        main.post {
            Notifier.ensureChannels(ctx)
            persistTasks(force = true)
            DownloadService.ensure(ctx)
            if (!quiet) Browser.host?.snack("Resuming ${task.name.take(40)}")
        }
        thread(name = "download-$id") {
            try {
                val dest = reopenDest(ctx, task)
                val from = dest?.offset ?: 0L
                // The bytes were all written before Android killed Latch; there is nothing left to fetch.
                if (dest != null && from > 0 && task.total > 0 && from >= task.total) {
                    finishExisting(ctx, started, dest, from)
                    return@thread
                }
                val response = fetchRange(ctx, task.source, from, task.private)
                val body = response?.body ?: throw IOException("The site did not answer")
                if (from > 0 && response.statusCode == 206) {
                    runDownload(ctx, started.copy(total = totalOf(response, from).takeIf { it > 0 } ?: task.total), body, dest, from)
                } else {
                    // The server ignored Range (or there was nothing to resume): write the file again.
                    runDownload(ctx, started.copy(total = totalOf(response, 0).takeIf { it > 0 } ?: task.total), body, dest, 0)
                }
            } catch (e: Exception) {
                failResume(ctx, task, e)
            } finally {
                workers.remove(id)
            }
        }
    }

    private fun fetchRange(ctx: Context, url: String, from: Long, private: Boolean): WebResponse? = runCatching {
        val req = WebRequest.Builder(url).apply { if (from > 0) addHeader("Range", "bytes=$from-") }.build()
        GeckoWebExecutor(Engine.runtime)
            .fetch(req, if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE)
            .withHandler(main)
            .poll(45_000)
    }.getOrNull()

    private fun totalOf(r: WebResponse, from: Long): Long {
        header(r, "content-range")?.let { cr ->
            Regex("""/\s*(\d+)""").find(cr)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        }
        val len = header(r, "content-length")?.toLongOrNull() ?: return -1
        return if (from > 0 && r.statusCode == 206) from + len else len
    }

    /** A resume that could not even start the request: put the task back in the failed list, keeping bytes. */
    private fun failResume(ctx: Context, task: Task, e: Throwable) {
        val error = friendly(e)
        val failedTask = task.copy(state = State.FAILED, error = error, speed = 0, etaSec = null, updatedAt = System.currentTimeMillis())
        main.post {
            active.remove(task.id)
            cancelled.remove(task.id); paused.remove(task.id)
            failed.removeAll { it.id == task.id }
            failed.add(0, failedTask)
            while (failed.size > FAILED_MAX) failed.removeAt(failed.lastIndex)
            persistTasks(force = true)
            DownloadService.refresh(ctx)
            Browser.host?.snack("Download failed: $error")
            Notifier.failed(ctx, failedTask)
        }
    }

    fun pauseAll(ctx: Context) {
        val ids = active.keys.toList()
        if (ids.isEmpty()) return
        ids.forEach { pause(ctx, it, quiet = true) }
        Browser.host?.snack("Downloads paused")
    }

    fun resumeAll(ctx: Context) {
        val ids = active.keys.toList()
        if (ids.isEmpty()) return
        ids.forEach { resume(ctx, it, quiet = true) }
        Browser.host?.snack("Downloads resumed")
    }

    /** Retry a failed download, continuing its partial file. [source] is passed by the notification action. */
    fun retry(ctx: Context, id: Long, source: String? = null) {
        val task = failed.firstOrNull { it.id == id }
        val url = task?.source ?: source
        if (task != null) failed.remove(task)
        persistFailed()
        Notifier.cancel(ctx, id)
        if (url != null && url.startsWith("http")) {
            val t = task ?: Task(nextId.incrementAndGet(), runCatching { Uri.parse(url).lastPathSegment }.getOrNull() ?: "Download", "", url, -1, state = State.FAILED)
            restart(ctx, t.copy(id = t.id, source = url, private = t.private), quiet = false)
        } else Browser.host?.snack("Can't retry this download")
    }

    fun dismissFailed(ctx: Context, id: Long) {
        val t = failed.firstOrNull { it.id == id }
        if (t != null) {
            failed.remove(t)
            deleteTaskPartial(ctx, t)
            persistFailed()
        }
        Notifier.cancel(ctx, id)
    }

    fun openIntent(item: Item) = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(item.uri), item.mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun open(ctx: Context, item: Item) {
        runCatching { ctx.startActivity(Intent.createChooser(openIntent(item), item.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Browser.host?.snack("No app can open this file") }
    }

    fun remove(ctx: Context, item: Item, deleteFile: Boolean) {
        items.remove(item); persist()
        if (deleteFile) runCatching { ctx.contentResolver.delete(Uri.parse(item.uri), null, null) }
    }

    fun clear() { items.clear(); persist() }
}

/** Android notifications for downloads and for websites (Web Notifications API). */
object Notifier : WebNotificationDelegate {
    private const val DL = "downloads"
    private const val WEB = "web"
    /** Downloads that finish get their own notification, grouped under one summary when there are several. */
    private const val FINISHED_GROUP = "downloads.finished"
    private const val FINISHED_SUMMARY_ID = 90_002
    private const val FINISHED_KEEP = 5
    private const val FINISHED_FOR = 10 * 60_000L
    private val web = HashMap<String, Pair<Int, WebNotification>>()
    private var nextWebId = 50_000
    private lateinit var ctx: Context

    fun ensureChannels(c: Context) {
        ctx = c.applicationContext
        Pwas.init(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(DL) == null) nm.createNotificationChannel(NotificationChannel(DL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        if (nm.getNotificationChannel(WEB) == null) nm.createNotificationChannel(NotificationChannel(WEB, "Website notifications", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private var cleanedStale = false

    /**
     * Download notifications are numbered from 20_000 in every process. When Android kills Latch mid-download, the
     * ongoing notification stays in the shade with no task behind it; clear that range once at startup. A running
     * service notification (90_001) goes too, because a process that just started has no downloads yet. Skip the
     * service notification when the service is already running (the activity was merely recreated).
     */
    fun cleanupStaleDownloads(c: Context) {
        ensureChannels(c)
        if (cleanedStale) return
        cleanedStale = true
        val nm = ctx.getSystemService(NotificationManager::class.java)
        Thread {
            for (id in 20_000..20_199) nm.cancel(id)
            nm.cancel(FINISHED_SUMMARY_ID)
            if (!DownloadService.isRunning) nm.cancel(90_001)
        }.start()
    }

    private fun allowed() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun nm() = ctx.getSystemService(NotificationManager::class.java)

    private fun downloadsIntent(id: Long): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_DOWNLOADS)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(ctx, id.toInt(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun progress(c: Context, task: Downloads.Task) {
        ensureChannels(c); if (!allowed()) return
        val percent = task.percent
        val isPaused = task.state == Downloads.State.PAUSED
        val speed = if (isPaused) "" else Downloads.speedText(ctx, task)
        val text = (if (isPaused) "Paused · " else "") + Downloads.progressText(ctx, task) + speed.let { if (it.isBlank()) "" else " · $it" }
        val b = NotificationCompat.Builder(ctx, DL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(task.name)
            .setContentText(text)
            .setOnlyAlertOnce(true).setOngoing(true).setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, percent ?: 0, percent == null)
            .setContentIntent(downloadsIntent(task.id))
        if (isPaused) b.addAction(0, "Resume", DownloadActionReceiver.resumePending(ctx, task.id))
        else b.addAction(0, "Pause", DownloadActionReceiver.pausePending(ctx, task.id))
        b.addAction(0, "Cancel", DownloadActionReceiver.cancelPending(ctx, task.id))
        nm().notify(Downloads.notificationId(task.id), b.build())
    }

    fun done(c: Context, id: Long, item: Downloads.Item) {
        ensureChannels(c); if (!allowed()) return
        // Replace the progress notification with this file's finished notification.
        val notifId = Downloads.notificationId(id)
        nm().cancel(notifId)
        recordFinished(c, Finished(notifId, item.name, "${Downloads.formatBytes(c, item.size)} · Download complete", failed = false, item = item))
    }

    fun failed(c: Context, task: Downloads.Task) {
        ensureChannels(c); if (!allowed()) return
        val notifId = Downloads.notificationId(task.id)
        nm().cancel(notifId)
        recordFinished(
            c,
            Finished(notifId, task.name, "Failed · ${task.error ?: "Something went wrong"}", failed = true, task = task),
        )
    }

    private class Finished(
        val notifId: Int,
        val name: String,
        val text: String,
        val failed: Boolean,
        val item: Downloads.Item? = null,
        val task: Downloads.Task? = null,
        val at: Long = System.currentTimeMillis(),
    )

    /** Finished downloads, newest first. Each has its own notification; several are grouped under a summary. */
    private val finished = mutableListOf<Finished>()

    private fun recordFinished(c: Context, f: Finished) {
        val now = System.currentTimeMillis()
        // A download is reported once; drop older copies and anything from a previous session of use.
        finished.removeAll { old ->
            val drop = (old.name == f.name && old.failed == f.failed) || now - old.at > FINISHED_FOR
            if (drop && old.notifId != f.notifId) nm().cancel(old.notifId)
            drop
        }
        finished.add(0, f)
        while (finished.size > FINISHED_KEEP) nm().cancel(finished.removeAt(finished.lastIndex).notifId)
        showFinished(c)
    }

    private fun showFinished(c: Context) {
        if (finished.isEmpty()) return
        // One file looks like any other download notification; two or more become a group with a summary.
        val grouped = finished.size > 1
        for (f in finished) {
            val b = NotificationCompat.Builder(c, DL)
                .setSmallIcon(if (f.failed) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done)
                .setContentTitle(f.name)
                .setContentText(f.text)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setDeleteIntent(DownloadActionReceiver.dismissFinishedPending(c, f.notifId))
            if (grouped) b.setGroup(FINISHED_GROUP).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            val item = f.item
            if (item != null) {
                val open = PendingIntent.getActivity(c, item.id.toInt(), Downloads.openIntent(item), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.setContentIntent(open).addAction(0, "Open", open)
            } else {
                b.setContentIntent(downloadsIntent(f.notifId.toLong()))
                val retry = f.task?.takeIf { it.canRetry }
                if (retry != null) b.addAction(0, "Retry", DownloadActionReceiver.retryPending(c, retry.id, retry.source))
            }
            nm().notify(f.notifId, b.build())
        }
        if (!grouped) { nm().cancel(FINISHED_SUMMARY_ID); return }
        val complete = finished.count { !it.failed }
        val failed = finished.size - complete
        val text = when {
            failed == 0 -> "$complete downloads complete"
            complete == 0 -> "$failed downloads failed"
            else -> "$complete complete · $failed failed"
        }
        val b = NotificationCompat.Builder(c, DL)
            .setSmallIcon(if (failed > 0) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done)
            .setContentTitle("Downloads finished")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setGroup(FINISHED_GROUP)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(downloadsIntent(FINISHED_SUMMARY_ID.toLong()))
            .setDeleteIntent(DownloadActionReceiver.clearFinishedPending(c))
        // Don't use apply {} here: NotificationCompat.Style has its own apply(NotificationBuilderWithBuilderAccessor).
        val style = NotificationCompat.InboxStyle()
        finished.forEach { style.addLine(if (it.failed) "Failed · ${it.name}" else it.name) }
        b.setStyle(style)
        nm().notify(FINISHED_SUMMARY_ID, b.build())
    }

    fun clearFinished(c: Context) {
        ensureChannels(c)
        finished.forEach { nm().cancel(it.notifId) }
        nm().cancel(FINISHED_SUMMARY_ID)
        finished.clear()
    }

    fun dismissFinished(c: Context, notifId: Int) {
        ensureChannels(c)
        finished.removeAll { it.notifId == notifId }
        nm().cancel(notifId)
        if (finished.isEmpty()) nm().cancel(FINISHED_SUMMARY_ID) else showFinished(c)
    }

    fun cancel(c: Context, id: Long) { ensureChannels(c); nm().cancel(Downloads.notificationId(id)) }

    override fun onShowNotification(notification: WebNotification) {
        if (!::ctx.isInitialized || !allowed()) return
        ensureChannels(ctx)
        val key = notification.tag.ifBlank { "n${nextWebId}" }
        val id = web[key]?.first ?: nextWebId++
        web[key] = id to notification
        // A notification from an installed web app opens that app, not a browser tab.
        val pwa = Pwas.findForOrigin(notification.origin)
        val open = if (pwa != null) {
            Intent(ctx, PwaActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(PwaActivity.EXTRA_ID, pwa.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        } else {
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_WEB_NOTIFICATION).putExtra("tag", key)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, WEB).setSmallIcon(R.drawable.ic_stat_latch)
            .setContentTitle(notification.title ?: notification.origin)
            .setContentText(notification.text).setSubText(notification.origin?.let { Uri.parse(it).host })
            .setStyle(NotificationCompat.BigTextStyle().bigText(notification.text))
            .setSilent(notification.silent).setContentIntent(pi).setAutoCancel(true).build()
        nm().notify(id, n)
    }

    override fun onCloseNotification(notification: WebNotification) {
        val key = notification.tag
        web.remove(key)?.let { nm().cancel(it.first) }
    }

    fun click(tag: String?) {
        val n = web.remove(tag ?: return) ?: return
        runCatching { n.second.click() }
    }
}
