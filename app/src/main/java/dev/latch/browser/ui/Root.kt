@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package dev.latch.browser.ui

import android.graphics.Bitmap
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import dev.latch.browser.MainActivity
import dev.latch.browser.browser.Browser
import dev.latch.browser.browser.Downloads
import dev.latch.browser.browser.Req
import dev.latch.browser.data.Prefs
import org.mozilla.geckoview.GeckoView

sealed interface Sheet {
    data class Search(val prefill: String = "", val private: Boolean = false, val newTab: Boolean = true) : Sheet
    data object Menu : Sheet
    data object Summary : Sheet
    data object Translate : Sheet
    data object Site : Sheet
}

/** One animated bottom-bar tab switch. */
private data class TabSwitch(val direction: Int, val key: Int, val oldThumb: ImageBitmap?)

/** The outgoing-page snapshot is kept for a future cross-fade; the shipped swipe is the clean slide/fade. */
private const val SHOW_OLD_PAGE_GHOST = false

/**
 * Whether a fresh process opens Search by itself (Settings › Sites › "When Latch starts").
 * "Auto-open keyboard" is the user's word on this: off means the launch never raises the keyboard, so a
 * startup mode that would need Search leaves the last tab or the home screen instead. "Homepage" only
 * means Search when no page is set to load (Latch's own or the blank home), and never when the switch is off.
 */
fun opensSearchOnLaunch(startupMode: Int, autoKeyboard: Boolean, hasHomepage: Boolean, hasTab: Boolean): Boolean =
    when (startupMode) {
        1 -> autoKeyboard
        2 -> !hasHomepage && autoKeyboard
        else -> autoKeyboard && !hasTab
    }

