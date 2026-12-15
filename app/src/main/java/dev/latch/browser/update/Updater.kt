package dev.latch.browser.update

import android.Manifest
import android.app.DownloadManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import dev.latch.browser.BuildConfig
import dev.latch.browser.MainActivity
import dev.latch.browser.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Release(
    val version: String,
    val versionCode: Int,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val page: String,
)

enum class UpdateState { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, INSTALLING, ERROR }

/** Checks GitHub releases for a newer version and installs it with the system package installer. */
object Updater {
    private const val API = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"
    private const val RELEASES = "https://github.com/${BuildConfig.UPDATE_REPO}/releases"
    const val LATEST_PAGE = "$RELEASES/latest"
    private val stableTag = Regex("""v?[0-9]+\.[0-9]+\.[0-9]+""")
    private const val CHECK_INTERVAL = 24 * 60 * 60 * 1000L
    private const val RETRY_INTERVAL = 15 * 60 * 1000L
    private const val CHANNEL = "updates"
    private const val DAILY_CHECK_JOB = 0x4C415443
    private const val INSTALL_JOB = 0x4C415444
    private const val NOTIFICATION_UPDATE = 0x41524B
    private const val NOTIFICATION_INSTALL = 0x41524C
    const val ACTION_SHOW = "dev.latch.browser.SHOW_UPDATE"

    val state = mutableStateOf(UpdateState.IDLE)
    val latest = mutableStateOf<Release?>(null)
    val progress = mutableFloatStateOf(0f)
    val message = mutableStateOf("")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private val checkLock = Any()
    private val completionLock = Any()
    private val completingDownloads = mutableSetOf<Long>()
    @Volatile private var checkRunning = false
    private lateinit var ctx: Context

    fun init(c: Context) {
        if (::ctx.isInitialized) return
        ctx = c.applicationContext
        val old = File(ctx.cacheDir, "update")
        kotlin.concurrent.thread(name = "latch-update-clean") { runCatching { old.deleteRecursively() } }
        restoreLatest()
        if (Prefs.autoUpdate) scheduleDailyCheck() else cancelDailyCheck()
        refreshDownloadState()
        if (state.value == UpdateState.DOWNLOADING) startDownloadPolling()
    }

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** Background check, once a day, or again after 15 minutes when the last one failed. */
    fun checkIfDue() {
        if (!Prefs.autoUpdate) return
        startCheck(notify = true, dueOnly = true)
    }

    internal fun isDue(now: Long, success: Long, failure: Long): Boolean {
        val elapsed = now - maxOf(success, failure)
        val interval = if (failure > success) RETRY_INTERVAL else CHECK_INTERVAL
        return (success == 0L && failure == 0L) || elapsed < 0 || elapsed >= interval
    }

    fun setAutomaticUpdates(enabled: Boolean) {
        Prefs.autoUpdate = enabled
        if (enabled) {
            scheduleDailyCheck()
            checkIfDue()
        } else cancelDailyCheck()
    }

    fun scheduleDailyCheck() {
        if (!::ctx.isInitialized || !Prefs.autoUpdate) return
        val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
        // Keep the original cadence across app launches instead of resetting the 24-hour timer each time.
        if (scheduler.getPendingJob(DAILY_CHECK_JOB) != null) return
        val job = JobInfo.Builder(DAILY_CHECK_JOB, ComponentName(ctx, UpdateCheckJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setPeriodic(CHECK_INTERVAL)
            .build()
        runCatching { scheduler.schedule(job) }
    }

    private fun cancelDailyCheck() {
        if (!::ctx.isInitialized) return
        runCatching { ctx.getSystemService(JobScheduler::class.java)?.cancel(DAILY_CHECK_JOB) }
    }

    fun runScheduledCheck(onFinished: () -> Unit) {
        if (!Prefs.autoUpdate) { onFinished(); return }
        startCheck(notify = true, dueOnly = true, onFinished = onFinished)
    }

    fun check(notify: Boolean = false) = startCheck(notify = notify, dueOnly = false)

    private fun startCheck(notify: Boolean, dueOnly: Boolean, onFinished: (() -> Unit)? = null) {
        val now = System.currentTimeMillis()
        var skip = false
        synchronized(checkLock) {
            val success = Prefs.updateLastCheck.toLongOrNull() ?: 0L
            val failure = Prefs.updateLastFailure.toLongOrNull() ?: 0L
            if (checkRunning || state.value == UpdateState.DOWNLOADING || state.value == UpdateState.INSTALLING ||
                (dueOnly && !isDue(now, success, failure))
            ) skip = true
            else checkRunning = true
        }
        if (skip) { onFinished?.invoke(); return }
        state.value = UpdateState.CHECKING
        message.value = ""
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { fetchLatest() } }
            r.onSuccess { rel ->
                Prefs.updateLastCheck = System.currentTimeMillis().toString()
                Prefs.updateLastFailure = "0"
                latest.value = rel
                if (isNewer(rel.version, rel.versionCode, currentVersion, BuildConfig.VERSION_CODE)) {
                    saveLatest(rel)
                    state.value = UpdateState.AVAILABLE
                    if (notify) notifyAvailable(rel)
                } else {
                    clearSavedLatest()
                    state.value = UpdateState.UP_TO_DATE
                }
            }.onFailure {
                Prefs.updateLastFailure = System.currentTimeMillis().toString()
                message.value = "Couldn't reach GitHub. Check your connection."
                state.value = UpdateState.ERROR
            }
            synchronized(checkLock) { checkRunning = false }
            onFinished?.invoke()
        }
    }

