package dev.latch.browser

import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.latch.browser.browser.Browser
import dev.latch.browser.browser.Downloads
import dev.latch.browser.browser.Engine
import dev.latch.browser.browser.Fire
import dev.latch.browser.browser.Host
import dev.latch.browser.browser.Notifier
import dev.latch.browser.browser.PwaManifest
import dev.latch.browser.browser.Req
import dev.latch.browser.browser.Tab
import dev.latch.browser.browser.Pwas
import dev.latch.browser.data.HistoryStore
import dev.latch.browser.data.Prefs
import dev.latch.browser.ui.LatchRoot
import dev.latch.browser.ui.LatchTheme
import dev.latch.browser.ui.ProfileLockScreen
import dev.latch.browser.ui.Snack
import java.io.File

class MainActivity : ComponentActivity(), Host {
    companion object {
        private val LOCK_DELAYS = longArrayOf(0, 60_000, 300_000, 900_000, 1_800_000)
        const val ACTION_WEB_NOTIFICATION = "dev.latch.browser.WEB_NOTIFICATION"
        const val ACTION_OPEN_DOWNLOADS = "dev.latch.browser.OPEN_DOWNLOADS"
        const val ACTION_WIDGET_SEARCH = "dev.latch.browser.WIDGET_SEARCH"
        const val ACTION_WIDGET_VOICE = "dev.latch.browser.WIDGET_VOICE"
        const val ACTION_WIDGET_PRIVATE = "dev.latch.browser.WIDGET_PRIVATE"
        var snack by mutableStateOf<Snack?>(null)
        /** Text to pre-fill into a freshly opened search sheet (from share / process text). */
        var pendingSearch by mutableStateOf<String?>(null)
        /** Bumped on every search intent, so a request is handled even when [pendingSearch] has the same value. */
        var searchRequests by mutableIntStateOf(0)
        /** Open the search sheet and start voice input once it is up (search widget mic). */
        var pendingVoice by mutableStateOf(false)
        var inPip by mutableStateOf(false)
        /** Set when the "update available" notification is tapped: Root opens Settings. */
        var pendingUpdate by mutableStateOf(false)
        /** Set when a download notification is tapped: Root opens Downloads. */
        var pendingDownloads by mutableStateOf(false)
        /** App lock: true while Latch is covered and waiting for a fingerprint, face or screen-lock check. */
        var locked by mutableStateOf(false)
        /** Bumped each time another app hands Latch a link or text to open: Root clears any sheet covering the new tab. */
        var openedFromIntent by mutableStateOf(0)
        /** Latch was started to open a link (not from the launcher), so it shouldn't open into the empty search sheet. */
        var launchedWithLink = false
        /** True on the first activity of a fresh process: the one launch where "When Latch starts" applies. */
        var coldStart = false
        private var activityCreated = false
        private const val STATE_INTENT_ACTION = "latch.intent.action"
        private const val STATE_INTENT_DATA = "latch.intent.data"

        private val LINK_ACTIONS = setOf(Intent.ACTION_VIEW, Intent.ACTION_WEB_SEARCH, Intent.ACTION_SEARCH, Intent.ACTION_SEND, Intent.ACTION_PROCESS_TEXT)

        /**
         * Intents that ask for a screen or sheet rather than opening a page. If Android recreates the activity
         * from its saved state after the process was killed, the new intent was not handled yet, so these are
         * still acted on; a re-created [Intent.ACTION_VIEW] is skipped to avoid opening the same link twice.
         */
        private val REPLAY_ACTIONS = setOf(
            ACTION_WIDGET_SEARCH, ACTION_WIDGET_VOICE, ACTION_WIDGET_PRIVATE, ACTION_OPEN_DOWNLOADS,
            Intent.ACTION_ASSIST, dev.latch.browser.update.Updater.ACTION_SHOW,
            "dev.latch.browser.NEW_TAB", "dev.latch.browser.NEW_PRIVATE",
        )

        private val SEARCH_ACTIONS = setOf(
            ACTION_WIDGET_SEARCH, ACTION_WIDGET_VOICE, ACTION_WIDGET_PRIVATE,
            Intent.ACTION_ASSIST, "dev.latch.browser.NEW_TAB", "dev.latch.browser.NEW_PRIVATE",
        )
    }

    /** A system sheet we opened ourselves (file picker, camera, voice) is up: coming back from it doesn't re-lock. */
    private var ownSheetOpen = false

