package dev.latch.browser.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

data class Pin(val url: String, val title: String, val space: Long = 0L)

/** A named, colored tab group with its own pins. Never synced. */
data class Space(val id: Long, val name: String, val color: Int, val emoji: String = "")

/**
 * A browser profile. [color] is ARGB (0 = theme default). Its picture is the first letter of [name], the
 * one-character [symbol] on that colour, or a photo from the gallery ([photo] is when it was last set, 0 = none).
 */
data class BrowserProfile(
    val id: String,
    val name: String,
    val color: Long = 0L,
    val symbol: String = "",
    val photo: Long = 0L,
)

/** App settings, backed by SharedPreferences and exposed as Compose state. */
object Prefs {
    private lateinit var sp: SharedPreferences
    private lateinit var appCtx: Context
    private val delegates = mutableListOf<Pref<*>>()

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("latch", Context.MODE_PRIVATE)
        appCtx = ctx.applicationContext
        // 2.3.6: Google rejects the "Latch" browser token on sign-in and some of its pages, so send Firefox's
        // own user agent by default. The setting stays for anyone who wants the token back.
        if (!sp.contains("uaCompat236")) {
            sp.edit {
                putBoolean("uaCompat236", true)
                putBoolean("uaLatch", false)
            }
        }
        // 1.7 and earlier used this for website text (Gecko's font size factor). It now belongs to Latch's own
        // UI, so reset the old value once instead of silently shrinking websites after the update.
        if (!sp.contains("uiTextScale")) {
            sp.edit {
                putFloat("uiTextScale", 1f)
                putFloat("uiScale", 1f)
                putFloat("fontScale", 1f)
            }
        }
        loadPins()
        loadSpaces()
        loadZoom()
        fireproof.addAll(loadSet("fireproof"))
        fireNever.addAll(loadSet("fireNever"))
        neverSave.addAll(loadSet("neverSave"))
        awake.addAll(loadSet("awake"))
        loadHidden()
        loadMediaPerms()
        loadProfiles()
    }

    private class Pref<T>(val key: String, val def: T) : ReadWriteProperty<Any?, T> {
        private var backing: MutableState<T>? = null
        init { Prefs.delegates += this }
        private val state: MutableState<T> get() = backing ?: run {
            @Suppress("UNCHECKED_CAST")
            val v: T = when (def) {
                is Boolean -> sp.getBoolean(key, def) as T
                is Int -> sp.getInt(key, def) as T
                is Long -> sp.getLong(key, def) as T
                is Float -> sp.getFloat(key, def) as T
                is String -> (sp.getString(key, def) ?: def) as T
                else -> def
            }
            mutableStateOf(v).also { backing = it }
        }

        fun refresh() {
            backing?.value = read()
        }

        @Suppress("UNCHECKED_CAST")
        private fun read(): T = when (def) {
            is Boolean -> sp.getBoolean(key, def) as T
            is Int -> sp.getInt(key, def) as T
            is Long -> sp.getLong(key, def) as T
            is Float -> sp.getFloat(key, def) as T
            is String -> (sp.getString(key, def) ?: def) as T
            else -> def
        }

        override fun getValue(thisRef: Any?, property: KProperty<*>): T = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            sp.edit {
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is String -> putString(key, value)
                }
            }
        }
    }

    // Appearance
    var themeMode by Pref("themeMode", 0)          // 0 system, 1 light, 2 dark
    var quickTools by Pref("quickTools", "")       // ids of the menu's top tiles (4 or 8), "" = the default four
    var tabView by Pref("tabView", 0)              // tab switcher: 0 grid on wide screens and cards on phones, 1 cards, 2 grid
    var menuHidden by Pref("menuHidden", "")       // ids of add-ons kept out of the menu, comma separated
    var language by Pref("language", "")           // "" follows the phone; otherwise a code from Lang.NAMES
    var oled by Pref("oled", false)
    var dynamicColor by Pref("dynamicColor", true)
    var webTheme by Pref("webTheme", 0)            // 0 follow system, 1 light, 2 dark
    var uiTextScale by Pref("uiTextScale", 1f)     // Latch's own text (menus, settings), not website text
    var uiScale by Pref("uiScale", 1f)             // Latch's layout: padding, bars, cards, icons
    var autoKeyboard by Pref("autoKeyboard", true) // open Search and the keyboard when Latch starts with no tab
    var lockAfter by Pref("lockAfter", 0)          // app lock delay: 0 right away, 1 one minute, 2 five, 3 fifteen, 4 thirty
    var noScreenshots by Pref("noScreenshots", false) // FLAG_SECURE: no screenshots, recordings or screen sharing
    var accentColor by Pref("accentColor", 0)      // 0 = Latch default, otherwise an index into ThemeAccents
    var cornerScale by Pref("cornerScale", 1f)     // 0.4 square-ish … 1.6 very round
    var barOpacity by Pref("barOpacity", 1f)       // how solid the bottom bar looks
    var accentCustom by Pref("accentCustom", 0L)   // ARGB when accentColor == -1

    // Search
    var searchEngine by Pref("searchEngine", "duckduckgo")
    var suggestions by Pref("suggestions", true)

    // Home
    var homeMode by Pref("homeMode", 0)            // 0 Latch home, 1 blank (logo), 2 a page
    var blankLogo by Pref("blankLogo", 0)          // the blank page's logo: 0 Latch Fling, 1 Latch Spin
    var homeUrl by Pref("homeUrl", "")
    var homeWeather by Pref("homeWeather", true)
    var homeWiki by Pref("homeWiki", true)
    var homeHN by Pref("homeHN", true)
    var homeRecent by Pref("homeRecent", true)
    var fahrenheit by Pref("fahrenheit", false)
    var clock by Pref("clock", 0)                  // 0 follow system, 1 12-hour, 2 24-hour
    var weatherCity by Pref("weatherCity", "")
    var wikiLang by Pref("wikiLang", "en")

    // Privacy & security
    var etp by Pref("etp", 1)                      // 0 off, 1 standard, 2 strict
    var httpsOnly by Pref("httpsOnly", false)
    var gpc by Pref("gpc", true)
    var doh by Pref("doh", 0)                      // index into Engine.DOH; Engine.DOH_CUSTOM uses dohCustom
    var dohCustom by Pref("dohCustom", "")         // user's own DNS-over-HTTPS resolver URL
    var safeBrowsing by Pref("safeBrowsing", true)
    var adBlock by Pref("adBlock", true)
    var adBlockChecked by Pref("adBlockChecked", "0")
    var forget by Pref("forget", false)            // fire mode: erase everything (but fireproofed sites) whenever Latch closes
    var fireAsk by Pref("fireAsk", true)           // offer to fireproof a site after signing in to it
    var appLock by Pref("appLock", false)          // fingerprint / face / screen lock to open Latch

    // Passwords & autofill
    var latchPasswords by Pref("latchPasswords", true)     // false: Latch's own password manager is off, another app (Bitwarden…) fills through Android autofill
    var savePasswords by Pref("savePasswords", true)   // offer to save passwords after signing in
    var fillLogins by Pref("fillLogins", true)         // offer saved passwords on sign-in forms
    var suggestPasswords by Pref("suggestPasswords", true) // suggest strong passwords on sign-up forms
    var autofillAddresses by Pref("autofillAddresses", true)
    var autofillCards by Pref("autofillCards", true)
    var systemAutofill by Pref("systemAutofill", true) // let Android autofill services (Bitwarden, Google, 1Password…) fill pages

    // Web platform
    var experimentalWeb by Pref("experimentalWeb", true)  // WebGPU and other features Firefox hasn't shipped on Android yet

    // Sites
    var javascript by Pref("javascript", true)
    var forceZoom by Pref("forceZoom", true)
    var autoplay by Pref("autoplay", 0)            // 0 allow all, 1 block audible, 2 block all
    var desktopDefault by Pref("desktopDefault", false)
    var fontScale by Pref("fontScale", 1f)
    var remoteDebugging by Pref("remoteDebugging", false)
    var uaLatch by Pref("uaLatch", false)               // append "Latch/<version>" to the user agent
    var autoHideBar by Pref("autoHideBar", false)  // slide the bottom bar away while scrolling down a page
    var aiSummary by Pref("aiSummary", 0)          // 0 ask, 1 use AI (Pollinations), 2 on-device only
    var browseForMe by Pref("browseForMe", true)   // show the Browse for me pill on the search sheet
    var aiCustomEnabled by Pref("aiCustomEnabled", false) // use a user-configured provider instead of Pollinations
    var aiProvider by Pref("aiProvider", "openai") // openai, google, anthropic, openrouter, custom
    var aiModel by Pref("aiModel", "")             // empty uses the provider's default
    var aiBaseUrl by Pref("aiBaseUrl", "")         // custom OpenAI-compatible endpoint
    var aiApiKey by Pref("aiApiKey", "")

    // Tabs
    var sleepAfter by Pref("sleepAfter", 1)        // put idle tabs to sleep after: 0 five minutes, 1 half an hour, 2 two hours, 3 never, 4 custom
    var sleepCustomMinutes by Pref("sleepCustomMinutes", 15) // used when sleepAfter == 4
    var closeAfter by Pref("closeAfter", 0)        // close tabs not used for: 0 never, 1 a day, 2 a week, 3 a month
    var keepSwitcherPosition by Pref("keepSwitcherPosition", true) // closing a tab keeps the card you're viewing in the switcher
    var preconnect by Pref("preconnect", true)     // open the connection to a site while its address is still being typed
    var readerSize by Pref("readerSize", 100)      // reading mode text size, in percent
    var geckoPrefsApplied by Pref("geckoPrefsApplied", "") // fingerprint of the engine preferences last written to the profile
    var restoreTabs by Pref("restoreTabs", true)
    var startupMode by Pref("startupMode", 0)      // 0 last tab, 1 new tab (search), 2 homepage
    var askedNotifications by Pref("askedNotifications", false)
    var autoUpdate by Pref("autoUpdate", true)
    var updateLastCheck by Pref("updateLastCheck", "0")
    var updateLastFailure by Pref("updateLastFailure", "0") // so a failed check can retry sooner than a day
    var updateVersion by Pref("updateVersion", "")
    var updateVersionCode by Pref("updateVersionCode", 0)
    var updateApkUrl by Pref("updateApkUrl", "")
    var updateApkSize by Pref("updateApkSize", 0L)
    var updateNotes by Pref("updateNotes", "")
    var updatePage by Pref("updatePage", "")
    var updateDownloadId by Pref("updateDownloadId", -1L)
    var updateDownloadVersion by Pref("updateDownloadVersion", "")
    var updateDownloadSize by Pref("updateDownloadSize", 0L)

    // Raw storage helpers
    fun getString(key: String): String? = sp.getString(key, null)
    fun putString(key: String, value: String?) = sp.edit { putString(key, value) }

    // Pins
    val pins = mutableStateListOf<Pin>()
    var widgetPinUrls by Pref("widgetPinUrls", "") // empty = all pins; otherwise a JSON array of URLs

    // Spaces: local-only tab groups (max 5), each with its own pins. activeSpace 0 means "All".
    val spaces = mutableStateListOf<Space>()
    var activeSpace by Pref("activeSpace", 0L)

    val profiles = mutableStateListOf<BrowserProfile>()
    var activeProfileId by mutableStateOf("default")
        private set
    // The built-in profile keeps its id "default" but can be renamed, recoloured and given a picture like any other.
    var defaultProfileName by Pref("defaultProfileName", "Personal")
    var defaultProfileColor by Pref("defaultProfileColor", 0L)
    var defaultProfileSymbol by Pref("defaultProfileSymbol", "")
    var defaultProfilePhoto by Pref("defaultProfilePhoto", 0L)

    fun loadProfiles() {
        profiles.clear()
        val arr = runCatching { JSONArray(sp.getString("browserProfiles", "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() && it != "default" } ?: continue
            profiles += BrowserProfile(
                id,
                o.optString("name", "Profile").trim().take(24).ifBlank { "Profile" },
                o.optLong("color", 0L),
                o.optString("symbol", ""),
                o.optLong("photo", 0L),
            )
        }
        if (profiles.size > 4) {
            profiles.removeAll(profiles.drop(4).toSet())
            saveProfiles()
        }
        val all = listOf(BrowserProfile("default", "Personal")) + profiles
        activeProfileId = sp.getString("activeProfileId", "default")?.takeIf { id -> all.any { it.id == id } } ?: "default"
        sp.edit { putString("activeProfileId", activeProfileId) }
        loadProfileLocks()
    }

    fun saveProfiles() {
        val arr = JSONArray()
        profiles.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("color", it.color)
                    .put("symbol", it.symbol).put("photo", it.photo),
            )
        }
        sp.edit { putString("browserProfiles", arr.toString()) }
    }

    fun createProfile(name: String, color: Long = 0L): BrowserProfile? {
        if (profiles.size >= 4) return null // default profile is included in the five-profile limit
        val profile = BrowserProfile(java.util.UUID.randomUUID().toString(), name.trim().take(24).ifBlank { "Profile ${profiles.size + 2}" }, color)
        profiles += profile
        saveProfiles()
        return profile
    }

    /** Renames and recolours a profile and sets its picture. The default profile's id stays "default". */
    fun updateProfile(id: String, name: String, color: Long, symbol: String = profileSymbol(id), photo: Long = profilePhoto(id)) {
        val clean = name.trim().take(24).ifBlank { profileName(id) }
        val sym = symbol.trim().take(16)
        if (id == "default") {
            defaultProfileName = clean
            defaultProfileColor = color
            defaultProfileSymbol = sym
            defaultProfilePhoto = photo
            return
        }
        val i = profiles.indexOfFirst { it.id == id }
        if (i < 0) return
        profiles[i] = profiles[i].copy(name = clean, color = color, symbol = sym, photo = photo)
        saveProfiles()
    }

    /** Drops a profile's settings entry. Call Browser.deleteProfile() so its tabs and history go too. */
    fun removeProfile(id: String) {
        if (id == "default") return
        profiles.removeAll { it.id == id }
        saveProfiles()
        runCatching { profilePhotoFile(id).delete() }
        profileLocks.remove(id)
        lockedProfiles.remove(id)
        sp.edit { remove("profileLock_$id") }
        profileLockVersion++
        if (activeProfileId == id) activateProfile("default")
    }

    fun profileColor(id: String): Long? =
        if (id == "default") defaultProfileColor.takeIf { it != 0L }
        else profiles.firstOrNull { it.id == id }?.color?.takeIf { it != 0L }

    fun profileSymbol(id: String): String =
        if (id == "default") defaultProfileSymbol
        else profiles.firstOrNull { it.id == id }?.symbol.orEmpty()

    fun profilePhoto(id: String): Long =
        if (id == "default") defaultProfilePhoto
        else profiles.firstOrNull { it.id == id }?.photo ?: 0L

    /** Everything a profile shows, ready for [dev.latch.browser.ui.ProfileAvatar]. */
    fun profile(id: String): BrowserProfile =
        if (id == "default") BrowserProfile("default", defaultProfileName, defaultProfileColor, defaultProfileSymbol, defaultProfilePhoto)
        else profiles.firstOrNull { it.id == id }
            ?: BrowserProfile(id, "Personal", 0L, "", 0L)

    // ------------------------------------------------------------------ profile pictures

    /** A profile's picture: a small square JPEG in Latch's own storage, so it stays when the original is deleted. */
    fun profilePhotoFile(id: String) = java.io.File(appCtx.filesDir, "avatars/$id.jpg")

    private const val PHOTO_PX = 256

    /**
     * Copies a picked image in as the profile's picture: turned upright, cut to the middle square and scaled to
     * 256 px. Call off the main thread. Returns the time to store in [BrowserProfile.photo], or null if it can't
     * be read. [id] may be a temporary one while the profile editor is open.
     */
    fun importProfilePhoto(id: String, uri: Uri): Long? = runCatching {
        val src = decodePhoto(uri) ?: return null
        val side = minOf(src.width, src.height)
        val square = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = if (side > PHOTO_PX) android.graphics.Bitmap.createScaledBitmap(square, PHOTO_PX, PHOTO_PX, true) else square
        val f = profilePhotoFile(id).apply { parentFile?.mkdirs() }
        val tmp = java.io.File(f.path + ".tmp")
        tmp.outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        if (!tmp.renameTo(f)) { tmp.delete(); return null }
        System.currentTimeMillis()
    }.getOrNull()

    /** Decodes no bigger than needed. Android 9+ also applies the photo's rotation. */
    private fun decodePhoto(uri: Uri): android.graphics.Bitmap? {
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val source = android.graphics.ImageDecoder.createSource(appCtx.contentResolver, uri)
            return android.graphics.ImageDecoder.decodeBitmap(source) { d, info, _ ->
                val side = minOf(info.size.width, info.size.height)
                if (side > PHOTO_PX * 2) {
                    val k = side / (PHOTO_PX * 2)
                    d.setTargetSize(info.size.width / k, info.size.height / k)
                }
                d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appCtx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_PX * 2) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        return appCtx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
    }

    fun removeProfilePhoto(id: String) { runCatching { profilePhotoFile(id).delete() } }

    /**
     * Makes a picture waiting under [pendingId] this profile's own. Returns the stamp to store in
     * [BrowserProfile.photo], or 0 if it could not be moved.
     */
    fun adoptProfilePhoto(id: String, pendingId: String): Long {
        val src = profilePhotoFile(pendingId)
        if (!src.exists()) return 0L
        val dst = profilePhotoFile(id).apply { parentFile?.mkdirs(); delete() }
        if (!src.renameTo(dst)) { src.delete(); return 0L }
        return dst.lastModified().takeIf { it != 0L } ?: System.currentTimeMillis()
    }

    fun activateProfile(id: String) {
        if (id != "default" && profiles.none { it.id == id }) return
        activeProfileId = id
        sp.edit { putString("activeProfileId", id) }
    }

    fun profileName(id: String): String =
        if (id == "default") defaultProfileName else profiles.firstOrNull { it.id == id }?.name ?: "Personal"

    // Per-profile locks (#4): presence in profileLocks means the lock is on. Method 0 = the phone's own
    // fingerprint/face/screen lock, method 1 = a custom PIN (stored only as a salted SHA-256 hash).
    // Kept under profileLock_<id> keys, deliberately outside the profiles JSON and excluded from
    // portable backups (exportPreferences). lockedProfiles is runtime-only: every enabled profile
    // starts locked on a fresh process, and profiles re-lock when switched away from and on background.
    private data class ProfileLockCfg(val method: Int, val salt: String, val hash: String)

    private val profileLocks = mutableMapOf<String, ProfileLockCfg>()
    val lockedProfiles = mutableStateListOf<String>()
    var profileLockVersion by mutableIntStateOf(0)
        private set

    private fun loadProfileLocks() {
        profileLocks.clear()
        lockedProfiles.clear()
        val ids = listOf("default") + profiles.map { it.id }
        ids.forEach { id ->
            val raw = sp.getString("profileLock_$id", null) ?: return@forEach
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: return@forEach
            val method = o.optInt("method", 0)
            val hash = o.optString("hash")
            if (method == 0 || hash.isNotBlank()) {
                profileLocks[id] = ProfileLockCfg(method, o.optString("salt"), hash)
                lockedProfiles += id
            }
        }
        profileLockVersion++
    }

    fun profileLockEnabled(id: String): Boolean {
        profileLockVersion
        return id in profileLocks
    }

    /** 0 = device lock (fingerprint/face/phone PIN), 1 = custom profile PIN. */
    fun profileLockMethod(id: String): Int {
        profileLockVersion
        return profileLocks[id]?.method ?: 0
    }

    fun isProfileLocked(id: String): Boolean = profileLockEnabled(id) && lockedProfiles.contains(id)

    fun lockProfile(id: String) {
        if (profileLockEnabled(id) && id !in lockedProfiles) {
            lockedProfiles += id
            profileLockVersion++
        }
    }

    fun unlockProfile(id: String) {
        if (lockedProfiles.remove(id)) profileLockVersion++
    }

    private fun pinHash(salt: String, pin: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest("$salt:$pin".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun saveProfileLock(id: String, cfg: ProfileLockCfg) {
        profileLocks[id] = cfg
        sp.edit {
            putString(
                "profileLock_$id",
                JSONObject().put("method", cfg.method).put("salt", cfg.salt).put("hash", cfg.hash).toString(),
            )
        }
        profileLockVersion++
        // Enabling from inside a profile (its own settings) must not lock the user out mid-setup;
        // enabling for another profile locks it straight away.
        if (id == activeProfileId) lockedProfiles.remove(id)
        else if (id !in lockedProfiles) lockedProfiles += id
    }

    fun setProfileLockSystem(id: String) = saveProfileLock(id, ProfileLockCfg(0, "", ""))

    fun setProfileLockPin(id: String, pin: String) {
        val salt = java.util.UUID.randomUUID().toString()
        saveProfileLock(id, ProfileLockCfg(1, salt, pinHash(salt, pin)))
    }

    fun clearProfileLock(id: String) {
        profileLocks.remove(id)
        lockedProfiles.remove(id)
        sp.edit { remove("profileLock_$id") }
        profileLockVersion++
    }

    fun checkProfilePin(id: String, pin: String): Boolean {
        val cfg = profileLocks[id] ?: return false
        if (cfg.method != 1 || cfg.hash.isBlank()) return false
        return java.security.MessageDigest.isEqual(
            cfg.hash.toByteArray(Charsets.UTF_8),
            pinHash(cfg.salt, pin).toByteArray(Charsets.UTF_8),
        )
    }
    fun profileContextId(id: String): String? = id.takeUnless { it == "default" }

    /** Settings snapshot for the password-encrypted portable backup. Firefox sign-in state and updater state stay device-local. */
    fun exportPreferences(): JSONObject {
        val excluded = setOf("syncPersistedState", "syncEnabled", "syncLastAt", "syncEmail", "syncLoginMigrationEmail", "updateDownloadId", "updateDownloadVersion", "updateDownloadSize", "updateLastCheck", "updateLastFailure", "updateVersion", "updateVersionCode", "updateApkUrl", "updateApkSize", "updateNotes", "updatePage")
        val o = JSONObject()
        // Profile lock hashes are device-local secrets: never export them, even in the encrypted backup.
        sp.all.filterKeys { it !in excluded && !it.startsWith("profileLock_") }.forEach { (k, v) ->
            when (v) {
                is Boolean, is Int, is Long, is Float, is String -> o.put(k, v)
                is Set<*> -> o.put(k, JSONArray(v.filterIsInstance<String>()))
            }
        }
        return o
    }

    fun importPreferences(o: JSONObject) {
        val keep = sp.all.filterKeys { it.startsWith("update") || it in setOf("syncPersistedState", "syncEnabled", "syncLastAt", "syncEmail", "syncLoginMigrationEmail") }
        sp.edit { clear() }
        sp.edit {
            keep.forEach { (k, v) -> when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is Long -> putLong(k, v); is Float -> putFloat(k, v); is String -> putString(k, v) } }
            o.keys().forEach { k ->
                val v = o.opt(k)
                when (v) {
                    is Boolean -> putBoolean(k, v)
                    is Int -> putInt(k, v)
                    is Long -> putLong(k, v)
                    is Double -> putFloat(k, v.toFloat())
                    is String -> putString(k, v)
                    is JSONArray -> putStringSet(k, (0 until v.length()).mapNotNull { v.optString(it) }.toSet())
                }
            }
        }
        delegates.forEach { it.refresh() }
        loadPins(); loadSpaces(); loadZoom(); loadHidden(); loadMediaPerms();
        fireproof.clear(); fireproof.addAll(loadSet("fireproof"))
        fireNever.clear(); fireNever.addAll(loadSet("fireNever"))
        neverSave.clear(); neverSave.addAll(loadSet("neverSave"))
        awake.clear(); awake.addAll(loadSet("awake"))
        loadProfiles()
    }

    fun loadSpaces() {
        spaces.clear()
        val arr = runCatching { JSONArray(sp.getString("spaces", "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            spaces += Space(o.optLong("id", i + 1L), o.optString("name", "Space"), o.optInt("color", i), o.optString("emoji", ""))
        }
    }

    fun saveSpaces() {
        val arr = JSONArray()
        spaces.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("emoji", it.emoji)) }
        sp.edit { putString("spaces", arr.toString()) }
    }

    /** Creates a space; returns null at the five-space limit. */
    fun addSpace(name: String, color: Int, emoji: String = ""): Space? {
        if (spaces.size >= 5) return null
        val id = (spaces.maxOfOrNull { it.id } ?: 0L) + 1L
        val s = Space(id, name.trim().ifBlank { "Space ${spaces.size + 1}" }.take(24), color, emoji.trim().take(4))
        spaces += s; saveSpaces(); return s
    }

    fun updateSpace(s: Space) {
        val i = spaces.indexOfFirst { it.id == s.id }
        if (i >= 0) { spaces[i] = s; saveSpaces() }
    }

    fun removeSpace(id: Long) {
        spaces.removeAll { it.id == id }
        saveSpaces()
        if (activeSpace == id) activeSpace = 0L
        val gone = pins.filter { it.space == id }
        if (gone.isNotEmpty()) { pins.removeAll { it.space == id }; savePins() }
        dev.latch.browser.browser.Browser.tabs.filter { it.space == id }.forEach { it.space = 0L }
    }

    fun pinsFor(space: Long): List<Pin> = pins.filter { it.space == space }

    // Firefox Sync. The account blob itself lives in FxaStore (Keystore-encrypted), not here.
    var syncEnabled by Pref("syncEnabled", false)
    var syncPersistedState by Pref("syncPersistedState", "")
    var syncLastAt by Pref("syncLastAt", 0L)
    var syncEngines by Pref("syncEngines", "tabs,bookmarks,passwords") // history is never synced
    var syncDeviceName by Pref("syncDeviceName", "")
    var syncEmail by Pref("syncEmail", "")
    var syncLoginMigrationEmail by Pref("syncLoginMigrationEmail", "")
    var pinsDirty by Pref("pinsDirty", false) // pins changed locally since the last push

    private fun seedPins() {
        pins += listOf(
            Pin("https://en.wikipedia.org/", "Wikipedia"),
            Pin("https://www.openstreetmap.org/", "OpenStreetMap"),
            Pin("https://news.ycombinator.com/", "Hacker News"),
            Pin("https://github.com/", "GitHub"),
        )
        savePins()
    }

    private fun loadPins() {
        pins.clear()
        val arr = runCatching { JSONArray(sp.getString("pins", "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            pins += Pin(o.getString("url"), o.optString("title"), o.optLong("space", 0L))
        }
        when {
            !sp.contains("pins") -> seedPins()
            // An empty list can be a fresh install whose defaults were never written (or a widget process
            // that read the file before the first launch). Seed once; after that, respect an empty list.
            pins.isEmpty() && !sp.getBoolean("pinsSeeded", false) -> {
                seedPins()
                sp.edit { putBoolean("pinsSeeded", true) }
            }
            pins.isNotEmpty() -> sp.edit { putBoolean("pinsSeeded", true) }
        }
    }

    private fun savePins() {
        val arr = JSONArray()
        pins.forEach { arr.put(JSONObject().put("url", it.url).put("title", it.title).put("space", it.space)) }
        sp.edit { putString("pins", arr.toString()) }
        dev.latch.browser.widget.PinsWidgetProvider.updateAll(appCtx)
    }

    /** URLs chosen for the pins widget; empty means “all pins”. */
    fun widgetPinList(): List<String> = runCatching {
        val a = JSONArray(widgetPinUrls.ifBlank { "[]" })
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    fun setWidgetPins(urls: List<String>) {
        widgetPinUrls = JSONArray(urls).toString()
        dev.latch.browser.widget.PinsWidgetProvider.updateAll(appCtx)
    }

    fun isPinned(url: String) = pins.any { sameUrl(it.url, url) }
    fun togglePin(url: String, title: String, space: Long = activeSpace): Boolean {
        val existing = pins.firstOrNull { sameUrl(it.url, url) && it.space == space }
        return if (existing != null) {
            pins.remove(existing); savePins(); pinsDirty = true; false
        } else {
            pins.add(Pin(url, title.ifBlank { url }, space)); savePins(); pinsDirty = true; true
        }
    }

    fun removePin(pin: Pin) { pins.remove(pin); savePins(); pinsDirty = true }

    /** Global pins only: spaces are local and never uploaded. */
    fun globalPins(): List<Pin> = pins.filter { it.space == 0L }

    fun setGlobalPins(list: List<Pin>) {
        val local = pins.filter { it.space != 0L }
        pins.clear(); pins.addAll(list.map { it.copy(space = 0L) }); pins.addAll(local); savePins()
    }

    /** Replaces the pins from a sync pull, without marking them dirty (they came from the server). */
    fun setPins(list: List<Pin>) {
        pins.clear(); pins.addAll(list); savePins()
    }

    fun samePinUrl(a: String, b: String) = sameUrl(a, b)

    private fun sameUrl(a: String, b: String) = a.trimEnd('/') == b.trimEnd('/')

    // Fire mode: sites that keep their cookies and logins, sites never to ask about, and every site
    // that may have stored something since the last burn.
    val fireproof = mutableStateListOf<String>()
    val fireNever = mutableStateListOf<String>()

    private fun loadSet(key: String): List<String> {
        val arr = runCatching { JSONArray(sp.getString(key, "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).map { arr.getString(it) }.distinct()
    }

    private fun saveSet(key: String, items: Collection<String>) = sp.edit { putString(key, JSONArray(items.distinct()).toString()) }

    fun setFireproof(domain: String, on: Boolean) {
        if (on) { if (domain !in fireproof) fireproof.add(domain); fireNever.remove(domain); saveSet("fireNever", fireNever) }
        else fireproof.remove(domain)
        saveSet("fireproof", fireproof)
    }

    fun neverFireproof(domain: String) { if (domain !in fireNever) { fireNever.add(domain); saveSet("fireNever", fireNever) } }

    // Sites the user never wants to save a password for.
    val neverSave = mutableStateListOf<String>()
    fun setNeverSave(domain: String, on: Boolean) {
        if (on) { if (domain !in neverSave) neverSave.add(domain) } else neverSave.remove(domain)
        saveSet("neverSave", neverSave)
    }

    // Sites whose tabs are never put to sleep (Site settings › Keep this site awake).
    val awake = mutableStateListOf<String>()
    fun isAwake(site: String) = site.isNotBlank() && site in awake
    fun setAwake(site: String, on: Boolean) {
        if (site.isBlank()) return
        if (on) { if (site !in awake) awake.add(site) } else awake.remove(site)
        saveSet("awake", awake)
    }

    // Elements hidden for good, per site: host -> CSS selectors (Menu › Hide).
    private val hiddenMap = HashMap<String, MutableList<String>>()
    /** Bumped when the hidden list changes, so screens showing it refresh. */
    val hiddenVersion = androidx.compose.runtime.mutableIntStateOf(0)

    private fun loadHidden() {
        val o = runCatching { JSONObject(sp.getString("hidden", "{}")!!) }.getOrDefault(JSONObject())
        o.keys().forEach { h ->
            val arr = o.optJSONArray(h) ?: return@forEach
            hiddenMap[h] = (0 until arr.length()).map { arr.getString(it) }.toMutableList()
        }
    }

    private fun saveHidden() {
        val o = JSONObject()
        hiddenMap.forEach { (h, list) -> if (list.isNotEmpty()) o.put(h, JSONArray(list)) }
        sp.edit { putString("hidden", o.toString()) }
        hiddenVersion.intValue++
    }

    fun hiddenFor(host: String): List<String> = hiddenMap[host].orEmpty()
    fun hiddenAll(): Map<String, List<String>> = hiddenMap
    fun addHidden(host: String, selector: String) {
        val list = hiddenMap.getOrPut(host) { mutableListOf() }
        if (selector !in list) { list += selector; saveHidden() }
    }
    fun removeHidden(host: String, selector: String) { if (hiddenMap[host]?.remove(selector) == true) saveHidden() }
    fun clearHidden(host: String) { if (hiddenMap.remove(host) != null) saveHidden() }
    fun forgetHidden(keep: (String) -> Boolean) { if (hiddenMap.keys.removeAll { !keep(it) }) saveHidden() }

    // Camera and microphone decisions, per site. GeckoView asks for these on every request and does not
    // remember the answer, so Latch keeps it here (Site settings shows the toggles).
    private val mediaPerms = HashMap<String, MutableMap<Int, Boolean>>()
    /** Bumped when a media decision changes, so screens showing it refresh. */
    val mediaPermVersion = androidx.compose.runtime.mutableIntStateOf(0)

    private fun loadMediaPerms() {
        mediaPerms.clear()
        val o = runCatching { JSONObject(sp.getString("mediaPerms", "{}")!!) }.getOrDefault(JSONObject())
        o.keys().forEach { host ->
            val m = o.optJSONObject(host) ?: return@forEach
            val decisions = HashMap<Int, Boolean>()
            m.keys().forEach { k ->
                val source = when (k) { "camera" -> 0; "microphone" -> 2; else -> -1 }
                if (source >= 0) decisions[source] = m.optBoolean(k)
            }
            if (decisions.isNotEmpty()) mediaPerms[host] = decisions
        }
    }

    private fun saveMediaPerms() {
        val o = JSONObject()
        mediaPerms.forEach { (host, decisions) ->
            if (decisions.isEmpty()) return@forEach
            val m = JSONObject()
            decisions.forEach { (source, allow) -> m.put(if (source == 0) "camera" else "microphone", allow) }
            o.put(host, m)
        }
        sp.edit { putString("mediaPerms", o.toString()) }
        mediaPermVersion.intValue++
    }

    fun mediaDecision(host: String, source: Int): Boolean? = mediaPerms[host]?.get(source)
    fun mediaPermissionsFor(host: String): Map<Int, Boolean> = mediaPerms[host]?.toSortedMap() ?: emptyMap()

    fun setMediaDecision(host: String, source: Int, allow: Boolean) {
        if (host.isBlank()) return
        mediaPerms.getOrPut(host) { HashMap() }[source] = allow
        saveMediaPerms()
    }

    fun forgetMediaPerms(keep: (String) -> Boolean) {
        if (mediaPerms.keys.removeAll { !keep(it) }) saveMediaPerms()
    }

    fun clearMediaPerms() {
        if (mediaPerms.isNotEmpty()) { mediaPerms.clear(); saveMediaPerms() }
    }

    private val touched by lazy { loadSet("fireTouched").toMutableSet() }
    fun touch(domain: String) { if (domain.isNotBlank() && touched.add(domain)) saveSet("fireTouched", touched) }
    fun touchedSites(): Set<String> = touched.toSet()
    fun clearTouched() { touched.clear(); saveSet("fireTouched", touched) }

    // Per-site zoom
    private val zoom = mutableMapOf<String, Float>()
    private fun loadZoom() {
        val o = runCatching { JSONObject(sp.getString("zoom", "{}")!!) }.getOrDefault(JSONObject())
        o.keys().forEach { zoom[it] = o.getDouble(it).toFloat() }
    }

    fun zoomFor(host: String) = zoom[host] ?: 1f
    fun zoomHosts(): Set<String> = zoom.keys.toSet()
    fun forgetZoom(keep: (String) -> Boolean) {
        zoom.keys.removeAll { !keep(it) }
        val o = JSONObject(); zoom.forEach { (k, v) -> o.put(k, v.toDouble()) }
        sp.edit { putString("zoom", o.toString()) }
    }
    fun setZoom(host: String, z: Float) {
        if (z == 1f) zoom.remove(host) else zoom[host] = z
        val o = JSONObject(); zoom.forEach { (k, v) -> o.put(k, v.toDouble()) }
        sp.edit { putString("zoom", o.toString()) }
    }
}