@Composable
fun LatchRoot(activity: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var lastSheet by remember { mutableStateOf<Sheet?>(null) }
    var screen by remember { mutableStateOf(Screen.None) }
    // True when the current page was opened from Settings, so Back returns there.
    var settingsChild by remember { mutableStateOf(false) }
    var switcher by remember { mutableStateOf(false) }
    val settingsScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    var finding by remember { mutableStateOf(false) }
    var gecko by remember { mutableStateOf<GeckoView?>(null) }
    val tab = Browser.current
    val dark = isAppDark()
    val ime = WindowInsets.isImeVisible
    val imeSource = WindowInsets.imeAnimationSource
    val imeTarget = WindowInsets.imeAnimationTarget
    // The keyboard belongs to the webpage only when no Compose text field owns it (search sheet/URL bar,
    // find bar, tab switcher, settings). Only then may the page end at the keyboard (see
    // Modifier.settledImePadding); for Latch's own fields the page behind them must not resize at all.
    val pageKeyboard = ime && sheet == null && screen == Screen.None && !switcher && !finding &&
        !Browser.fullscreen && !MainActivity.inPip
    // Read by the GeckoView insets listener (Components.installHalvedSettledKeyboardHeight) on the UI
    // thread, outside composition: mirrors pageKeyboard so halving only applies to webpage keyboards.
    val kbActiveState = remember { mutableStateOf(false) }
    SideEffect { kbActiveState.value = pageKeyboard }
    val snackHost = remember { SnackbarHostState() }
    if (sheet != null) lastSheet = sheet

    // Intents asking for the search sheet (launcher shortcut, assist, widget, …). Whatever was on top
    // (the tab switcher, a settings screen, find) must go, so the page the query opens is actually shown.
    // The counter makes a repeated request act even when its prefill is the same as the last one.
    LaunchedEffect(MainActivity.pendingSearch, MainActivity.searchRequests) {
        MainActivity.pendingSearch?.let {
            switcher = false; screen = Screen.None; settingsChild = false; finding = false
            sheet = if (it == "\u0000private") Sheet.Search(private = true) else Sheet.Search(it)
            MainActivity.pendingSearch = null
        }
    }
    // "Update available" notification → Settings, where the update card lives.
    LaunchedEffect(MainActivity.pendingUpdate) {
        if (MainActivity.pendingUpdate) { sheet = null; switcher = false; settingsChild = false; screen = Screen.Settings; MainActivity.pendingUpdate = false }
    }
    // A download notification → the Downloads screen.
    LaunchedEffect(MainActivity.pendingDownloads) {
        if (MainActivity.pendingDownloads) { sheet = null; switcher = false; settingsChild = false; screen = Screen.Downloads; MainActivity.pendingDownloads = false }
    }
    // Fix a mistyped address: the search sheet with the failed address in it, loading in the same tab.
    fun editFailed(t: dev.latch.browser.browser.Tab) {
        t.editOffered = true
        switcher = false; screen = Screen.None; finding = false
        sheet = Sheet.Search(t.failedUri ?: t.url, t.private, newTab = false)
    }
    // "Edit address" on an error page.
    LaunchedEffect(Browser.editRequest) {
        val id = Browser.editRequest ?: return@LaunchedEffect
        Browser.editRequest = null
        Browser.tabs.firstOrNull { it.id == id }?.takeIf { it.id == Browser.currentId }?.let { editFailed(it) }
    }
    // New tab: Arc's search sheet, or the homepage when one is set (Settings › Home › Homepage).
    fun openNew(private: Boolean) {
        val home = homepageUrl()
        if (home != null) { sheet = null; Browser.newTab(home, private) } else sheet = Sheet.Search(private = private)
    }
    // Fresh process: apply Settings › Sites › "When Latch starts". A link, search or update intent wins over it.
    // Captured during composition because the intent effects below may clear these flags before this effect runs.
    val startupIntent = remember {
        MainActivity.pendingSearch != null || MainActivity.pendingUpdate || MainActivity.pendingDownloads || MainActivity.launchedWithLink
    }
    LaunchedEffect(MainActivity.coldStart) {
        if (!MainActivity.coldStart) return@LaunchedEffect
        MainActivity.coldStart = false
        MainActivity.launchedWithLink = false
        if (startupIntent || sheet != null) return@LaunchedEffect
        val home = homepageUrl()
        if (Prefs.startupMode == 2 && home != null) {
            // Reuse a restored homepage tab: opening a fresh one on every launch would pile them up.
            val existing = Browser.tabs.firstOrNull { it.profileId == Prefs.activeProfileId && it.url.trimEnd('/') == home.trimEnd('/') }
            if (existing != null) Browser.select(existing) else Browser.newTab(home)
        } else if (opensSearchOnLaunch(Prefs.startupMode, Prefs.autoKeyboard, home != null, Browser.current != null)) {
            sheet = Sheet.Search()
        }
    }
    // A link from another app opened a tab: show it, not whatever sheet or screen was on top.
    LaunchedEffect(MainActivity.openedFromIntent) {
        if (MainActivity.openedFromIntent > 0) { sheet = null; switcher = false; screen = Screen.None; finding = false }
    }
    // With a homepage set there's no empty home screen: show the page whenever no tab is open.
    LaunchedEffect(Browser.current == null, switcher, Prefs.homeMode, Prefs.homeUrl, Browser.restoringBackup) {
        if (Browser.restoringBackup) return@LaunchedEffect
        val home = homepageUrl()
        if (Browser.current == null && !switcher && home != null) Browser.newTab(home)
    }

    LaunchedEffect(MainActivity.snack) {
        val s = MainActivity.snack ?: return@LaunchedEffect
        snackHost.currentSnackbarData?.dismiss()
        // Material's short duration (4 s) for every note, with or without a button: the long one (10 s) lingers
        // too much for "Closed tab". Going through SnackbarDuration also applies the system's accessibility
        // timeout, for people who need longer to reach the button.
        val res = snackHost.showSnackbar(s.message, s.action, withDismissAction = false, duration = SnackbarDuration.Short)
        if (res == SnackbarResult.ActionPerformed) s.onAction?.invoke()
        if (MainActivity.snack?.id == s.id) MainActivity.snack = null
    }
    LaunchedEffect(Downloads.active.size) { if (Downloads.active.isNotEmpty()) activity.askNotificationsOnce() }

    val statusColor = if (tab != null && screen == Screen.None && !switcher && !tab.reader) tab.themeColor ?: cs.surfaceContainer else cs.surface
    SideEffect {
        val c = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        c.isAppearanceLightStatusBars = if (switcher || screen != Screen.None || tab == null) !dark else statusColor.luminance() > 0.5f
        c.isAppearanceLightNavigationBars = !dark
    }

    // The switcher only moves focus; the page behind it must not open a sleeping session for a card the user is
    // still browsing. Once the switcher is gone, open whatever card ended up focused.
    LaunchedEffect(switcher) {
        if (!switcher) Browser.wakeCurrent()
    }

    val swipeTarget = remember { arrayOfNulls<Long>(1) }
    // Bottom-bar tab swipes get a short slide/fade so the page does not just snap to the next tab.
    var tabSwitch by remember { mutableStateOf<TabSwitch?>(null) }
    var switching by remember { mutableStateOf(false) }
    val switchAnim = remember { Animatable(0f) }
    LaunchedEffect(tabSwitch?.key) {
        if (tabSwitch == null) return@LaunchedEffect
        switching = true
        switchAnim.snapTo(1f)
        switchAnim.animateTo(0f, tween(240, easing = FastOutSlowInEasing))
        switching = false
    }
    fun captureThen(captured: (ImageBitmap?) -> Unit = {}, next: () -> Unit = {}) {
        val gv = gecko; val t = Browser.current
        if (gv == null || t == null || gv.session == null) { captured(null); next(); return }
        // The tap that asked for the picture always goes through: once, and after 160 ms at the latest. A page
        // that can't be captured (still blank, crashed, its compositor paused) never answers, and waiting on
        // it is what made the tabs button and the tab swipe do nothing at all.
        var done = false
        fun go() {
            if (!done) {
                done = true
                captured(t.let { dev.latch.browser.data.SessionStore.cachedThumb(it.id) })
                next()
            }
        }
        gv.postDelayed({ go() }, 160)
        runCatching {
            gv.capturePixels().accept({ bmp: Bitmap? ->
                // Shrunk and written out off the main thread; only a few previews stay in memory.
                if (bmp != null) dev.latch.browser.data.SessionStore.storeThumb(t.id, bmp, persist = !t.private && !Prefs.forget) { t.thumbVersion++ }
                go()
            }, { go() })
        }.onFailure { go() }
    }

    fun openSwitcher() { dev.latch.browser.Perf.mark("switcherTap"); captureThen { switcher = true; dev.latch.browser.Perf.mark("switcherOpen") } }

    fun menuAction(a: MenuAction) {
        val t = Browser.current
        when (a) {
            MenuAction.EditUrl -> sheet = Sheet.Search(t?.let { dev.latch.browser.browser.Search.queryOf(it.url) ?: it.url } ?: "", t?.private == true, newTab = t == null)
            MenuAction.Summarize -> sheet = if (t != null) Sheet.Summary else null
            MenuAction.Find -> { sheet = null; finding = t != null }
            MenuAction.Translate -> sheet = if (t != null) Sheet.Translate else null
            MenuAction.SiteSettings -> sheet = if (t != null) Sheet.Site else null
            MenuAction.History -> { sheet = null; settingsChild = false; screen = Screen.History }
            MenuAction.Downloads -> { sheet = null; settingsChild = false; screen = Screen.Downloads }
            MenuAction.Extensions -> { sheet = null; settingsChild = false; screen = Screen.Extensions }
            MenuAction.Settings -> { sheet = null; settingsChild = false; screen = Screen.Settings }
            MenuAction.PrivateTab -> sheet = Sheet.Search(private = true)
            MenuAction.HomeScreen -> { sheet = null; t?.let { activity.addToHomeScreen(it.url, it.displayTitle) } }
            MenuAction.InstallApp -> { sheet = null; t?.let { activity.installPwa(it) } }
            MenuAction.Pdf -> {
                sheet = null
                t?.session?.saveAsPdf()?.accept({ stream ->
                    if (stream != null) Downloads.saveStream(activity, stream, (t.displayTitle.take(60).replace(Regex("[\\\\/:*?\"<>|]"), "_")) + ".pdf", "application/pdf", -1, t.url, t.private)
                }, { e -> Browser.host?.snack("Couldn't save PDF: ${e?.message}") })
            }
            MenuAction.Print -> { sheet = null; runCatching { t?.session?.printPageContent() }.onFailure { Browser.host?.snack("Printing isn't available") } }
            MenuAction.Reader -> { sheet = null; t?.let { Browser.toggleReader(it, cs.surface.toArgb(), cs.onSurface.toArgb(), cs.primary.toArgb()) } }
            MenuAction.Hide -> { sheet = null; t?.let { Browser.pickElement(it, cs.inverseSurface.toArgb(), cs.inverseOnSurface.toArgb(), cs.primary.toArgb(), cs.onPrimary.toArgb()) } }
            MenuAction.Duplicate -> { sheet = null; t?.let { Browser.duplicate(it) } }
            MenuAction.Reopen -> { sheet = null; Browser.reopenLast() }
        }
    }

    BackHandler {
        val t = Browser.current
        when {
            sheet != null -> sheet = null
            screen != Screen.None -> screen = Screen.None
            switcher -> switcher = false
            finding -> finding = false
            Browser.fullscreen -> t?.session?.exitFullScreen()
            t != null && t.picking -> Browser.pickElement(t)
            t != null && t.reader -> Browser.toggleReader(t, cs.surface.toArgb(), cs.onSurface.toArgb(), cs.primary.toArgb())
            // A page that failed to load with nowhere to go back to: Back returns to the address bar to fix it.
            t != null && t.failedUri != null && !t.canBack && !t.editOffered -> editFailed(t)
            t != null && t.canBack -> t.session?.goBack()
            t != null && t.parentId != null && Browser.tabs.any { it.id == t.parentId } -> Browser.close(t, undoable = false)
            else -> activity.moveTaskToBack(true)
        }
    }

    // Settings › Appearance › "Hide bar while scrolling": the page runs underneath the bottom bar (GeckoView's
    // dynamic toolbar), and the bar slides away as you scroll down and comes back when you scroll up.
    // Reading mode has its own controls in the page, so the browser bar stays out of the way entirely.
    val reading = tab?.reader == true
    // Leaving reader (✕, Back, or navigating to another page) brings the browser bar back.
    LaunchedEffect(reading) { if (!reading) Browser.showBar() }
    val barShown = !Browser.fullscreen && !MainActivity.inPip && !reading
    // The keyboard must not enter this: toggling it reset GeckoView's dynamic-toolbar/clipping state (a
    // surface resize) on every keyboard show/hide, and the bar is behind the keyboard then anyway, so
    // there is nothing to gain by forcing it shown. The bar simply stays as it is, under the keyboard.
    val collapsible = Prefs.autoHideBar && barShown
    val density = LocalDensity.current
    val barPx = remember(density) { mutableIntStateOf(with(density) { 82.dp.roundToPx() }) }
    val navBarInsets = WindowInsets.navigationBars
    val navInsetPx = remember(density) { navBarInsets.getBottom(density) }
    val reservedBarPx = if (barShown) barPx.intValue + navInsetPx else 0
    val hide = animateFloatAsState(
        if (collapsible && tab != null && Browser.barHidden && sheet == null && !finding && !switcher && screen == Screen.None) 1f else 0f,
        MaterialTheme.motionScheme.defaultEffectsSpec(), label = "barHide",
    )
    LaunchedEffect(gecko, collapsible, reservedBarPx) {
        val gv = gecko ?: return@LaunchedEffect
        gv.setDynamicToolbarMaxHeight(if (collapsible) reservedBarPx else 0)
        if (!collapsible) { gv.setVerticalClipping(0); return@LaunchedEffect }
        snapshotFlow { (reservedBarPx * hide.value.coerceIn(0f, 1f)).roundToInt() }.collect { gv.setVerticalClipping(-it) }
    }

    androidx.compose.material3.Surface(color = cs.surface, contentColor = cs.onSurface, modifier = Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize()) {
        // Only a webpage-owned keyboard ends the page, and only once it has settled (see
        // Modifier.settledImePadding in Components.kt): GeckoView pans to a newly focused field on its
        // own, but a field the user scrolled under the keyboard would stay there — Gecko scrolls the
        // caret to the bottom of the full-height layout viewport when typing resumes. Following the
        // animated IME inset instead resizes GeckoView's surface every frame (choppy), so the page
        // keeps its size while the keyboard slides in and takes the settled height in one resize.
        // Latch's own fields (search sheet, find bar, settings) never resize the page. The bottom bar
        // stays pinned to the bottom of the window, composed and rendered, covered by the keyboard.
        Column(Modifier.fillMaxSize()) {
            if (!Browser.fullscreen && !MainActivity.inPip) Box(Modifier.fillMaxWidth().background(statusColor).windowInsetsTopHeight(WindowInsets.statusBars))
            Box(
                Modifier.weight(1f).fillMaxWidth().settledImePadding(imeSource, imeTarget, pageKeyboard, density)
            ) {
                val epoch = Browser.viewEpoch
                // An add-on's panel is a page of its own: only one page is ever on screen at a time.
                val coverUp = switcher || screen != Screen.None || dev.latch.browser.browser.AddonActions.panel != null
                val coverColor = cs.surface.toArgb()
                val density = androidx.compose.ui.platform.LocalDensity.current
                val pullTrigger = with(density) { 72.dp.toPx() }
                var pull by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
                var refreshing by remember { mutableStateOf(false) }
                val pageModifier = if (switching) {
                    Modifier.fillMaxSize().graphicsLayer {
                        val p = switchAnim.value
                        translationX = (tabSwitch?.direction ?: 0) * p * 120.dp.toPx()
                        alpha = 1f - 0.35f * p
                    }
                } else Modifier.fillMaxSize()
                AndroidView(
                    factory = { ctx ->
                        PullGeckoView(ctx).also {
                            it.installHalvedSettledKeyboardHeight(imeSource, imeTarget) { kbActiveState.value }
                            it.coverUntilFirstPaint(coverColor)
                            it.onPull = { d -> pull = d }
                            it.onRelease = { d ->
                                pull = 0f
                                val t = Browser.current
                                if (d >= pullTrigger && t?.session != null) { refreshing = true; t.session?.reload() }
                            }
                            // Android autofill: password managers (Google, Bitwarden, 1Password…) can fill pages.
                            it.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                            gecko = it
                        }
                    },
                    update = { v ->
                        @Suppress("UNUSED_EXPRESSION") epoch
                        if (v.autofillEnabled != Prefs.systemAutofill) v.autofillEnabled = Prefs.systemAutofill
                        val s = Browser.current?.session
                        if (s != null && s.isOpen && !coverUp) {
                            if (v.session !== s) { if (v.session != null) v.releaseSession(); v.setSession(s) }
                            v.visibility = View.VISIBLE
                        } else {
                            if (v.session != null && (s == null || !s.isOpen || v.session !== s)) v.releaseSession()
                            v.visibility = View.INVISIBLE
                        }
                    },
                    // While the bar can hide, GeckoView keeps one constant size reaching under the bar (no reflow
                    // per animation frame); the part the bar covers is reported through vertical clipping.
                    // The layer is only attached while a tab swipe is animating. Keeping a graphicsLayer on the
                    // GeckoView permanently forces an extra compositing pass and made scrolling feel heavy.
                    modifier = pageModifier.layout { m, c ->
                        // Settled webpage keyboard: the surface must end at the keyboard top, so no
                        // extra height reaching under the (hidden-behind-keyboard) bar either.
                        val kbBottom = if (pageKeyboard) settledImeBottomPx(imeSource, imeTarget, density) else 0
                        val extra = if (collapsible && kbBottom == 0) (reservedBarPx * (1f - hide.value.coerceIn(0f, 1f))).roundToInt() else 0
                        val h = c.maxHeight + extra
                        val p = m.measure(c.copy(minHeight = h, maxHeight = h))
                        layout(c.maxWidth, c.maxHeight) { p.place(0, 0) }
                    },
                )
                // The page we just left slides away over the new one, so the switch shows website content
                // leaving instead of a black frame while the next session attaches.
                if (SHOW_OLD_PAGE_GHOST) tabSwitch?.oldThumb?.let { thumb ->
                    val p = switchAnim.value
                    Image(
                        thumb, null,
                        Modifier.fillMaxSize().graphicsLayer {
                            translationX = -(tabSwitch?.direction ?: 0) * (1f - p) * 140.dp.toPx()
                            alpha = p
                        },
                        contentScale = ContentScale.Crop,
                    )
                }
                // Pull-to-refresh indicator: follows the finger, spins while the page reloads.
                val loading = tab?.loading == true
                LaunchedEffect(refreshing, loading) {
                    if (refreshing) { kotlinx.coroutines.delay(450); if (!loading) refreshing = false }
                }
                LaunchedEffect(loading) { if (!loading) { kotlinx.coroutines.delay(250); refreshing = false } }
                val shownPull = animateFloatAsState(if (refreshing) pullTrigger else pull, if (pull > 0f) androidx.compose.animation.core.snap() else MaterialTheme.motionScheme.fastEffectsSpec(), label = "pull")
                if (tab != null && (shownPull.value > 1f || refreshing)) {
                    val progress = (shownPull.value / pullTrigger).coerceIn(0f, 1f)
                    Box(
                        Modifier.align(Alignment.TopCenter).graphicsLayer {
                            translationY = (kotlin.math.min(shownPull.value, pullTrigger * 1.6f) * 0.8f) - 24.dp.toPx()
                            alpha = if (refreshing) 1f else progress
                            scaleX = 0.6f + 0.4f * progress; scaleY = scaleX
                        }.size(44.dp).clip(CircleShape).background(cs.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (refreshing) androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), color = cs.onPrimaryContainer, strokeWidth = 3.dp)
                        else MIcon(Sym.Refresh, "Refresh", Modifier.graphicsLayer { rotationZ = progress * 270f }, tint = if (progress >= 1f) cs.primary else cs.onPrimaryContainer)
                    }
                }
                if (tab == null) {
                    if (Prefs.homeMode == 1) BlankHome(spin = Prefs.blankLogo == 1, onSearch = { sheet = Sheet.Search() })
                    else HomeScreen(activity, onSearch = { sheet = Sheet.Search() })
                }
                if (finding && tab != null) FindBar(tab, onClose = { finding = false }, modifier = Modifier.align(Alignment.TopCenter))
            }
            if (barShown) Spacer(
                Modifier.layout { measurable, constraints ->
                    // The bar's reserved space collapses with the hide animation, so the page grows into it
                    // instead of leaving a black strip behind. Read in layout, not composition: no recompose
                    // per animation frame, and GeckoView's measured height stays constant (see pageModifier).
                    // While a webpage keyboard is settled open the bar reserves nothing above it: the
                    // page already ends at the keyboard top via settledImePadding, in the same layout
                    // pass that collapses this spacer (one resize, not per animation frame). The bar
                    // itself stays pinned at the window bottom, under the keyboard. During the opening
                    // slide the settled height is still the old one, so nothing moves yet.
                    val kbBottom = if (pageKeyboard) settledImeBottomPx(imeSource, imeTarget, density) else 0
                    val h = when {
                        kbBottom > 0 -> 0
                        collapsible -> (reservedBarPx * (1f - hide.value.coerceIn(0f, 1f))).roundToInt()
                        else -> reservedBarPx
                    }
                    val p = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                    layout(p.width, h) { p.place(0, 0) }
                }
            )
        }

        if (barShown) {
            BottomBar(
                modifier = Modifier.align(Alignment.BottomCenter),
                hidden = { hide.value },
                onBarHeight = { barPx.intValue = it },
                tab = tab,
                tabCount = Browser.tabs.count { it.profileId == Prefs.activeProfileId && it.private == (tab?.private == true) },
                onTabs = { openSwitcher() },
                onTabsLong = { tab?.let { Browser.close(it) } },
                onNew = { openNew(tab?.private == true) },
                onNewLong = { sheet = Sheet.Search(private = true) },
                onMenu = { sheet = Sheet.Menu },
                onSwipe = { dir ->
                    // Several steps can fire before the (async) thumbnail capture finishes, so step from
                    // the tab we're already heading to rather than the one still on screen.
                    val cur = Browser.current
                    val list = Browser.tabs.filter { it.profileId == Prefs.activeProfileId && it.private == (cur?.private == true) }
                    val i = list.indexOfFirst { it.id == (swipeTarget[0] ?: Browser.currentId) }
                    list.getOrNull(i + dir)?.let { target ->
                        swipeTarget[0] = target.id
                        val direction = if (dir > 0) 1 else -1
                        var oldThumb: ImageBitmap? = null
                        captureThen({ oldThumb = it }, {
                            tabSwitch = TabSwitch(direction, (tabSwitch?.key ?: 0) + 1, oldThumb)
                            Browser.select(target)
                            if (swipeTarget[0] == target.id) swipeTarget[0] = null
                        })
                    }
                },
            )
        }

        // Saved logins for the focused sign-in field (Latch's password manager), as a bar above the
        // keyboard. This small Compose bar is the one thing that follows the keyboard: the page and the
        // bottom bar underneath it do not resize or move. Measured after the bottom bar and hidden while
        // any sheet is up, so its imePadding cannot consume insets the search sheet needs.
        val offer = Browser.loginOffer
        if (offer != null && offer.tabId == tab?.id && !finding && !switcher && screen == Screen.None && sheet == null) {
            LoginBar(offer, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding())
        }

        // ---- Tab switcher
        AnimatedVisibility(
            switcher,
            enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) + scaleIn(MaterialTheme.motionScheme.defaultSpatialSpec(), initialScale = 1.08f),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + scaleOut(MaterialTheme.motionScheme.fastSpatialSpec(), targetScale = 1.08f),
        ) {
            TabSwitcher(
                onClose = { switcher = false },
                onNewTab = { priv -> switcher = false; openNew(priv) },
                onSettings = { switcher = false; settingsChild = false; screen = Screen.Settings },
            )
        }

        // ---- Sheets (Arc-style)
        ArcSheet(sheet != null, onDismiss = { sheet = null }, dragEnabled = sheet !is Sheet.Search) {
            val t = Browser.current
            val activeSheet = sheet ?: lastSheet
            if (activeSheet == Sheet.Menu || activeSheet == Sheet.Site) {
                AnimatedContent(
                    targetState = activeSheet,
                    transitionSpec = {
                        if (initialState == Sheet.Menu && targetState == Sheet.Site) {
                            (fadeIn(tween(180)) + slideInVertically(tween(300, easing = FastOutSlowInEasing)) { height -> height / 3 }) togetherWith
                                (fadeOut(tween(150)) + slideOutVertically(tween(240, easing = FastOutSlowInEasing)) { height -> -height / 8 })
                        } else {
                            EnterTransition.None togetherWith ExitTransition.None
                        }
                    },
                    label = "menu-to-site-settings",
                ) { s ->
                    when (s) {
                        Sheet.Menu -> MenuSheetContent(t, ::menuAction, onDismiss = { sheet = null })
                        Sheet.Site -> if (t != null) SiteSettingsContent(t, onDone = { sheet = null })
                        else -> Unit
                    }
                }
            } else {
                when (activeSheet) {
                    is Sheet.Search -> SearchSheetContent(activity, activeSheet.prefill, activeSheet.private, activeSheet.newTab, onDone = { sheet = null; switcher = false; screen = Screen.None; finding = false })
                    Sheet.Summary -> if (t != null) SummaryContent(t)
                    Sheet.Translate -> if (t != null) TranslateContent(t, onDone = { sheet = null })
                    else -> Unit
                }
            }
        }

        // ---- Browse for me: one cited answer from several pages
        val browsing = dev.latch.browser.browser.BrowseForMe.state
        ArcSheet(browsing !is dev.latch.browser.browser.BrowseForMe.State.Idle, onDismiss = { dev.latch.browser.browser.BrowseForMe.close() }) {
            BrowseContent()
        }

        // ---- Long-press context menu
        val ctxReq = Browser.prompts.firstOrNull() as? Req.Context
        var lastCtx by remember { mutableStateOf<Req.Context?>(null) }
        if (ctxReq != null) lastCtx = ctxReq
        ArcSheet(ctxReq != null, onDismiss = { ctxReq?.let { Browser.pop(it) } }) {
            lastCtx?.let { r -> ContextMenuContent(r.tab, r.el, onDone = { Browser.pop(r) }) }
        }

        // ---- Full-screen pages
        val motion = MaterialTheme.motionScheme
        AnimatedContent(
            screen,
            transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
            label = "screen",
        ) { sc ->
            when (sc) {
                Screen.None -> Box(Modifier)
                Screen.Settings -> SettingsScreen(activity, state = settingsScroll, onBack = { settingsChild = false; screen = Screen.None }, onOpen = { settingsChild = true; screen = it })
                Screen.Profiles -> ProfilesScreen(activity, onBack = { screen = Screen.Settings })
                Screen.History -> HistoryScreen(onBack = { screen = if (settingsChild) Screen.Settings else Screen.None })
                Screen.Downloads -> DownloadsScreen(activity, onBack = { screen = if (settingsChild) Screen.Settings else Screen.None })
                Screen.Extensions -> ExtensionsScreen(onBack = { screen = if (settingsChild) Screen.Settings else Screen.None })
                Screen.Passwords -> PasswordsScreen(activity, onBack = { screen = Screen.Settings })
                Screen.Sync -> SyncScreen(activity, onBack = { screen = Screen.Settings }, onClose = { screen = Screen.None }, onOpenTabs = { screen = Screen.SyncedTabs })
                Screen.AiProviders -> AiProvidersScreen(onBack = { screen = Screen.Settings })
                Screen.SyncedTabs -> SyncedTabsScreen(onBack = { screen = Screen.Sync }, onOpen = { url ->
                    screen = Screen.None
                    Browser.open(url, inNewTab = false)
                })
            }
        }

        // ---- An add-on's panel (uBlock Origin's, for one). It has the screen to itself, as in Firefox for Android.
        dev.latch.browser.browser.AddonActions.panel?.let { p -> androidx.compose.runtime.key(p) { AddonPanelScreen(p) } }

        PromptHost()

        // Swipe a snackbar sideways (or tap its text) to get rid of it straight away.
        SnackbarHost(snackHost, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp)) { data ->
            val swipe = androidx.compose.material3.rememberSwipeToDismissBoxState()
            androidx.compose.material3.SwipeToDismissBox(
                swipe, backgroundContent = {},
                onDismiss = { data.dismiss() },
            ) {
                androidx.compose.material3.Snackbar(data, Modifier.pointerInputTap { data.dismiss() })
            }
        }
    }
}
}