    /** The latest release: from the GitHub API, or from the releases website when the API can't be reached. */
    internal fun fetchLatest(
        api: () -> Release = ::fetchFromApi,
        web: () -> Release = ::fetchFromWeb,
    ): Release = try {
        api()
    } catch (_: Exception) {
        web()
    }

    private fun connection(url: String) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 10_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Latch/$currentVersion")
        }

    private fun fetchFromApi(): Release {
        val conn = connection(API)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.getString("tag_name")
            require(stableTag.matches(tag)) { "Unexpected release tag" }
            val assets = json.getJSONArray("assets")
            val releaseAssets = (0 until assets.length()).map { assets.getJSONObject(it) }
            val apks = releaseAssets
                .filter { it.getString("name").endsWith(".apk") }
            val asset = pickAsset(apks) ?: error("No APK for this phone")
            val meta = releaseAssets.firstOrNull { it.getString("name") == "latch-update.json" }
                ?.let { runCatching { JSONObject(readText(it.getString("browser_download_url"))) }.getOrNull() }
            return Release(
                version = meta?.optString("versionName")?.takeIf { it.isNotBlank() }
                    ?: tag.removePrefix("v"),
                versionCode = meta?.optInt("versionCode", 0) ?: 0,
                notes = json.optString("body", ""),
                apkUrl = asset.getString("browser_download_url"),
                apkSize = asset.optLong("size", 0L),
                page = json.optString("html_url", ""),
            )
        } finally {
            conn.disconnect()
        }
    }

    // github.com/<repo>/releases/latest redirects straight to the newest stable tag, even when api.github.com
    // is unavailable (rate limit, blocked host), so the check can still find the release.
    private fun fetchFromWeb(): Release {
        val conn = connection(LATEST_PAGE)
        val release = try {
            conn.requestMethod = "HEAD"
            check(conn.responseCode in setOf(301, 302, 303, 307, 308)) { "HTTP ${conn.responseCode}" }
            releaseFromRedirect(checkNotNull(conn.getHeaderField("Location")), Build.SUPPORTED_ABIS)
        } finally {
            conn.disconnect()
        }
        if (!isNewer(release.version, release.versionCode, currentVersion, BuildConfig.VERSION_CODE)) return release

        // A tag can exist before all APKs have been uploaded: don't offer an update that isn't there yet.
        val asset = connection(release.apkUrl)
        try {
            asset.requestMethod = "HEAD"
            check(asset.responseCode in setOf(200, 302, 303, 307, 308)) { "HTTP ${asset.responseCode}" }
            return release
        } finally {
            asset.disconnect()
        }
    }

    internal fun releaseFromRedirect(location: String, abis: Array<String>): Release {
        val page = URL(URL(LATEST_PAGE), location).toExternalForm()
        val tag = page.removePrefix("$RELEASES/tag/")
        require(stableTag.matches(tag)) { "Unexpected release page" }
        val name = abis.firstNotNullOfOrNull { apkName(it, tag) } ?: error("No APK for this phone")
        // Pin the download to the version shown, even if another release ships before installation.
        return Release(tag.removePrefix("v"), 0, "", "$RELEASES/download/$tag/$name", 0L, page)
    }

    private fun apkName(abi: String, tag: String): String? = when (abi) {
        "arm64-v8a" -> "latch-$tag-arm64.apk"
        "armeabi-v7a" -> "latch-$tag-armeabi-v7a.apk"
        "x86_64" -> "latch-$tag-x86_64.apk"
        else -> null
    }

    /**
     * The APK built for this device's CPU. Releases ship Latch-<tag>-arm64.apk,
     * Latch-<tag>-armeabi-v7a.apk (32-bit Android Go phones) and -x86_64 for emulators;
     * any Latch-<abi>.apk is recognised in case more builds are added later.
     */
    private fun pickAsset(apks: List<JSONObject>): JSONObject? {
        fun named(n: String) = apks.firstOrNull { it.getString("name").equals(n, ignoreCase = true) }
        for (abi in Build.SUPPORTED_ABIS) {
            val aliases = when (abi) {
                "arm64-v8a" -> listOf("arm64-v8a", "arm64", "aarch64")
                "x86_64" -> listOf("x86_64", "x64")
                "armeabi-v7a" -> listOf("armeabi-v7a", "armv7")
                else -> listOf(abi)
            }
            for (alias in aliases) {
                named("Latch-$alias.apk")?.let { return it }
                named("Latch-$alias-release.apk")?.let { return it }
                apks.firstOrNull {
                    val n = it.getString("name")
                    n.endsWith(".apk", ignoreCase = true) && n.contains(alias, ignoreCase = true)
                }?.let { return it }
            }
            if (abi == "arm64-v8a") named("Latch.apk")?.let { return it }
        }
        // Old Ark releases, in case a fork user still points at one.
        return apks.firstOrNull {
            val n = it.getString("name")
            n.endsWith(".apk", ignoreCase = true) && (n.contains("ark", ignoreCase = true) || n.contains("latch", ignoreCase = true))
        }
    }

    internal fun isNewer(remote: String, remoteCode: Int, local: String, localCode: Int): Boolean {
        // A versionCode is authoritative when both sides have one: two releases can share a versionName
        // (1.8.0 rebuilt) while only the code tells them apart.
        if (remoteCode > 0 && localCode > 0) return remoteCode > localCode
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun saveLatest(release: Release) {
        Prefs.updateVersion = release.version
        Prefs.updateVersionCode = release.versionCode
        Prefs.updateApkUrl = release.apkUrl
        Prefs.updateApkSize = release.apkSize
        Prefs.updateNotes = release.notes
        Prefs.updatePage = release.page
    }

    private fun restoreLatest() {
        val version = Prefs.updateVersion
        val url = Prefs.updateApkUrl
        if (version.isBlank() || url.isBlank()) return
        val release = Release(version, Prefs.updateVersionCode, Prefs.updateNotes, url, Prefs.updateApkSize, Prefs.updatePage)
        if (isNewer(release.version, release.versionCode, currentVersion, BuildConfig.VERSION_CODE)) {
            latest.value = release
            state.value = UpdateState.AVAILABLE
        } else clearSavedLatest()
    }

    private fun clearSavedLatest() {
        Prefs.updateVersion = ""
        Prefs.updateVersionCode = 0
        Prefs.updateApkUrl = ""
        Prefs.updateApkSize = 0L
        Prefs.updateNotes = ""
        Prefs.updatePage = ""
        latest.value = null
    }

    private fun readText(url: String): String {
        var target = URL(url)
        var conn: HttpURLConnection
        while (true) {
            conn = (target.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000; readTimeout = 15_000
                setRequestProperty("User-Agent", "Latch/$currentVersion")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val next = conn.getHeaderField("Location") ?: error("redirect without a location")
                target = URL(target, next); conn.disconnect(); continue
            }
            if (code != 200) error("HTTP $code")
            break
        }
        return try {
            conn.inputStream.bufferedReader().use { it.readText().take(256 * 1024) }
        } finally { conn.disconnect() }
    }

    /** Downloads the release APK and hands it to the system installer. */
    fun install(activity: Context) {
        val rel = latest.value ?: return
        if (state.value == UpdateState.DOWNLOADING || state.value == UpdateState.INSTALLING || Prefs.updateDownloadId >= 0L) return
        if (!activity.packageManager.canRequestPackageInstalls()) {
            message.value = "Allow Latch to install apps, then tap Update again."
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        message.value = ""
        val file = updateFile(rel.version)
        val result = runCatching {
            file.parentFile?.mkdirs()
            if (file.exists() && !file.delete()) error("Couldn't prepare the update file")
            val request = DownloadManager.Request(Uri.parse(rel.apkUrl))
                .setTitle("Latch ${rel.version}")
                .setDescription("Downloading update…")
                .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, file.name)
            val id = ctx.getSystemService(DownloadManager::class.java).enqueue(request)
            Prefs.updateDownloadVersion = rel.version
            Prefs.updateDownloadSize = rel.apkSize
            Prefs.updateDownloadId = id
            state.value = UpdateState.DOWNLOADING
            progress.floatValue = 0f
            startDownloadPolling()
        }
        result.onFailure { fail("Update failed: ${it.message ?: it.javaClass.simpleName}") }
    }

    private fun updateFile(version: String): File {
        val safeVersion = version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: error("App storage isn't available")
        return File(dir, "latch-update-$safeVersion.apk")
    }

    private fun startDownloadPolling() {
        main.removeCallbacks(downloadPoll)
        main.post(downloadPoll)
    }

    private val downloadPoll = object : Runnable {
        override fun run() {
            refreshDownloadState()
            if (Prefs.updateDownloadId >= 0L && state.value == UpdateState.DOWNLOADING) {
                main.postDelayed(this, 900L)
            }
        }
    }

    /** Reconnect the UI and completion receiver to DownloadManager, which owns the transfer process. */
    fun refreshDownloadState() {
        if (!::ctx.isInitialized) return
        val id = Prefs.updateDownloadId
        if (id < 0L) return
        val version = Prefs.updateDownloadVersion
        if (latest.value == null && version.isNotBlank()) {
            latest.value = Release(version, 0, "", "", Prefs.updateDownloadSize, "")
        }
        val manager = ctx.getSystemService(DownloadManager::class.java)
        val cursor = runCatching { manager.query(DownloadManager.Query().setFilterById(id)) }.getOrNull()
        if (cursor == null) { onDownloadFailed(id, "The update download was not found."); return }
        cursor.use {
            if (!it.moveToFirst()) { onDownloadFailed(id, "The update download was not found."); return }
            when (it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED -> {
                    val done = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)).takeIf { n -> n > 0L }
                        ?: Prefs.updateDownloadSize
                    state.value = UpdateState.DOWNLOADING
                    if (total > 0L) progress.floatValue = (done.toFloat() / total).coerceIn(0f, 1f)
                }
                DownloadManager.STATUS_SUCCESSFUL -> onDownloadComplete(id)
                DownloadManager.STATUS_FAILED -> {
                    val why = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    onDownloadFailed(id, "Download failed ($why). Tap Update to try again.")
                }
            }
        }
    }

    /** Called by the system's DOWNLOAD_COMPLETE broadcast, including after Android recreated the app process. */
    fun onDownloadBroadcast(id: Long) {
        if (id == Prefs.updateDownloadId) refreshDownloadState()
    }

    private fun onDownloadComplete(id: Long) {
        synchronized(completionLock) {
            if (id != Prefs.updateDownloadId) return
        }
        state.value = UpdateState.INSTALLING
        val scheduler = ctx.getSystemService(JobScheduler::class.java)
        val job = JobInfo.Builder(INSTALL_JOB, ComponentName(ctx, UpdateInstallJobService::class.java))
            .setMinimumLatency(0L)
            .build()
        val result = runCatching { scheduler?.schedule(job) ?: JobScheduler.RESULT_FAILURE }
        if (result.getOrDefault(JobScheduler.RESULT_FAILURE) < JobScheduler.RESULT_SUCCESS) {
            fail("The APK downloaded, but Android couldn't start its installer task. Open Latch to retry.")
            notifyUpdateIssue("Latch update is ready", "Open Latch to finish installing the downloaded update.")
        }
    }

    /** Runs in a JobService so Android keeps the post-download verification and installer handoff alive. */
    fun runInstallJob(onFinished: () -> Unit) {
        val id = Prefs.updateDownloadId
        if (id < 0L) { main.post(onFinished); return }
        synchronized(completionLock) {
            if (!completingDownloads.add(id)) { main.post(onFinished); return }
        }
        kotlin.concurrent.thread(name = "latch-update-install") {
            var failure: Throwable? = null
            try {
                val version = Prefs.updateDownloadVersion.ifBlank { Prefs.updateVersion.ifBlank { currentVersion } }
                val apk = updateFile(version)
                if (!apk.isFile) error("The downloaded APK is missing")
                val expected = Prefs.updateDownloadSize
                if (expected > 0L && apk.length() != expected) error("The download was incomplete")
                verifySigner(apk)
                commit(apk)
                Prefs.updateDownloadId = -1L
            } catch (t: Throwable) {
                failure = t
                Prefs.updateDownloadId = -1L
            } finally {
                synchronized(completionLock) { completingDownloads.remove(id) }
            }
            main.post {
                val error = failure
                if (error == null) {
                    state.value = UpdateState.INSTALLING
                    message.value = ""
                } else {
                    fail("Update failed: ${error.message ?: error.javaClass.simpleName}")
                    notifyUpdateIssue("Latch update failed", error.message ?: "Tap Settings › Updates to try again")
                }
                onFinished()
            }
        }
    }

    private fun onDownloadFailed(id: Long, why: String) {
        if (id != Prefs.updateDownloadId) return
        Prefs.updateDownloadId = -1L
        main.removeCallbacks(downloadPoll)
        fail(why)
        notifyUpdateIssue("Latch update download failed", why)
    }

    /**
     * The release APK must carry the same signing certificate as this install. Without this check a repo
     * takeover (or a mistyped UPDATE_REPO) could hand Android a different package that either fails late
     * in the installer or, worse, installs a lookalike under another name.
     */
    private fun verifySigner(apk: File) {
        val expected = BuildConfig.UPDATE_CERT_SHA256
        if (expected.isBlank()) return
        val pm = ctx.packageManager
        val info = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNATURES)
        } ?: error("The update is not a valid APK")
        val sig = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()
        } ?: error("The update is not signed")
        val sha = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (!sha.equals(expected, ignoreCase = true)) error("The update was signed with a different key")
    }

    private fun commit(apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out, 256 * 1024) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java).setPackage(ctx.packageName), flags)
            session.commit(pending.intentSender)
        }
    }

    internal fun fail(msg: String) {
        main.post {
            message.value = msg
            state.value = if (latest.value != null) UpdateState.AVAILABLE else UpdateState.ERROR
        }
    }

    private fun notifyAvailable(rel: Release) {
        postNotification(
            NOTIFICATION_UPDATE,
            "Latch ${rel.version} is available",
            "Tap to review and install the update",
            Intent(ctx, MainActivity::class.java).setAction(ACTION_SHOW),
            autoCancel = true,
        )
    }

    fun notifyInstallConfirmation(confirm: Intent) {
        postNotification(
            NOTIFICATION_INSTALL,
            "Finish updating Latch",
            "Tap to confirm the Android install",
            confirm,
            autoCancel = true,
        )
    }

    fun notifyUpdateIssue(title: String, detail: String) {
        postNotification(
            NOTIFICATION_INSTALL,
            title,
            detail,
            Intent(ctx, MainActivity::class.java).setAction(ACTION_SHOW),
            autoCancel = true,
        )
    }

    private fun postNotification(id: Int, title: String, text: String, target: Intent, autoCancel: Boolean) {
        if (!::ctx.isInitialized) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, id,
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = android.app.Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(autoCancel)
            .build()
        nm.notify(id, n)
    }

    fun installSucceeded() {
        val version = Prefs.updateDownloadVersion
        if (version.isNotBlank()) runCatching { updateFile(version).delete() }
        Prefs.updateDownloadVersion = ""
        Prefs.updateDownloadSize = 0L
        clearSavedLatest()
        main.post { state.value = UpdateState.UP_TO_DATE; message.value = "Latch updated successfully." }
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_UPDATE)
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_INSTALL)
    }
}

class UpdateDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Updater.onDownloadBroadcast(intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L))
    }
}

class UpdateCheckJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Updater.runScheduledCheck { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}

class UpdateInstallJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Updater.runInstallJob { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let { Updater.notifyInstallConfirmation(it) }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.installSucceeded()
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.fail("Update cancelled.")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                Updater.fail("This install was signed with a different key. Uninstall it and install the APK from GitHub once.")
            else -> Updater.fail("Update failed (${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: status})")
        }
    }
}
