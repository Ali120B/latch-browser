package dev.latch.browser

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import dev.latch.browser.browser.Downloads
import dev.latch.browser.browser.Engine
import dev.latch.browser.browser.Notifier
import dev.latch.browser.browser.Pwa
import dev.latch.browser.browser.Pwas
import dev.latch.browser.data.Prefs
import dev.latch.browser.ui.LatchTheme
import dev.latch.browser.ui.MIcon
import dev.latch.browser.ui.Sym
import dev.latch.browser.ui.installHalvedSettledKeyboardHeight
import dev.latch.browser.ui.settledImePadding
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/**
 * One installed web app, in its own window: the site's manifest start URL, no browser chrome,
 * its own back/forward history, the manifest's colours and icon for the splash, and the normal
 * download/notification paths. Closing this activity leaves the browser's tabs untouched.
 */
class PwaActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ID = "pwa_id"
        const val EXTRA_URL = "pwa_url"
        const val EXTRA_FORM_HTML = "pwa_form_html"
        private const val REQ_GEO = 401
    }

    private var session: GeckoSession? = null
    private var geoResult: GeckoResult<Int>? = null
    private var pageTitle by mutableStateOf("")
    private var pageUrl by mutableStateOf("")
    private var loading by mutableStateOf(true)
    private var canGoBack by mutableStateOf(false)
    private var ready by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Prefs.init(this)
        Engine.init(this)
        Downloads.init(this)
        Pwas.init(this)
        Notifier.ensureChannels(this)
        Engine.runtime.webNotificationDelegate = Notifier

        val pwa = Pwas.byId(intent.getStringExtra(EXTRA_ID))
        if (pwa == null) { finish(); return }
        pageTitle = pwa.name
        pageUrl = pwa.startUrl

        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(false)
            .useTrackingProtection(Prefs.etp != 0)
            .suspendMediaWhenInactive(false)
            .userAgentOverride(Engine.userAgent(false, pwa.startUrl))
            .build()
        val s = GeckoSession(settings)
        session = s
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
                if (url != null) pageUrl = url
            }

            override fun onCanGoBack(session: GeckoSession, value: Boolean) { canGoBack = value }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                val scheme = request.uri.substringBefore(':').lowercase()
                if (scheme in setOf("http", "https", "about", "data", "blob", "javascript")) return GeckoResult.allow()
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.uri))) }
                return GeckoResult.deny()
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                // A pop-up belongs in the real browser: this window has no tab strip, and a new hidden
                // Gecko session would never be shown.
                runCatching {
                    startActivity(
                        Intent(this@PwaActivity, MainActivity::class.java)
                            .setAction(Intent.ACTION_VIEW).setData(Uri.parse(uri))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                return null
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                return null
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) { loading = true }
            override fun onPageStop(session: GeckoSession, success: Boolean) { loading = false; ready = true }
            override fun onProgressChange(session: GeckoSession, progress: Int) { loading = progress < 100 }
            override fun onSecurityChange(session: GeckoSession, securityInfo: GeckoSession.ProgressDelegate.SecurityInformation) {}
        }
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (!title.isNullOrBlank()) pageTitle = title
            }

            override fun onFirstContentfulPaint(session: GeckoSession) { ready = true }

            override fun onCloseRequest(session: GeckoSession) { finish() }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                Downloads.save(applicationContext, response, false)
            }

            override fun onCrash(session: GeckoSession) {
                val at = pageUrl
                session.loadUri(at)
            }
        }
        s.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission,
            ): GeckoResult<Int> = when (perm.permission) {
                GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION,
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                -> GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)

                GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> {
                    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                        GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)
                    } else {
                        val r = GeckoResult<Int>()
                        geoResult = r
                        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQ_GEO)
                        r
                    }
                }
                else -> GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
            }

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback,
            ) {
                callback.reject()
            }
        }
        s.open(Engine.runtime)

        val form = intent.getStringExtra(EXTRA_FORM_HTML)
        val url = intent.getStringExtra(EXTRA_URL)
        when {
            form != null -> s.loadUri("data:text/html;charset=utf-8," + Uri.encode(form))
            url != null -> s.loadUri(url)
            else -> s.loadUri(pwa.startUrl)
        }

        setContent {
            LatchTheme { PwaScreen(this, pwa, s) }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_GEO) {
            val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            geoResult?.complete(if (ok) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
            geoResult = null
        }
    }

    override fun onResume() {
        super.onResume()
        session?.setActive(true)
        session?.setFocused(true)
    }

    override fun onPause() {
        session?.setActive(false)
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { session?.close() }
        session = null
        super.onDestroy()
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun PwaScreen(activity: PwaActivity, pwa: Pwa, session: GeckoSession) {
        // This window has no Compose text fields, so the keyboard always belongs to the webpage:
        // end GeckoView at its settled height (one resize per show/hide, none per frame) so a field
        // scrolled under the keyboard comes back into view when typing resumes.
        val ime = WindowInsets.isImeVisible
        val imeSource = WindowInsets.imeAnimationSource
        val imeTarget = WindowInsets.imeAnimationTarget
        val density = LocalDensity.current
        val bg = remember(pwa.backgroundColor) {
            runCatching { AndroidColor.parseColor(pwa.backgroundColor ?: pwa.themeColor ?: "#101014") }
                .getOrDefault(AndroidColor.parseColor("#101014"))
        }
        val bgColor = androidx.compose.ui.graphics.Color(bg)
        SideEffect {
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
                androidx.core.graphics.ColorUtils.calculateLuminance(bg) > 0.5
        }
        BackHandler {
            if (canGoBack) session.goBack() else finish()
        }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxSize()) {
                Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
                    Row(
                        Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { if (canGoBack) session.goBack() else finish() }) {
                            MIcon(Sym.ArrowBack, "Back")
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(pageTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Text(
                                runCatching { Uri.parse(pageUrl).host }.getOrNull() ?: pageUrl,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { if (loading) session.stop() else session.reload() }) {
                            MIcon(if (loading) Sym.Close else Sym.Refresh, if (loading) "Stop" else "Reload")
                        }
                        IconButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, pageUrl)
                            runCatching { startActivity(Intent.createChooser(send, "Share link")) }
                        }) { MIcon(Sym.Share, "Share") }
                        IconButton(onClick = {
                            startActivity(
                                Intent(this@PwaActivity, MainActivity::class.java)
                                    .setAction(Intent.ACTION_VIEW).setData(Uri.parse(pageUrl))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            finish()
                        }) { MIcon(Sym.OpenInBrowser, "Open in Latch") }
                    }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                AndroidView(
                    factory = { GeckoView(it).apply {
                        setSession(session)
                        installHalvedSettledKeyboardHeight(imeSource, imeTarget) { true }
                    } },
                    modifier = Modifier.weight(1f).fillMaxWidth().settledImePadding(imeSource, imeTarget, ime, density),
                )
            }
            if (!ready) {
                Box(Modifier.fillMaxSize().background(bgColor), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val bmp = remember(pwa.iconFile) { pwa.iconFile?.let { BitmapFactory.decodeFile(it) } }
                        if (bmp != null) Image(
                            bmp.asImageBitmap(), pwa.name,
                            modifier = Modifier.size(88.dp),
                        ) else Image(
                            androidx.compose.ui.res.painterResource(R.mipmap.ic_launcher), pwa.name,
                            modifier = Modifier.size(88.dp),
                        )
                        Spacer(Modifier.height(18.dp))
                        Text(
                            pwa.name,
                            color = if (androidx.core.graphics.ColorUtils.calculateLuminance(bg) > 0.5) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White,
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                }
            }
        }
    }
}