    /** A picker opened from Latch's own screens (a profile's picture) is up, or has just closed. */
    fun ownSheet(open: Boolean) { ownSheetOpen = open }
    private var authInFlight = false
    private var authCb: ((Boolean) -> Unit)? = null
    private val credLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = authCb; authCb = null; authInFlight = false
        cb?.invoke(res.resultCode == RESULT_OK)
    }

    private class PermRequest(val perms: Array<String>, val cb: (Boolean) -> Unit)
    private val permQueue = ArrayDeque<PermRequest>()
    private var permRunning = false
    private var permCb: ((Boolean) -> Unit)? = null
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val cb = permCb; permCb = null; permRunning = false
        cb?.invoke(res.isNotEmpty() && res.values.all { it })
        pumpPermissions()
    }

    private var fileCb: ((Array<Uri>?) -> Unit)? = null
    private var cameraUri: Uri? = null
    private val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        ownSheetOpen = false
        val cb = fileCb; fileCb = null
        val data = res.data
        val uris: Array<Uri>? = when {
            res.resultCode != RESULT_OK -> null
            data?.clipData != null -> Array(data.clipData!!.itemCount) { data.clipData!!.getItemAt(it).uri }
            data?.data != null -> arrayOf(data.data!!)
            cameraUri != null -> arrayOf(cameraUri!!)
            else -> null
        }
        cameraUri = null
        cb?.invoke(uris)
    }

    // GeckoView launching system UI for a page: passkey and security-key sheets (Google's FIDO service
    // on Android 13 and older, or when the Credential Manager hands over to it), and similar.
    private var pendingGecko: org.mozilla.geckoview.GeckoResult<Intent>? = null
    private val geckoLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        ownSheetOpen = false
        val r = pendingGecko; pendingGecko = null
        if (res.resultCode == RESULT_OK) r?.complete(res.data ?: Intent()) else r?.completeExceptionally(Exception("Cancelled"))
    }

    // Passwords export: Android's "save as" picker.
    private var exportText: String? = null
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        ownSheetOpen = false
        val text = exportText; exportText = null
        if (uri == null || text == null) return@registerForActivityResult
        runCatching { contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
            .onSuccess { snack("Passwords exported. Keep that file somewhere safe: anyone who opens it can read them.") }
            .onFailure { snack("Couldn't save the file") }
    }

    fun exportPasswords(csv: String) {
        exportText = csv
        ownSheetOpen = true
        runCatching { exportLauncher.launch("Latch passwords.csv") }.onFailure { ownSheetOpen = false; exportText = null }
    }

    private var voiceCb: ((String) -> Unit)? = null
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        ownSheetOpen = false
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (text != null) voiceCb?.invoke(text)
        voiceCb = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Perf.mark("onCreate")
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        coldStart = !activityCreated
        activityCreated = true
        // All four are already up when the process was started normally (LatchApp); these are no-ops then.
        Prefs.init(this)
        HistoryStore.init(this)
        dev.latch.browser.net.Net.init(this)
        Engine.init(this)
        Perf.mark("engine")
        Notifier.ensureChannels(this)
        Downloads.init(this)
        Pwas.init(this)
        Notifier.cleanupStaleDownloads(this)
        Engine.runtime.webNotificationDelegate = Notifier
        Engine.runtime.activityDelegate = org.mozilla.geckoview.GeckoRuntime.ActivityDelegate { pi ->
            val r = org.mozilla.geckoview.GeckoResult<Intent>()
            runOnUiThread {
                pendingGecko?.completeExceptionally(Exception("Replaced"))
                pendingGecko = r
                ownSheetOpen = true
                runCatching { geckoLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(pi).build()) }
                    .onFailure { ownSheetOpen = false; pendingGecko = null; r.completeExceptionally(it) }
            }
            r
        }
        Engine.runtime.orientationController.delegate = object : org.mozilla.geckoview.OrientationController.OrientationDelegate {
            override fun onOrientationLock(aOrientation: Int): org.mozilla.geckoview.GeckoResult<org.mozilla.geckoview.AllowOrDeny> {
                lockOrientation(aOrientation); return org.mozilla.geckoview.GeckoResult.allow()
            }

            override fun onOrientationUnlock() = lockOrientation(null)
        }
        Engine.runtime.serviceWorkerDelegate = org.mozilla.geckoview.GeckoRuntime.ServiceWorkerDelegate { url ->
            val t = Browser.newTab(null)
            org.mozilla.geckoview.GeckoResult.fromValue(Browser.ensureSession(t).also { it.loadUri(url) })
        }
        Browser.host = this
        Browser.init(this)
        Engine.ensureAdBlocker(this)
        if (Prefs.appLock) locked = true
        applyRecentsPrivacy()
        // Fire mode: a fresh start (not a re-creation of a running Latch) erases everything that isn't fireproofed.
        if (Prefs.forget && savedInstanceState == null) Fire.burn()
        // Opened with a link: don't flash the search sheet (which also offers the clipboard) while fire mode
        // finishes clearing and the link's tab is created.
        launchedWithLink = savedInstanceState == null && intent?.action in LINK_ACTIONS
        // Recreated after Android killed the process: the intent may be a fresh link or a search action that was
        // never handled. Only skip the original intent that this saved state already dealt with.
        val handledBefore = savedInstanceState != null &&
            savedInstanceState.getString(STATE_INTENT_ACTION) == intent?.action &&
            savedInstanceState.getString(STATE_INTENT_DATA) == intent?.dataString
        if (!handledBefore || intent?.action in REPLAY_ACTIONS) Fire.whenReady { handleIntent(intent) }
        Perf.mark("browser")
        if (Perf.on) window.decorView.post { Perf.mark("firstFrame") }
        setContent {
            LatchTheme {
                val profileLocked = Prefs.isProfileLocked(Prefs.activeProfileId)
                // Recents concealing follows the app lock and whichever profile is active right now.
                SideEffect { applyRecentsPrivacy() }
                // Locked (app or active profile): nothing of the browser is composed at all, so no page,
                // sheet or dialog can show through.
                if (!locked && !profileLocked) LatchRoot(this)
                androidx.compose.animation.AnimatedVisibility(
                    Fire.burning,
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150)),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(450)),
                ) { dev.latch.browser.ui.BurnScreen() }
                if (locked) dev.latch.browser.ui.LockScreen(onUnlock = { unlock() }, onLeave = { moveTaskToBack(true) })
                else if (profileLocked) ProfileLockScreen(this, onLeave = { moveTaskToBack(true) })
            }
        }
    }

    override fun onDestroy() {
        // Leaving Latch for good (swiped away, or closed by the system for the user) burns right away
        // instead of waiting for the next start.
        if (isFinishing && !isChangingConfigurations && Prefs.forget) Fire.burn()
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        Browser.onForeground()
        // The app lock can wait a while after Latch is left before it asks again.
        if (!locked && leftAt > 0 && Prefs.appLock && !Prefs.profileLockEnabled(Prefs.activeProfileId) &&
            android.os.SystemClock.elapsedRealtime() - leftAt >= LOCK_DELAYS[Prefs.lockAfter.coerceIn(0, 4)]
        ) locked = true
        leftAt = 0
        if (locked && !authInFlight) window.decorView.post { if (locked && !isFinishing) unlock() }
    }

    override fun onStop() {
        super.onStop()
        // Latch is off screen: the page in front stops drawing and running timers, tabs are saved, and the save
        // is on disk before Android may freeze or kill the process. A system sheet the page asked for (file
        // picker, passkey, print) leaves the page as it is.
        if (!isChangingConfigurations) {
            Browser.onBackground(keepActive = ownSheetOpen || authInFlight || inPip)
            dev.latch.browser.data.SessionStore.flush()
            Downloads.flush()
        }
        if (Prefs.appLock && !authInFlight && !ownSheetOpen && !isChangingConfigurations) {
            // A profile lock is its own, immediate lock; the app lock can be told to wait.
            val wait = Prefs.lockAfter in 1..4 && !Prefs.profileLockEnabled(Prefs.activeProfileId)
            if (wait) leftAt = android.os.SystemClock.elapsedRealtime() else locked = true
        }
        // Backgrounding re-locks the active profile too (same exemptions as the app lock above).
        if (!authInFlight && !ownSheetOpen && !isChangingConfigurations) Prefs.lockProfile(Prefs.activeProfileId)
    }

    /** When Latch was left, for [Prefs.lockAfter]: 0 means "locked already". */
    private var leftAt = 0L

    /**
     * With the app lock on, or while a lock-enabled profile is active, Android 13+ shows a blank card
     * for Latch in Recents; older Android gets FLAG_SECURE for the same effect.
     */
    fun applyRecentsPrivacy() {
        val hide = Prefs.appLock || Prefs.profileLockEnabled(Prefs.activeProfileId)
        // The screenshot restriction covers recordings, screen sharing and the Recents card too.
        if (Prefs.noScreenshots) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hide)
            else if (hide) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun canAuthenticate(): Boolean = getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true

    /** Fingerprint, face or the phone's PIN / pattern / password. */
    fun authenticate(title: String, subtitle: String? = null, cb: (Boolean) -> Unit) {
        if (authInFlight) return
        val km = getSystemService(android.app.KeyguardManager::class.java)
        if (km == null || !km.isDeviceSecure) { cb(false); return }
        authInFlight = true
        if (Build.VERSION.SDK_INT >= 30) {
            val b = android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle(title)
                .setAllowedAuthenticators(
                    android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                )
            if (subtitle != null) b.setSubtitle(subtitle)
            b.build().authenticate(android.os.CancellationSignal(), mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) {
                    authInFlight = false; cb(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    authInFlight = false; cb(false)
                }
            })
        } else {
            @Suppress("DEPRECATION")
            val i = km.createConfirmDeviceCredentialIntent(title, subtitle)
            if (i == null) { authInFlight = false; cb(true); return }
            authCb = cb
            runCatching { credLauncher.launch(i) }.onFailure { authInFlight = false; authCb = null; cb(false) }
        }
    }

    private fun unlock() {
        if (!Prefs.appLock) { locked = false; return }
        // The phone's screen lock was removed, so there's nothing to check against: let the user in.
        if (!canAuthenticate()) { locked = false; snack("App lock is paused: your phone has no screen lock"); return }
        authenticate("Unlock Latch") { ok -> if (ok) locked = false }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Fire.whenReady { handleIntent(intent) }
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        if (i.action in LINK_ACTIONS) openedFromIntent++
        when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.let { Browser.newTab(it) }
            Intent.ACTION_WEB_SEARCH, Intent.ACTION_SEARCH -> i.getStringExtra("query")?.let { Browser.open(it, inNewTab = true) }
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { txt ->
                val url = Regex("https?://\\S+").find(txt)?.value
                if (url != null) Browser.newTab(url) else Browser.open(txt, inNewTab = true)
            }
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.let { Browser.open(it, inNewTab = true) }
            Intent.ACTION_ASSIST -> pendingSearch = ""
            ACTION_WEB_NOTIFICATION -> Notifier.click(i.getStringExtra("tag"))
            ACTION_OPEN_DOWNLOADS -> pendingDownloads = true
            ACTION_WIDGET_SEARCH -> pendingSearch = ""
            ACTION_WIDGET_VOICE -> { pendingSearch = ""; pendingVoice = true }
            ACTION_WIDGET_PRIVATE -> pendingSearch = "\u0000private"
            dev.latch.browser.update.Updater.ACTION_SHOW -> pendingUpdate = true
            "dev.latch.browser.NEW_TAB" -> pendingSearch = ""
            "dev.latch.browser.NEW_PRIVATE" -> pendingSearch = "\u0000private"
        }
        if (i.action in SEARCH_ACTIONS) {
            // A voice request that never reached the sheet mustn't make the next ordinary search start listening.
            if (i.action != ACTION_WIDGET_VOICE) pendingVoice = false
            searchRequests++
        }
    }

    override fun onPause() {
        super.onPause()
        Browser.saveNow()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Remember which intent was already handled, so a re-created activity only replays a fresh one.
        outState.putString(STATE_INTENT_ACTION, intent?.action)
        outState.putString(STATE_INTENT_DATA, intent?.dataString)
    }

    /** Whether Latch currently handles web links. Refreshed every time the app comes back to the foreground. */
    var isDefaultBrowser by mutableStateOf(false)
        private set
    var defaultBrowserStatusKnown by mutableStateOf(false)
        private set

    override fun onResume() {
        super.onResume()
        // Asking the package manager who the default browser is costs a few milliseconds of the first frame;
        // only Settings shows the answer, so it's looked up after the frame is out.
        window.decorView.post { isDefaultBrowser = checkDefaultBrowser(); defaultBrowserStatusKnown = true }
        dev.latch.browser.update.Updater.init(this)
        dev.latch.browser.update.Updater.refreshDownloadState()
        dev.latch.browser.update.Updater.checkIfDue()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 7) { isDefaultBrowser = checkDefaultBrowser(); defaultBrowserStatusKnown = true }
    }

    private fun checkDefaultBrowser(): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(android.app.role.RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER) && rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)) return true
        }
        // Some OEM settings apps change the default without going through RoleManager, so also ask the resolver.
        val probe = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        val info = if (Build.VERSION.SDK_INT >= 33)
            packageManager.resolveActivity(probe, android.content.pm.PackageManager.ResolveInfoFlags.of(android.content.pm.PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        else @Suppress("DEPRECATION") packageManager.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        return info?.activityInfo?.packageName == packageName
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Lang.apply(this, newConfig.locales[0])
        if (Engine.isReady) Engine.runtime.configurationChanged(newConfig)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Browser.fullscreen && Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    // ------------------------------------------------------------ Host

    override fun requestAndroidPermissions(perms: Array<String>, cb: (Boolean) -> Unit) {
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { cb(true); return }
        // Pages can ask for camera and microphone (or two sites' permissions) at once; Android only shows
        // one system dialog at a time, so run them in order instead of cancelling the earlier request.
        permQueue.addLast(PermRequest(missing.toTypedArray(), cb))
        pumpPermissions()
    }

    private fun pumpPermissions() {
        if (permRunning) return
        val next = permQueue.removeFirstOrNull() ?: return
        permRunning = true
        permCb = next.cb
        runCatching { permLauncher.launch(next.perms) }.onFailure {
            permCb = null; permRunning = false; next.cb(false); pumpPermissions()
        }
    }

    override fun pickFiles(mimeTypes: Array<String>, multiple: Boolean, capture: Boolean, cb: (Array<Uri>?) -> Unit) {
        fileCb?.invoke(null)
        fileCb = cb
        val get = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (mimeTypes.size == 1) mimeTypes[0] else "*/*"
            if (mimeTypes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        }
        val extras = mutableListOf<Intent>()
        val wantsImage = mimeTypes.any { it.startsWith("image") || it == "*/*" }
        if (wantsImage && packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            val f = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
            cameraUri = FileProvider.getUriForFile(this, "$packageName.files", f)
            extras += Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, cameraUri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val launch = if (capture && extras.isNotEmpty()) extras[0] else Intent.createChooser(get, "Choose file").apply {
            if (extras.isNotEmpty()) putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toTypedArray())
        }
        val needCam = extras.isNotEmpty() && ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        val go = { ownSheetOpen = true; runCatching { fileLauncher.launch(launch) }.onFailure { ownSheetOpen = false; fileCb = null; cb(null) } }
        if (needCam) requestAndroidPermissions(arrayOf(android.Manifest.permission.CAMERA)) { go() } else go()
    }

    override fun openExternal(uri: String): Boolean {
        val intent = runCatching {
            if (uri.startsWith("intent:")) Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply { selector = null; component = null }
            else Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        }.getOrNull() ?: return false
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        return try { startActivity(intent); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
    }

    override fun setFullscreen(on: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
            lockOrientation(null)
        }
    }

    override fun lockOrientation(orientation: Int?) {
        requestedOrientation = when (orientation) {
            null -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> if (orientation in 0..14) orientation else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun share(text: String?, url: String?) {
        val body = listOfNotNull(text?.takeIf { it.isNotBlank() && it != url }, url).joinToString("\n")
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body)
        if (text != null) i.putExtra(Intent.EXTRA_SUBJECT, text)
        runCatching { startActivity(Intent.createChooser(i, null)) }
    }

    override fun snack(message: String, action: String?, onAction: (() -> Unit)?) {
        runOnUiThread { snack = Snack(message, action, onAction) }
    }

    override fun verifyUser(title: String, cb: (Boolean) -> Unit) {
        if (!canAuthenticate()) { cb(true); return }
        ownSheetOpen = true
        authenticate(title) { ok -> ownSheetOpen = false; cb(ok) }
    }

    /** Android's print dialog (printers, or "Save as PDF") for a PDF that GeckoView rendered. */
    override fun printPdf(pdf: java.io.InputStream, title: String, done: (Boolean) -> Unit) {
        val pm = getSystemService(android.print.PrintManager::class.java)
        if (pm == null) { runCatching { pdf.close() }; done(false); snack("Printing isn't available"); return }
        val file = File(cacheDir, "print.pdf")
        Thread {
            val ok = runCatching { pdf.use { i -> file.outputStream().use { i.copyTo(it) } } }.isSuccess
            runOnUiThread {
                if (!ok) { done(false); snack("Couldn't print this page"); return@runOnUiThread }
                var finished = false
                val adapter = object : android.print.PrintDocumentAdapter() {
                    override fun onLayout(
                        old: android.print.PrintAttributes?, new: android.print.PrintAttributes?, signal: android.os.CancellationSignal?,
                        cb: LayoutResultCallback, extras: Bundle?,
                    ) {
                        if (signal?.isCanceled == true) { cb.onLayoutCancelled(); return }
                        val info = android.print.PrintDocumentInfo.Builder(title.take(60).ifBlank { "Page" } + ".pdf")
                            .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build()
                        cb.onLayoutFinished(info, old != new)
                    }

                    override fun onWrite(
                        pages: Array<out android.print.PageRange>?, dest: android.os.ParcelFileDescriptor, signal: android.os.CancellationSignal?, cb: WriteResultCallback,
                    ) {
                        runCatching {
                            file.inputStream().use { i -> java.io.FileOutputStream(dest.fileDescriptor).use { i.copyTo(it) } }
                            cb.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
                            finished = true
                        }.onFailure { cb.onWriteFailed(it.message) }
                    }

                    override fun onFinish() { done(finished) }
                }
                runCatching { pm.print(title.ifBlank { "Latch" }, adapter, null) }.onFailure { done(false); snack("Printing isn't available") }
            }
        }.start()
    }

    fun voice(cb: (String) -> Unit) {
        voiceCb = cb
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Search or say a website")
        ownSheetOpen = true
        runCatching { voiceLauncher.launch(i) }.onFailure { ownSheetOpen = false; snack("Voice input isn't available on this device") }
    }

    fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT >= 33 && !Prefs.askedNotifications) {
            Prefs.askedNotifications = true
            requestAndroidPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS)) {}
        }
    }

    /**
     * Installs the current page as a standalone app when its manifest says it is one. A plain site
     * still gets the old home-screen shortcut, so the menu entry never becomes a dead end.
     */
    fun installPwa(t: Tab) {
        val base = t.pwaBase ?: t.url
        val draft = t.pwaManifest?.let { PwaManifest.parse(base, it) }
        if (draft == null) { addToHomeScreen(t.url, t.displayTitle); return }
        Pwas.byStartUrl(draft.startUrl)?.let { existing ->
            snack("${existing.name} is already installed")
            Pwas.launch(this, existing)
            return
        }
        Browser.push(Req.Confirm(
            "Install ${draft.name}?",
            "Adds ${draft.name} to your home screen as its own app. It opens without browser tabs, keeps its own back history, and uses the site's icon and colours.",
            "Install",
        ) {
            Pwas.install(this, draft) { pwa, err ->
                if (err != null) snack("Couldn't install ${draft.name}: ${err.message ?: "unknown error"}")
                else snack("${pwa?.name ?: draft.name} added to your home screen")
            }
        })
    }

    fun addToHomeScreen(url: String, title: String) {
        val sm = getSystemService(android.content.pm.ShortcutManager::class.java)
        if (sm?.isRequestPinShortcutSupported != true) { snack("Your launcher doesn't support shortcuts"); return }
        val label = title.takeUnless { it.isBlank() || it.equals("null", true) }
            ?: runCatching { Uri.parse(url).host }.getOrNull()?.removePrefix("www.") ?: "Link"
        val info = android.content.pm.ShortcutInfo.Builder(this, "site-" + url.hashCode())
            .setShortLabel(label.take(24))
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher))
            .setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(url)))
            .build()
        sm.requestPinShortcut(info, null)
    }

    fun openDownloadsFolder() {
        val i = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(i) }.onFailure { snack("Couldn't open the Downloads app") }
    }

    fun openDefaultBrowserSettings() {
        val i = if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(android.app.role.RoleManager::class.java)
            if (rm.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER) && !rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)) {
                runCatching { startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER), 7) }.onSuccess { return }
            }
            Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        } else Intent(android.provider.Settings.ACTION_SETTINGS)
        runCatching { startActivity(i) }
    }

    fun downloadsDeps() = Downloads
}
