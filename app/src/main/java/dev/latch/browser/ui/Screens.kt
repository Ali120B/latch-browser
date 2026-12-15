@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.latch.browser.ui

import dev.latch.browser.t

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import dev.latch.browser.MainActivity
import dev.latch.browser.browser.AiSummary
import dev.latch.browser.browser.Browser
import dev.latch.browser.browser.Downloads
import dev.latch.browser.browser.Engine
import dev.latch.browser.browser.Search
import dev.latch.browser.data.HistoryEntry
import dev.latch.browser.data.EncryptedBackup
import dev.latch.browser.data.HistoryStore
import dev.latch.browser.data.Prefs
import dev.latch.browser.net.Net
import dev.latch.browser.sync.FirefoxSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.StorageController
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

enum class Screen { None, Settings, Profiles, History, Downloads, Extensions, Passwords, Sync, SyncedTabs, AiProviders }

@Composable
fun FullScreen(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { MIcon(Sym.ArrowBack, "Back") }
            Spacer(Modifier.weight(1f))
            actions()
        }
        Text(title.t, style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 12.dp).semantics { heading() })
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

// ======================================================================= Settings

@Composable
fun SettingsScreen(
    activity: MainActivity,
    state: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
) {
    var engineDialog by remember { mutableStateOf(false) }
    var langDialog by remember { mutableStateOf(false) }
    var dohDialog by remember { mutableStateOf(false) }
    var clearDialog by remember { mutableStateOf(false) }
    var fireOnDialog by remember { mutableStateOf(false) }
    var fireproofDialog by remember { mutableStateOf(false) }
    var burnDialog by remember { mutableStateOf(false) }
    var pinsDialog by remember { mutableStateOf(false) }
    var studio by remember { mutableStateOf(false) }
    var backupChoice by remember { mutableStateOf(false) }
    var backupMode by remember { mutableStateOf(0) } // 1 export, 2 restore
    var backupPasswordDialog by remember { mutableStateOf(false) }
    var backupPassword by remember { mutableStateOf("") }
    var backupPasswordAgain by remember { mutableStateOf("") }
    var backupError by remember { mutableStateOf<String?>(null) }
    var transferPassword by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val widgetSel = remember { mutableStateListOf<String>() }
    fun openPinsDialog() {
        widgetSel.clear()
        widgetSel.addAll(Prefs.widgetPinList())
        pinsDialog = true
    }
    val cs = MaterialTheme.colorScheme
    fun apply() = Engine.applySettings()
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val password = transferPassword
            val tabs = Browser.backupTabs()
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { EncryptedBackup.create(password.toCharArray(), tabs).also { EncryptedBackup.write(activity.applicationContext, uri, it) } } }
                    .onSuccess { Browser.host?.snack("Encrypted backup saved") }
                    .onFailure { Browser.host?.snack(it.message ?: "Couldn't save the backup") }
                transferPassword = ""
            }
        }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val password = transferPassword
            scope.launch {
                runCatching {
                    val data = withContext(Dispatchers.IO) { EncryptedBackup.read(EncryptedBackup.open(activity.applicationContext, uri), password.toCharArray()) }
                    withContext(Dispatchers.Main) { EncryptedBackup.restorePreferences(data); dev.latch.browser.Lang.apply(activity); Browser.prepareBackupRestore() }
                    withContext(Dispatchers.IO) { EncryptedBackup.restoreHistory(data) }
                    withContext(Dispatchers.Main) {
                        EncryptedBackup.restoreVault(data)
                        Engine.applySettings()
                        EncryptedBackup.restoreTabs(data)
                        Browser.applyUserAgent()
                    }
                }.onSuccess { Browser.host?.snack("Backup restored") }
                    .onFailure { Browser.cancelBackupRestore(); Browser.host?.snack(it.message ?: "Couldn't restore this backup") }
                transferPassword = ""
            }
        }
    }
    LaunchedEffect(Unit) { Engine.refreshExtensions() }

    FullScreen("Settings", onBack) {
        LazyColumn(state = state, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp), modifier = Modifier.navigationBarsPadding()) {
            item {
                Spacer(Modifier.height(8.dp))
                Surface(
                    onClick = { onOpen(Screen.Profiles) },
                    shape = RoundedCornerShape(latchCorner(28.dp)),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProfileAvatar(Prefs.profile(Prefs.activeProfileId), 42.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(Prefs.profileName(Prefs.activeProfileId), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        MIcon(Sym.ArrowForward, "Profiles", tint = cs.onSurfaceVariant)
                    }
                }
            }
            if (activity.defaultBrowserStatusKnown && !activity.isDefaultBrowser) item {
                Surface(onClick = { activity.openDefaultBrowserSettings() }, shape = RoundedCornerShape(latchCorner(32.dp)), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(latchCorner(16.dp))).background(androidx.compose.ui.res.colorResource(dev.latch.browser.R.color.ic_bg)),
                            contentAlignment = Alignment.Center,
                        ) {
                            // A fidget-spinner logo: drag around it to spin, tap the card to open the setting.
                            SpinLogo(size = 36.dp, description = null)
                        }
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text("Make Latch your default browser".t, style = MaterialTheme.typography.titleMedium, color = cs.onPrimaryContainer)
                            Text("Open links from every app in Latch".t, style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer)
                        }
                    }
                }
            }
            if (updatePending()) {
                item { UpdateCard(onOpenPage = { Browser.open(it, inNewTab = true); onBack() }, modifier = Modifier.padding(top = 12.dp)) }
                item { Spacer(Modifier.height(12.dp)) }
            }

            item { SectionLabel("Appearance") }
            item {
                ChoiceGroup("Theme", listOf("System", "Light", "Dark"), Prefs.themeMode, index = 0, count = 7) {
                    Prefs.themeMode = it; apply()
                }
            }
            item { ToggleRow("OLED black", Prefs.oled, 1, 7, "Pure black in dark mode — saves battery on OLED screens") { Prefs.oled = it; apply() } }
            item {
                ToggleRow("Dynamic color", Prefs.dynamicColor, 2, 7, "Match your wallpaper (Material You)", enabled = Build.VERSION.SDK_INT >= 31) { Prefs.dynamicColor = it }
            }
            item { ChoiceGroup("Websites", listOf("Auto", "Light", "Dark"), Prefs.webTheme, index = 3, count = 7) { Prefs.webTheme = it; apply() } }
            item { ToggleRow("Hide bar while scrolling", Prefs.autoHideBar, 4, 7, "Slides away as you scroll down a page, back when you scroll up") { Prefs.autoHideBar = it } }
            // Latch's own language: the phone's when Latch has it, or one picked here.
            item { ClickRow("Language", dev.latch.browser.Lang.NAMES[Prefs.language] ?: "System", 5, 7) { langDialog = true } }
            item { ClickRow("Theme studio", "Accent, corners, bar and wallpaper blend", 6, 7) { studio = true } }
            item {
                SettingBlock("Text size · ${Math.round(Prefs.uiTextScale * 100)}%", 0, 2) {
                    Slider(
                        value = Prefs.uiTextScale,
                        onValueChange = { Prefs.uiTextScale = (Math.round(it * 20) / 20f).coerceIn(0.8f, 1.5f) },
                        valueRange = 0.8f..1.5f,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Affects Latch's menus, settings and tabs, not website text. Use the menu's Zoom for pages.".t,
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { Prefs.uiTextScale = 1f }) { Text("Reset".t) }
                    }
                    Spacer(Modifier.height(4.dp))
                    // Live preview: everything here is normal Compose text, so it grows and shrinks with the slider.
                    Surface(shape = RoundedCornerShape(latchCorner(18.dp)), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(cs.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) { Text("Aa".t, style = MaterialTheme.typography.titleMedium, color = cs.onPrimaryContainer) }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("The quick brown fox".t, style = MaterialTheme.typography.titleMedium)
                                Text("Jumps over the lazy dog".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            item {
                SettingBlock("Display size · ${Math.round(Prefs.uiScale * 100)}%", 1, 2) {
                    Slider(
                        value = Prefs.uiScale,
                        onValueChange = { Prefs.uiScale = (Math.round(it * 20) / 20f).coerceIn(0.85f, 1.15f) },
                        valueRange = 0.85f..1.15f,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Scales the spacing, bars, cards and icons around Latch's text.".t,
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { Prefs.uiScale = 1f }) { Text("Reset".t) }
                    }
                }
            }

            item { SectionLabel("Search") }
            item { ClickRow("Search engine", Search.engine.name, 0, 2) { engineDialog = true } }
            item { ToggleRow("Search suggestions", Prefs.suggestions, 1, 2, "From DuckDuckGo autocomplete; never in private tabs") { Prefs.suggestions = it } }

            item { SectionLabel("Home") }
            item {
                ChoiceGroup("Homepage", listOf("Latch home", "Blank", "A page"), Prefs.homeMode, index = 0, count = if (Prefs.homeMode == 2) 2 else 1) { Prefs.homeMode = it }
            }
            if (Prefs.homeMode == 2) item {
                TextRow("Homepage address", Prefs.homeUrl, "e.g. duckduckgo.com", 1, 2) { Prefs.homeUrl = it }
            }
            if (Prefs.homeMode == 1) item {
                ChoiceGroup("Logo", listOf("Latch Fling", "Latch Spin"), Prefs.blankLogo, index = 0, count = 1) { Prefs.blankLogo = it }
            }
            item {
                Text(
                    (when (Prefs.homeMode) {
                        1 -> "New tabs show just the Latch logo, like Arc. Tap it to search."
                        2 -> "New tabs open this page. Long-press + for a private search."
                        else -> "Clock, weather, pinned sites, Wikipedia and Hacker News. Customise it below."
                    }).t,
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 14.dp),
                )
            }
            if (Prefs.homeMode == 0) {
                item { ChoiceGroup("Clock", listOf("System", "12-hour", "24-hour"), Prefs.clock, index = 0, count = 7) { Prefs.clock = it } }
                item { ToggleRow("Weather", Prefs.homeWeather, 1, 7, "Open-Meteo, no account needed") { Prefs.homeWeather = it } }
                item { TextRow("Weather city", Prefs.weatherCity, "Leave empty to use your location", 2, 7) { Prefs.weatherCity = it } }
                item { ToggleRow("Fahrenheit", Prefs.fahrenheit, 3, 7) { Prefs.fahrenheit = it } }
                item { ToggleRow("Wikipedia", Prefs.homeWiki, 4, 7, "Featured article, news, on this day") { Prefs.homeWiki = it } }
                item { ToggleRow("Hacker News", Prefs.homeHN, 5, 7) { Prefs.homeHN = it } }
                item { ToggleRow("Recently visited", Prefs.homeRecent, 6, 7) { Prefs.homeRecent = it } }
            }
            item { ToggleRow("Auto-open keyboard", Prefs.autoKeyboard, 0, 1, "Open Search and the keyboard when Latch starts. Off: just open the app and tap + to search.") { Prefs.autoKeyboard = it } }

            item { SectionLabel("Ad blocker") }
            val adsOn = Prefs.adBlock && Engine.adBlocker?.metaData?.enabled != false
            item {
                val ubo = Engine.adBlocker
                ToggleRow("Block ads", Prefs.adBlock && ubo?.metaData?.enabled != false, 0, if (adsOn) 2 else 1,
                    when {
                        Engine.adBlockInstalling.value -> "Setting up uBlock Origin…"
                        ubo != null -> "uBlock Origin ${ubo.metaData.version} · ads, trackers, malware & annoyances"
                        else -> "uBlock Origin — open-source, built in"
                    },
                ) { Engine.setAdBlock(activity, it) }
            }
            if (adsOn) item {
                ClickRow("Filters & allowed sites", "Choose filter lists, allow ads on sites you support", 1, 2) {
                    val url = Engine.adBlocker?.metaData?.optionsPageUrl
                    if (url != null) { Browser.newTab(url); onBack() } else Browser.host?.snack("Turn on the ad blocker first")
                }
            }

            item { SectionLabel("Summarize") }
            item {
                ToggleRow("AI summaries", Prefs.aiSummary == 1, 0, if (Prefs.aiSummary == 1) 3 else 1,
                    "Sends the page's text to an AI service for a real summary. Off: key sentences are picked on your device. Never used in private tabs.",
                ) { Prefs.aiSummary = if (it) 1 else 2 }
            }
            if (Prefs.aiSummary == 1) item {
                ToggleRow("Browse for me", Prefs.browseForMe, 1, 3,
                    "Show a small Browse for me pill beside each search suggestion. It reads the top results and writes one cited answer.",
                ) { Prefs.browseForMe = it }
            }
            if (Prefs.aiSummary == 1) item {
                ClickRow("AI provider",
                    if (Prefs.aiCustomEnabled) "Custom · ${AiSummary.provider(Prefs.aiProvider).name}" else "Pollinations (free, no key)",
                    2, 3,
                ) { onOpen(Screen.AiProviders) }
            }

            item { SectionLabel("Privacy & security") }
            item { ChoiceGroup("Tracking protection", listOf("Off", "Standard", "Strict"), Prefs.etp, index = 0, count = 7) { Prefs.etp = it; apply() } }
            item { ToggleRow("HTTPS-only mode", Prefs.httpsOnly, 1, 7, "Upgrade every connection to HTTPS") { Prefs.httpsOnly = it; apply() } }
            item { ToggleRow("Global Privacy Control", Prefs.gpc, 2, 7, "Tell sites not to sell or share your data") { Prefs.gpc = it; apply() } }
            item { ToggleRow("Safe Browsing", Prefs.safeBrowsing, 3, 7, "Warn about phishing and malware") { Prefs.safeBrowsing = it; apply() } }
            item { ClickRow("Secure DNS (DNS over HTTPS)", Engine.dohName(), 4, 7) { dohDialog = true } }
            item { ClickRow("Clear browsing data", "History, cookies, cache, permissions", 5, 7) { clearDialog = true } }
            item { ToggleRow("Screenshot restriction", Prefs.noScreenshots, 6, 7, "Blocks screenshots and screen recording, and shows a blank screen when sharing") { Prefs.noScreenshots = it; activity.applyRecentsPrivacy() } }

            item { SectionLabel("Forget & lock") }
            val fireRows = if (Prefs.forget) 5 else 2
            val lockRows = if (Prefs.appLock) 1 else 0
            item {
                ToggleRow("Forget everything when closed", Prefs.forget, 0, fireRows,
                    "Every start is a blank slate, like DuckDuckGo: tabs, history, cookies and sign-ins are erased. Fireproofed sites stay signed in.",
                ) { on -> if (on) fireOnDialog = true else Prefs.forget = false }
            }
            if (Prefs.forget) {
                item { ToggleRow("Ask to fireproof after signing in", Prefs.fireAsk, 1, fireRows, "Offers to keep a site signed in right after you sign in to it") { Prefs.fireAsk = it } }
                item {
                    val n = Prefs.fireproof.size
                    ClickRow("Fireproofed sites", if (n == 0) "None yet: every site is forgotten" else "$n ${if (n == 1) "site stays" else "sites stay"} signed in", 2, fireRows) { fireproofDialog = true }
                }
                item { ClickRow("Forget now", "Erase this session and start fresh", 3, fireRows) { burnDialog = true } }
            }
            item {
                ToggleRow("App lock", Prefs.appLock, fireRows - 1, fireRows + lockRows,
                    "Fingerprint, face or your screen lock to open Latch. Hides Latch's preview in Recents on Android 13+.",
                ) { on ->
                    if (!on) {
                        // Turning the lock off asks first, so someone holding an unlocked phone can't.
                        if (!activity.canAuthenticate()) { Prefs.appLock = false; activity.applyRecentsPrivacy() }
                        else activity.authenticate("Turn off app lock", "Confirm it's you") { ok -> if (ok) { Prefs.appLock = false; activity.applyRecentsPrivacy() } }
                    } else if (!activity.canAuthenticate()) {
                        Browser.host?.snack("Set up a screen lock or fingerprint in Android settings first", "Settings") {
                            runCatching { activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
                        }
                    } else activity.authenticate("Turn on app lock", "Confirm it's you") { ok ->
                        if (ok) { Prefs.appLock = true; activity.applyRecentsPrivacy() }
                    }
                }
            }

            if (Prefs.appLock) item {
                ChoiceGroup("Lock after leaving Latch", listOf("Right away", "1 min", "5 min", "15 min", "30 min"), Prefs.lockAfter, index = fireRows, count = fireRows + 1) { Prefs.lockAfter = it }
            }

            item { SectionLabel("Tabs & speed") }
            item {
                ChoiceGroup("Put idle tabs to sleep", listOf("5 min", "30 min", "2 hours", "Never", "Custom"), Prefs.sleepAfter, index = 0, count = 5) { Prefs.sleepAfter = it; Browser.sleepCheck() }
            }
            if (Prefs.sleepAfter == 4) item {
                SettingBlock("Custom idle time · ${Prefs.sleepCustomMinutes} min", 0, 1) {
                    Slider(
                        value = Prefs.sleepCustomMinutes.toFloat(),
                        onValueChange = { Prefs.sleepCustomMinutes = Math.round(it).coerceIn(1, 240) },
                        valueRange = 1f..240f,
                    )
                    Text("A tab goes to sleep after this many minutes without use. Tabs playing media, on a call, private tabs and sites kept awake never sleep.".t,
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )
                }
            }
            item {
                SettingBlock("How sleeping works", 1, 5) {
                    Text("Sleeping tabs save memory and restore your place when reopened. Media, calls, private tabs and sites marked Keep awake are exempt.".t,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                ChoiceGroup("Close tabs you haven't used for", listOf("Never", "A day", "A week", "A month"), Prefs.closeAfter, index = 2, count = 5) { Prefs.closeAfter = it; Browser.sleepCheck() }
            }
            item {
                ToggleRow("Connect ahead while typing", Prefs.preconnect, 3, 5,
                    "Opens the connection to your search engine, and to a site whose address Latch recognises, before you press Go. Never in private tabs.",
                ) { Prefs.preconnect = it }
            }
            item {
                ToggleRow("Keep switcher position", Prefs.keepSwitcherPosition, 4, 5,
                    "Closing a tab stays on the card you're viewing instead of jumping to the current tab.",
                ) { Prefs.keepSwitcherPosition = it }
            }

            item { SectionLabel("Sites") }
            item { ToggleRow("JavaScript", Prefs.javascript, 0, 6) { Prefs.javascript = it; apply() } }
            item { ToggleRow("Always allow zoom", Prefs.forceZoom, 1, 6, "Pinch-zoom even when a site blocks it") { Prefs.forceZoom = it; apply() } }
            item { ChoiceGroup("Autoplay", listOf("Allow", "No sound", "Block"), Prefs.autoplay, index = 2, count = 6) { Prefs.autoplay = it } }
            item { ToggleRow("Desktop site by default", Prefs.desktopDefault, 3, 6) { Prefs.desktopDefault = it } }
            item {
                ToggleRow("Restore tabs on launch", Prefs.restoreTabs && !Prefs.forget, 4, 6,
                    if (Prefs.forget) "Off while Forget everything when closed is on" else null, enabled = !Prefs.forget,
                ) { Prefs.restoreTabs = it }
            }
            item {
                ChoiceGroup("When Latch starts", listOf("Last tab", "New tab", "Homepage"), Prefs.startupMode, index = 5, count = 6) { Prefs.startupMode = it }
            }
            item {
                Text(
                    if (Prefs.forget || !Prefs.restoreTabs) "Tabs are not restored, so Last tab opens search instead."
                    else "Last tab returns to the page you were on. New tab opens search. Homepage opens your configured homepage.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 14.dp),
                )
            }

            item { SectionLabel("Your stuff") }
            item {
                val n = dev.latch.browser.data.Vault.logins.size
                ClickRow("Passwords, passkeys & autofill", if (n == 0) "Save passwords, cards and addresses · passkeys" else "$n saved ${if (n == 1) "password" else "passwords"} · passkeys · cards · addresses", 0, 5) { onOpen(Screen.Passwords) }
            }
            item {
                // Counted off the main thread: a long history made opening Settings stutter.
                var pages by remember { mutableStateOf<Int?>(null) }
                val hv = HistoryStore.version.intValue
                LaunchedEffect(hv, Prefs.activeProfileId) { pages = withContext(Dispatchers.IO) { runCatching { HistoryStore.count() }.getOrDefault(0) } }
                ClickRow("History", pages?.let { "$it pages" } ?: "Pages you've visited", 1, 5) { onOpen(Screen.History) }
            }
            item { ClickRow("Downloads", "${Downloads.all().size} files", 2, 5) { onOpen(Screen.Downloads) } }
            item { ClickRow("Add-ons", "${Engine.extensions.size} installed · uBlock Origin, Dark Reader…", 3, 5) { onOpen(Screen.Extensions) } }
            item {
                val chosen = Prefs.widgetPinList().size
                ClickRow("Pins widget", if (chosen == 0) "All pins" else "$chosen selected", 4, 5) { openPinsDialog() }
            }

            item { SectionLabel("Sync") }
            item {
                val signed = FirefoxSync.signedIn
                ClickRow("Firefox Sync",
                    when {
                        !FirefoxSync.available -> "Not configured in this build"
                        signed -> "${FirefoxSync.email.ifBlank { Prefs.syncEmail }} · ${syncAgo(FirefoxSync.lastSync)}"
                        else -> "Sync tabs, pins and passwords with Firefox or Zen"
                    },
                    0, 1,
                ) { onOpen(Screen.Sync) }
            }

            item { SectionLabel("Backup & restore") }
            item { ClickRow("Encrypted backup", "Profiles, settings, history and saved passwords", 0, 1) { backupChoice = true } }

            item { SectionLabel("Advanced") }
            item {
                ToggleRow("Experimental web features", Prefs.experimentalWeb, 0, 4,
                    "WebGPU, CSS masonry, cross-page view transitions and Web MIDI before Firefox ships them on Android. Restart Latch after changing.",
                ) { Prefs.experimentalWeb = it; apply() }
            }
            item {
                ToggleRow("Show Latch in user agent", Prefs.uaLatch, 1, 4, "Websites see “Latch/${dev.latch.browser.BuildConfig.VERSION_NAME}” after Firefox. Off by default: Google and some sites reject unknown browser tokens.") {
                    Prefs.uaLatch = it; Browser.applyUserAgent()
                }
            }
            item { ToggleRow("Remote debugging", Prefs.remoteDebugging, 2, 4, "Debug pages from desktop Firefox via USB") { Prefs.remoteDebugging = it; apply() } }
            item { ClickRow("about:config", "Every Gecko preference, for experts", 3, 4) { Browser.newTab("about:config"); onBack() } }

            item { SectionLabel("Updates") }
            item { UpdateSection(onOpenPage = { Browser.open(it, inNewTab = true); onBack() }) }

            item { SectionLabel("About") }
            item {
                SettingBlock("Latch ${dev.latch.browser.BuildConfig.VERSION_NAME}", 0, 1) {
                    Text(
                        "Based on Ark by visiuun · GeckoView ${org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION}\n" +
                            "Material 3 Expressive · PolyForm Noncommercial 1.0.0 + Ark terms\n" +
                            "Data: Open-Meteo, OpenStreetMap, Wikipedia, Hacker News and DuckDuckGo.",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (langDialog) AlertDialog(
        onDismissRequest = { langDialog = false },
        title = { Text("Language".t) },
        text = {
            // Each language under its own name, so it can be found from any other one.
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                (listOf("" to "System") + dev.latch.browser.Lang.NAMES.toList()).forEach { (code, name) ->
                    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(latchCorner(14.dp))).selectable(selected = Prefs.language == code, role = androidx.compose.ui.semantics.Role.RadioButton) { Prefs.language = code; dev.latch.browser.Lang.apply(activity); langDialog = false }.heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(Prefs.language == code, null); Spacer(Modifier.width(10.dp)); Text(name)
                    }
                }
            }
        },
        confirmButton = { TextButton({ langDialog = false }) { Text("Done".t) } },
    )

    if (backupChoice) AlertDialog(
        onDismissRequest = { backupChoice = false },
        title = { Text("Encrypted backup".t) },
        text = {
            Text("Export or restore profiles, settings, open tab addresses, history, and saved passwords. Restore replaces those items on this device. The file is encrypted with a password you choose. Website sign-ins and Firefox account credentials aren't included.".t)
        },
        confirmButton = { TextButton({ backupChoice = false; backupMode = 1; backupError = null; backupPasswordDialog = true }) { Text("Export".t) } },
        dismissButton = { TextButton({ backupChoice = false; backupMode = 2; backupError = null; backupPasswordDialog = true }) { Text("Restore".t) } },
    )

    if (backupPasswordDialog) AlertDialog(
        onDismissRequest = { backupPasswordDialog = false; backupPassword = ""; backupPasswordAgain = "" },
        title = { Text(if (backupMode == 1) "Protect the backup" else "Unlock the backup") },
        text = {
            Column {
                Text(if (backupMode == 1) "Use at least 8 characters. You'll need this password to restore the file." else "Enter the password used when this backup was created.")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(backupPassword, { backupPassword = it; backupError = null }, label = { Text("Password".t) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                if (backupMode == 1) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(backupPasswordAgain, { backupPasswordAgain = it; backupError = null }, label = { Text("Confirm password".t) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
                backupError?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    backupPassword.length < 8 -> backupError = "Use at least 8 characters."
                    backupMode == 1 && backupPassword != backupPasswordAgain -> backupError = "The passwords don't match."
                    else -> {
                        transferPassword = backupPassword
                        backupPasswordDialog = false
                        if (backupMode == 1) exportBackup.launch("Latch-backup-${System.currentTimeMillis()}.latchbackup")
                        else importBackup.launch(arrayOf("application/octet-stream", "*/*"))
                        backupPassword = ""; backupPasswordAgain = ""
                    }
                }
            }) { Text(if (backupMode == 1) "Choose file" else "Select file") }
        },
        dismissButton = { TextButton({ backupPasswordDialog = false; backupPassword = ""; backupPasswordAgain = "" }) { Text("Cancel".t) } },
    )

    if (engineDialog) AlertDialog(
        onDismissRequest = { engineDialog = false },
        title = { Text("Search engine".t) },
        text = {
            Column {
                Search.engines.forEach { e ->
                    Row(Modifier.fillMaxWidth().clip(CircleShape).selectable(selected = Prefs.searchEngine == e.id, role = androidx.compose.ui.semantics.Role.RadioButton) { Prefs.searchEngine = e.id; engineDialog = false }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(Prefs.searchEngine == e.id, null); Spacer(Modifier.width(10.dp)); Text(e.name)
                    }
                }
            }
        },
        confirmButton = { TextButton({ engineDialog = false }) { Text("Done".t) } },
    )

    if (dohDialog) AlertDialog(
        onDismissRequest = { dohDialog = false },
        title = { Text("Secure DNS".t) },
        text = {
            var custom by remember { mutableStateOf(Prefs.dohCustom.ifBlank { "https://" }) }
            var editing by remember { mutableStateOf(Prefs.doh == Engine.DOH_CUSTOM) }
            val ok = Engine.validDoh(custom)
            val showError = !ok && custom.length > 8
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Engine.DOH.forEachIndexed { i, d ->
                    Row(Modifier.fillMaxWidth().clip(CircleShape).selectable(selected = Prefs.doh == i && !editing, role = androidx.compose.ui.semantics.Role.RadioButton) { Prefs.doh = i; Engine.applySettings(); dohDialog = false }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(Prefs.doh == i && !editing, null); Spacer(Modifier.width(10.dp)); Text(d.name)
                    }
                }
                Row(Modifier.fillMaxWidth().clip(CircleShape).selectable(selected = editing, role = androidx.compose.ui.semantics.Role.RadioButton) { editing = true }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(editing, null); Spacer(Modifier.width(10.dp)); Text("Custom".t)
                }
                if (editing) {
                    OutlinedTextField(
                        custom, { custom = it.trim() }, singleLine = true, shape = RoundedCornerShape(latchCorner(16.dp)),
                        label = { Text("Resolver URL".t) }, isError = showError,
                        supportingText = { Text(if (showError) "Needs a full https:// address" else "e.g. https://dns.example.com/dns-query") },
                        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                    TextButton(
                        onClick = { Prefs.dohCustom = custom; Prefs.doh = Engine.DOH_CUSTOM; Engine.applySettings(); dohDialog = false },
                        enabled = ok, modifier = Modifier.align(Alignment.End),
                    ) { Text("Use this resolver".t) }
                }
            }
        },
        confirmButton = { TextButton({ dohDialog = false }) { Text("Done".t) } },
    )

    if (clearDialog) ClearDataDialog { clearDialog = false }
    if (fireOnDialog) FireOnDialog { fireOnDialog = false }
    if (fireproofDialog) FireproofDialog { fireproofDialog = false }
    if (burnDialog) AlertDialog(
        onDismissRequest = { burnDialog = false },
        icon = { MIcon("*" + Sym.Fire, null, tint = cs.error) },
        title = { Text("Forget everything now?".t) },
        text = {
            val n = Prefs.fireproof.size
            Text(
                "This closes all your tabs and erases history, cookies, site data and sign-ins right now. It can't be undone." +
                    if (n > 0) " Your $n fireproofed ${if (n == 1) "site stays" else "sites stay"} signed in." else "",
            )
        },
        confirmButton = {
            TextButton({ burnDialog = false; onBack(); dev.latch.browser.browser.Fire.burn { Browser.host?.snack("Everything was erased") } }) { Text("Forget everything".t, color = cs.error) }
        },
        dismissButton = { TextButton({ burnDialog = false }) { Text("Cancel".t) } },
    )
    if (pinsDialog) AlertDialog(
        onDismissRequest = { pinsDialog = false },
        title = { Text("Pins widget".t) },
        text = {
            if (Prefs.pins.isEmpty()) {
                Text("Pin a site from Latch’s menu first, then choose which pins appear in the widget.".t)
            } else {
                Column {
                    Column(
                        Modifier.heightIn(max = 360.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        Prefs.pins.forEach { pin ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = pin.url in widgetSel,
                                    onCheckedChange = { on -> if (on) widgetSel.add(pin.url) else widgetSel.remove(pin.url) },
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(pin.title.ifBlank { pin.url }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(pin.url, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Text("Leave every box unchecked to show all pins.".t,
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton({ Prefs.setWidgetPins(widgetSel.toList()); pinsDialog = false }) { Text("Save".t) }
        },
        dismissButton = { TextButton({ pinsDialog = false }) { Text("Cancel".t) } },
    )
    if (studio) ThemeStudioDialog { studio = false }
}

/** Where a just-picked picture waits until the profile is saved. */
private const val PENDING_PROFILE_PHOTO = "__pending_profile_photo__"

/** The last whole character of what was typed: one emoji (however many code points it takes) or one letter. */
private fun lastGrapheme(text: String): String {
    val t = text.trim()
    val b = java.text.BreakIterator.getCharacterInstance().apply { setText(t) }
    val end = b.last()
    val start = b.previous()
    return if (start == java.text.BreakIterator.DONE) "" else t.substring(start, end)
}

private val PROFILE_SYMBOLS = listOf("💼", "🏠", "🎓", "🎮", "🛒", "✈️", "🎵", "❤️", "⭐", "🌙")

/** Profiles as a page: switch, create, rename/recolour, lock and delete. */
@Composable
fun ProfilesScreen(activity: MainActivity, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var editorOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<dev.latch.browser.data.BrowserProfile?>(null) }
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(0L) }
    var hue by remember { mutableStateOf(340f) }
    var sat by remember { mutableStateOf(0.6f) }
    var value by remember { mutableStateOf(0.85f) }
    var custom by remember { mutableStateOf(false) }
    // What the profile shows: 0 the first letter of its name, 1 a symbol, 2 a picture.
    var kind by remember { mutableIntStateOf(0) }
    var symbol by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf(0L) }
    var pendingPhoto by remember { mutableStateOf(false) }
    var loadingPhoto by remember { mutableStateOf(false) }
    // Profile lock (#4) editor state, reset in openEditor.
    var lockOn by remember { mutableStateOf(false) }
    var lockMethod by remember { mutableIntStateOf(0) }
    var lockPinNew by remember { mutableStateOf("") }
    var lockPinAgain by remember { mutableStateOf("") }
    var lockCurrentPin by remember { mutableStateOf("") }
    var lockError by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<dev.latch.browser.data.BrowserProfile?>(null) }
    fun setHsv() {
        color = Color.hsv(hue, sat, value).toArgb().toLong() and 0xFFFFFFFFL
    }
    fun openEditor(profile: dev.latch.browser.data.BrowserProfile?) {
        editing = profile
        name = profile?.name ?: ""
        color = profile?.color ?: 0L
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV((color.takeIf { it != 0L } ?: Color(0xFF8E3F63).toArgb().toLong()).toInt(), hsv)
        hue = hsv[0]; sat = hsv[1]; value = hsv[2]
        custom = false
        symbol = profile?.symbol.orEmpty()
        photo = profile?.photo ?: 0L
        pendingPhoto = false
        loadingPhoto = false
        kind = when {
            photo != 0L -> 2
            symbol.isNotBlank() -> 1
            else -> 0
        }
        lockOn = profile?.let { Prefs.profileLockEnabled(it.id) } ?: false
        lockMethod = profile?.let { Prefs.profileLockMethod(it.id) } ?: 0
        lockPinNew = ""; lockPinAgain = ""; lockCurrentPin = ""; lockError = null
        editorOpen = true
    }
    fun closeEditor() {
        if (pendingPhoto) { Prefs.removeProfilePhoto(PENDING_PROFILE_PHOTO); pendingPhoto = false }
        editorOpen = false
    }
    /**
     * Saves the picture choice for [id]: a just-picked picture moves out of its temporary file, a kept one
     * stays, and choosing a letter or symbol deletes any picture the profile had.
     */
    fun applyPicture(id: String) {
        if (kind == 2 && photo != 0L) {
            val stamp = if (pendingPhoto) Prefs.adoptProfilePhoto(id, PENDING_PROFILE_PHOTO) else photo
            Prefs.updateProfile(id, name, color, symbol = "", photo = stamp)
        } else {
            if (pendingPhoto) Prefs.removeProfilePhoto(PENDING_PROFILE_PHOTO)
            Prefs.removeProfilePhoto(id)
            Prefs.updateProfile(id, name, color, symbol = if (kind == 1) symbol else "", photo = 0L)
        }
        pendingPhoto = false
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        activity.ownSheet(false)
        if (uri == null) return@rememberLauncherForActivityResult
        loadingPhoto = true
        scope.launch {
            val stamp = withContext(Dispatchers.IO) { Prefs.importProfilePhoto(PENDING_PROFILE_PHOTO, uri) }
            loadingPhoto = false
            if (stamp == null) {
                activity.snack("Couldn't open that picture")
            } else if (editorOpen) {
                photo = stamp; pendingPhoto = true; kind = 2
            } else {
                Prefs.removeProfilePhoto(PENDING_PROFILE_PHOTO)
            }
        }
    }
    val profiles = listOf(Prefs.profile("default")) + Prefs.profiles
    FullScreen("Profiles", onBack) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
        ) {
            item {
                Text("Profiles keep tabs, sign-ins, site data and history separate.".t,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            items(profiles, key = { it.id }) { profile ->
                Surface(
                    onClick = { Browser.switchProfile(profile.id) },
                    shape = RoundedCornerShape(latchCorner(24.dp)),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProfileAvatar(Prefs.profile(profile.id), 46.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(
                            Prefs.profileName(profile.id),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (Prefs.profileLockEnabled(profile.id)) {
                            MIcon(Sym.Lock, "Profile lock on", Modifier.size(18.dp), tint = cs.primary)
                            Spacer(Modifier.width(8.dp))
                        }
                        if (profile.id == Prefs.activeProfileId) {
                            MIcon(Sym.Check, "Current profile", tint = cs.primary)
                        }
                        Box {
                            IconButton(onClick = { menuFor = profile.id }) {
                                MIcon(Sym.Edit, "Edit ${Prefs.profileName(profile.id)}", Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                            }
                            DropdownMenu(expanded = menuFor == profile.id, onDismissRequest = { menuFor = null }) {
                                DropdownMenuItem(
                                    text = { Text("Edit profile".t) },
                                    leadingIcon = { MIcon(Sym.Edit, null) },
                                    onClick = { menuFor = null; openEditor(profile) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete".t) },
                                    leadingIcon = { MIcon(Sym.Delete, null, tint = cs.error) },
                                    // The built-in profile stays, and deleting needs another profile to fall back to.
                                    enabled = profile.id != "default" && profiles.size > 1,
                                    onClick = { menuFor = null; toDelete = profile },
                                )
                            }
                        }
                    }
                }
            }
            item {
                val full = Prefs.profiles.size >= 4
                Surface(
                    onClick = { if (!full) openEditor(null) },
                    enabled = !full,
                    shape = RoundedCornerShape(latchCorner(24.dp)),
                    color = cs.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        MIcon(Sym.Add, null, tint = cs.primary)
                        Spacer(Modifier.width(14.dp))
                        Text("Create profile".t, style = MaterialTheme.typography.titleMedium, color = cs.primary)
                    }
                }
            }
            item {
                Text("${Prefs.profiles.size + 1} of 5 profiles", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 2.dp))
            }
        }
    }

    if (editorOpen) {
        val create = editing == null
        AlertDialog(
            onDismissRequest = { closeEditor() },
            title = { Text(if (create) "Create profile" else "Edit profile") },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("Profiles keep tabs, sign-ins, site data and history separate.".t, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 14.dp)) {
                        val shown = dev.latch.browser.data.BrowserProfile(
                            editing?.id ?: PENDING_PROFILE_PHOTO, name, color,
                            symbol = if (kind == 1) symbol else "",
                            photo = if (kind == 2) photo else 0L,
                        )
                        Box(contentAlignment = Alignment.Center) {
                            ProfileAvatar(shown, 64.dp, fileId = if (pendingPhoto) PENDING_PROFILE_PHOTO else shown.id)
                            if (loadingPhoto) LoadingIndicator(Modifier.size(40.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        OutlinedTextField(
                            name, { name = it.take(24) }, label = { Text("Profile name".t) },
                            placeholder = { Text("Work, School, Kids…".t) }, singleLine = true, modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween), modifier = Modifier.fillMaxWidth()) {
                        val kinds = listOf("Letter", "Symbol", "Picture")
                        kinds.forEachIndexed { i, label ->
                            ToggleButton(
                                checked = i == kind, onCheckedChange = { kind = i },
                                shapes = when (i) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    kinds.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    when (kind) {
                        0 -> Text("Shows the first letter of the name.".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                        1 -> {
                            OutlinedTextField(
                                symbol, { symbol = lastGrapheme(it) }, singleLine = true,
                                label = { Text("Emoji or symbol".t) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                supportingText = { Text("One emoji, letter or sign from your keyboard".t) },
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                                items(PROFILE_SYMBOLS) { s ->
                                    Box(
                                        Modifier.size(40.dp).clip(CircleShape).background(if (s == symbol) cs.secondaryContainer else cs.surfaceContainerHighest)
                                            .selectable(s == symbol, role = androidx.compose.ui.semantics.Role.RadioButton) { symbol = s },
                                        contentAlignment = Alignment.Center,
                                    ) { Text(s, fontSize = 18.sp) }
                                }
                            }
                        }
                        else -> TextButton(enabled = !loadingPhoto, modifier = Modifier.padding(top = 4.dp), onClick = {
                            activity.ownSheet(true)
                            runCatching { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                                .onFailure { activity.ownSheet(false) }
                        }) { MIcon(Sym.Image, null); Spacer(Modifier.width(6.dp)); Text(if (photo == 0L) "Choose a picture" else "Choose another picture") }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Icon colour".t, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeAccents.take(4).forEach { c ->
                            ProfileSwatch(c.toArgb().toLong() and 0xFFFFFFFFL, color) { color = it; custom = false }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeAccents.drop(4).forEach { c ->
                            ProfileSwatch(c.toArgb().toLong() and 0xFFFFFFFFL, color) { color = it; custom = false }
                        }
                        ProfileCustomSwatch(custom) { custom = true; setHsv() }
                    }
                    if (custom) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ProfileAvatar(dev.latch.browser.data.BrowserProfile("", name, color), 28.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Custom colour".t, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Hue · ${Math.round(hue)}°", style = MaterialTheme.typography.bodySmall)
                        Slider(value = hue, onValueChange = { hue = it; setHsv() }, valueRange = 0f..360f)
                        Text("Saturation · ${Math.round(sat * 100)}%", style = MaterialTheme.typography.bodySmall)
                        Slider(value = sat, onValueChange = { sat = it; setHsv() }, valueRange = 0f..1f)
                        Text("Brightness · ${Math.round(value * 100)}%", style = MaterialTheme.typography.bodySmall)
                        Slider(value = value, onValueChange = { value = it; setHsv() }, valueRange = 0.2f..1f)
                    }
                    if (!create) {
                        val wasEnabled = editing?.let { Prefs.profileLockEnabled(it.id) } ?: false
                        val wasMethod = editing?.let { Prefs.profileLockMethod(it.id) } ?: 0
                        Spacer(Modifier.height(16.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Lock profile".t, style = MaterialTheme.typography.titleSmall)
                                Text("Require unlock when switching to this profile, and again after leaving Latch.".t,
                                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                )
                            }
                            Switch(checked = lockOn, onCheckedChange = { lockOn = it; lockError = null })
                        }
                        if (lockOn) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth().clickable { lockMethod = 0; lockError = null },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = lockMethod == 0, onClick = { lockMethod = 0; lockError = null })
                                Column {
                                    Text("Device lock".t, style = MaterialTheme.typography.bodyLarge)
                                    Text("Fingerprint, face or your phone PIN".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().clickable { lockMethod = 1; lockError = null },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = lockMethod == 1, onClick = { lockMethod = 1; lockError = null })
                                Column {
                                    Text("Profile PIN".t, style = MaterialTheme.typography.bodyLarge)
                                    Text("A PIN used only for this profile".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                }
                            }
                            if (lockMethod == 0) {
                                if (!activity.canAuthenticate()) {
                                    Text("Set a fingerprint, face or screen lock on your phone first.".t,
                                        style = MaterialTheme.typography.bodySmall, color = cs.error,
                                    )
                                } else if (wasEnabled && wasMethod == 1) {
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedTextField(lockCurrentPin, { lockCurrentPin = it; lockError = null }, label = { Text("Current profile PIN".t) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                                }
                            } else {
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    lockPinNew, { lockPinNew = it; lockError = null },
                                    label = { Text(if (wasEnabled && wasMethod == 1) "New PIN (leave blank to keep)" else "Profile PIN") },
                                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(lockPinAgain, { lockPinAgain = it; lockError = null }, label = { Text("Confirm PIN".t) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                                Spacer(Modifier.height(4.dp))
                                Text("If you forget this PIN and have no phone screen lock, this profile cannot be recovered.".t,
                                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                )
                            }
                        } else if (wasEnabled && wasMethod == 1) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(lockCurrentPin, { lockCurrentPin = it; lockError = null }, label = { Text("Enter current PIN to turn off".t) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                        }
                        lockError?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, style = MaterialTheme.typography.bodySmall, color = cs.error)
                        }
                    }
                    if (create) Text("${Prefs.profiles.size + 1} of 5 profiles", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = editing
                    if (target == null) {
                        Prefs.createProfile(name, color)?.let { p ->
                            applyPicture(p.id)
                            Browser.switchProfile(p.id)
                        }
                        editorOpen = false
                    } else {
                        val wasEnabled = Prefs.profileLockEnabled(target.id)
                        val wasMethod = Prefs.profileLockMethod(target.id)
                        fun applyAll() {
                            applyPicture(target.id)
                            when {
                                lockOn && lockMethod == 0 -> Prefs.setProfileLockSystem(target.id)
                                lockOn && lockMethod == 1 && lockPinNew.isNotBlank() -> Prefs.setProfileLockPin(target.id, lockPinNew)
                                lockOn -> Unit // PIN method kept as-is (blank new PIN)
                                else -> Prefs.clearProfileLock(target.id)
                            }
                            editorOpen = false
                        }
                        when {
                            lockOn && lockMethod == 0 && !activity.canAuthenticate() ->
                                lockError = "Set a fingerprint, face or screen lock on your phone first"
                            lockOn && lockMethod == 1 && lockPinNew.isNotBlank() && lockPinNew.length < 4 ->
                                lockError = "PIN must be at least 4 characters"
                            lockOn && lockMethod == 1 && lockPinNew.isNotBlank() && lockPinNew != lockPinAgain ->
                                lockError = "PINs don't match"
                            lockOn && lockMethod == 1 && lockPinNew.isBlank() && !(wasEnabled && wasMethod == 1) ->
                                lockError = "Enter a profile PIN"
                            !lockOn && wasEnabled && wasMethod == 1 && !Prefs.checkProfilePin(target.id, lockCurrentPin) ->
                                lockError = "Enter your current profile PIN to turn the lock off"
                            lockOn && lockMethod == 0 && wasEnabled && wasMethod == 1 && !Prefs.checkProfilePin(target.id, lockCurrentPin) ->
                                lockError = "Enter your current profile PIN first"
                            !lockOn && wasEnabled && wasMethod == 0 ->
                                activity.authenticate("Turn off profile lock") { ok ->
                                    if (ok) applyAll() else lockError = "Authentication cancelled"
                                }
                            else -> applyAll()
                        }
                    }
                }, enabled = name.isNotBlank() && !loadingPhoto && (editing != null || Prefs.profiles.size < 4)) { Text(if (create) "Create" else "Save") }
            },
            dismissButton = { TextButton({ closeEditor() }) { Text("Cancel".t) } },
        )
    }

    toDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            icon = { MIcon(Sym.Delete, null, tint = cs.error) },
            title = { Text("Delete ${p.name}?") },
            text = { Text("This closes all of the profile's tabs and deletes its browsing history. It can't be undone.".t) },
            confirmButton = {
                TextButton(onClick = {
                    Browser.deleteProfile(p.id)
                    toDelete = null
                }) { Text("Delete".t, color = cs.error) }
            },
            dismissButton = { TextButton({ toDelete = null }) { Text("Cancel".t) } },
        )
    }
}

@Composable
private fun ThemeStudioDialog(onDismiss: () -> Unit) {
    val customNow = arkCustomAccent() ?: Color(0xFF8E3F63)
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(customNow.toArgb(), it) } }
    var custom by remember { mutableStateOf(Prefs.accentColor == -1) }
    var hue by remember { mutableStateOf(hsv[0]) }
    var sat by remember { mutableStateOf(hsv[1]) }
    var value by remember { mutableStateOf(hsv[2].coerceAtLeast(0.35f)) }

    fun applyCustom() {
        val c = Color.hsv(hue, sat, value)
        Prefs.accentCustom = c.toArgb().toLong() and 0xFFFFFFFFL
        Prefs.accentColor = -1
        custom = true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Theme studio".t) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text("Accent".t, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in 0..4) AccSwatch(i)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in 5..8) AccSwatch(i)
                    CustomSwatch(custom, customNow) { custom = true; Prefs.accentColor = -1 }
                }
                if (custom) {
                    Spacer(Modifier.height(14.dp))
                    Text("Hue · ${Math.round(hue)}°", style = MaterialTheme.typography.bodySmall)
                    Slider(value = hue, onValueChange = { hue = it; applyCustom() }, valueRange = 0f..360f)
                    Text("Saturation · ${Math.round(sat * 100)}%", style = MaterialTheme.typography.bodySmall)
                    Slider(value = sat, onValueChange = { sat = it; applyCustom() }, valueRange = 0f..1f)
                    Text("Brightness · ${Math.round(value * 100)}%", style = MaterialTheme.typography.bodySmall)
                    Slider(value = value, onValueChange = { value = it; applyCustom() }, valueRange = 0.2f..1f)
                }
                Spacer(Modifier.height(16.dp))
                Text("Corner roundness · ${Math.round(Prefs.cornerScale * 100)}%", style = MaterialTheme.typography.titleSmall)
                Slider(
                    value = Prefs.cornerScale,
                    onValueChange = { Prefs.cornerScale = (Math.round(it * 20) / 20f).coerceIn(0.4f, 1.6f) },
                    valueRange = 0.4f..1.6f,
                )
                Text("Bar opacity · ${Math.round(Prefs.barOpacity * 100)}%", style = MaterialTheme.typography.titleSmall)
                Slider(
                    value = Prefs.barOpacity,
                    onValueChange = { Prefs.barOpacity = (Math.round(it * 20) / 20f).coerceIn(0.45f, 1f) },
                    valueRange = 0.45f..1f,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done".t) } },
        dismissButton = {
            TextButton(onClick = {
                Prefs.accentColor = 0; Prefs.accentCustom = 0L; Prefs.cornerScale = 1f; Prefs.barOpacity = 1f
                custom = false
            }) { Text("Reset".t) }
        },
    )
}

@Composable
private fun CustomSwatch(selected: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) MIcon(Sym.Check, "Custom accent selected", Modifier.size(20.dp), tint = Color.White)
        else Text("＋".t, style = MaterialTheme.typography.titleMedium, color = Color.White)
    }
}

@Composable
private fun AccSwatch(index: Int) {
    val selected = Prefs.accentColor == index
    val color = if (index == 0) MaterialTheme.colorScheme.primary else arkAccent(index) ?: MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(color).clickable { Prefs.accentColor = index },
        contentAlignment = Alignment.Center,
    ) {
        if (index == 0) Text("A".t, style = MaterialTheme.typography.titleMedium, color = Color.White)
        else if (selected) MIcon(Sym.Check, "Selected accent", Modifier.size(20.dp), tint = Color.White)
    }
}

/** Decoded profile pictures, keyed by file and version, so a changed picture never leaves the old one on screen. */
private val avatarCache = HashMap<String, ImageBitmap>()

/**
 * A profile's picture: its photo if it has one, otherwise its symbol, otherwise the first letter of its name.
 * [fileId] lets the profile editor preview a picture that is still waiting under its temporary id.
 */
@Composable
internal fun ProfileAvatar(profile: dev.latch.browser.data.BrowserProfile, size: Dp, fileId: String = profile.id) {
    val cs = MaterialTheme.colorScheme
    val cacheKey = "$fileId@${profile.photo}"
    val img = if (profile.photo == 0L) null else {
        val loaded = remember(cacheKey) { mutableStateOf(avatarCache[cacheKey]) }
        LaunchedEffect(cacheKey) {
            if (loaded.value == null) loaded.value = withContext(Dispatchers.IO) {
                val f = Prefs.profilePhotoFile(fileId)
                if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path)?.asImageBitmap() else null
            }?.also { avatarCache[cacheKey] = it }
        }
        loaded.value
    }
    img?.let {
        Image(it, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
        return
    }
    val tint = profile.color.takeIf { it != 0L }?.let { Color(it.toInt()) }
    val background = tint ?: cs.primaryContainer
    val onColor = if (tint != null && tint.luminance() > 0.5f) Color.Black else if (tint != null) Color.White else cs.onPrimaryContainer
    Box(
        Modifier.size(size).clip(CircleShape).background(background),
        contentAlignment = Alignment.Center,
    ) {
        if (profile.symbol.isBlank()) {
            Text(
                profile.name.trim().firstOrNull()?.uppercase() ?: "",
                style = MaterialTheme.typography.titleMedium,
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.SemiBold,
                color = onColor,
            )
        } else {
            // A symbol (usually an emoji) fills about half of the avatar, whatever size it is drawn at.
            Text(
                profile.symbol,
                maxLines = 1,
                softWrap = false,
                fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { (size * 0.5f).toSp() },
                color = onColor,
            )
        }
    }
}

@Composable
private fun ProfileCustomSwatch(selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(CircleShape)
            .background(Brush.sweepGradient(listOf(Color(0xFFE57373), Color(0xFFFFD54F), Color(0xFF81C784), Color(0xFF4FC3F7), Color(0xFFBA68C8), Color(0xFFE57373))))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) MIcon(Sym.Check, "Custom colour selected", Modifier.size(18.dp), tint = Color.White)
        else Text("＋".t, style = MaterialTheme.typography.titleSmall, color = Color.White)
    }
}

@Composable
private fun ProfileSwatch(color: Long, selected: Long, onPick: (Long) -> Unit) {
    Box(
        Modifier.size(32.dp).clip(CircleShape).background(Color(color.toInt())).clickable { onPick(color) },
        contentAlignment = Alignment.Center,
    ) {
        if (selected == color) MIcon(Sym.Check, "Selected icon colour", Modifier.size(18.dp), tint = Color.White)
    }
}

/** Turning fire mode on: say plainly what will be lost, and let the user keep the sites they're signed in to. */
@Composable
private fun FireOnDialog(onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val open = remember {
        Browser.tabs.filter { it.profileId == Prefs.activeProfileId && !it.private }.map { dev.latch.browser.browser.Fire.siteOf(it.url) }
            .filter { it.isNotBlank() && it !in Prefs.fireproof }.distinct()
    }
    val keep = remember { mutableStateListOf<String>() }
    AlertDialog(
        onDismissRequest = onDone,
        icon = { MIcon("*" + Sym.Fire, null, tint = cs.error) },
        title = { Text("Forget everything when closed?".t) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text(
                    "Every time Latch closes and starts again, it erases your tabs, history, cookies, site data and " +
                        "permissions. You'll be signed out of every site that isn't fireproofed.",
                )
                Spacer(Modifier.height(10.dp))
                Text("That includes everything you have open and saved right now, the next time Latch closes. It can't be undone.".t,
                    color = cs.error, style = MaterialTheme.typography.bodyMedium,
                )
                if (open.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text("Keep signed in to:".t, style = MaterialTheme.typography.titleSmall)
                    open.forEach { site ->
                        Row(
                            Modifier.fillMaxWidth().clip(CircleShape).toggleable(site in keep, role = androidx.compose.ui.semantics.Role.Checkbox) { if (it) keep.add(site) else keep.remove(site) }.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { Checkbox(site in keep, null); Spacer(Modifier.width(8.dp)); Text(site) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                keep.forEach { Prefs.setFireproof(it, true) }
                Prefs.forget = true
                Browser.saveNow()
                Browser.host?.snack("Latch will forget everything when it closes")
                onDone()
            }) { Text("Turn on".t, color = cs.error) }
        },
        dismissButton = { TextButton(onDone) { Text("Cancel".t) } },
    )
}

/** The fireproofed sites, each removable (with a warning that it'll be signed out). */
@Composable
private fun FireproofDialog(onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var removing by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDone,
        icon = { MIcon("*" + Sym.Fire, null, tint = cs.primary) },
        title = { Text("Fireproofed sites".t) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text("These keep their cookies and sign-ins when Latch forgets everything else. Fireproof a site from its site info (the icon left of the address), or when Latch asks after you sign in.".t,
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                if (Prefs.fireproof.isEmpty()) Text("No sites yet.".t)
                Prefs.fireproof.toList().forEach { site ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(site, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        IconButton({ removing = site }) { MIcon(Sym.Close, "Remove $site") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDone) { Text("Done".t) } },
    )
    removing?.let { site ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Stop fireproofing $site?") },
            text = { Text("You'll be signed out of $site, and its data erased, the next time Latch closes.") },
            confirmButton = { TextButton({ Prefs.setFireproof(site, false); removing = null }) { Text("Remove".t, color = cs.error) } },
            dismissButton = { TextButton({ removing = null }) { Text("Keep".t) } },
        )
    }
}

@Composable
private fun ClearDataDialog(onDone: () -> Unit) {
    val labels = listOf("Browsing history", "Cookies & site data", "Cached images and files", "Site permissions", "Download list", "Open tabs")
    val checked = remember { mutableStateListOf(true, true, true, false, false, false) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Clear browsing data".t) },
        text = {
            Column {
                labels.forEachIndexed { i, l ->
                    Row(Modifier.fillMaxWidth().clip(CircleShape).toggleable(checked[i], role = androidx.compose.ui.semantics.Role.Checkbox) { checked[i] = it }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked[i], null); Spacer(Modifier.width(8.dp)); Text(l)
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                if (checked[0]) { HistoryStore.clear(); Browser.forgetClosed() }
                if (checked[2]) dev.latch.browser.net.Net.clearDisk()
                var flags = 0L
                if (checked[1]) flags = flags or StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.DOM_STORAGES or StorageController.ClearFlags.AUTH_SESSIONS
                if (checked[2]) flags = flags or StorageController.ClearFlags.ALL_CACHES
                if (checked[3]) {
                    flags = flags or StorageController.ClearFlags.PERMISSIONS
                    // Gecko's store is cleared asynchronously; drop Latch's own caches and camera/mic
                    // choices right away so the next request asks again instead of reusing them.
                    Browser.clearPermissionAnswers()
                    Prefs.clearMediaPerms()
                }
                if (flags != 0L) Engine.runtime.storageController.clearData(flags)
                if (checked[4]) Downloads.clear()
                if (checked[5]) { Browser.closeAll(false, undoable = false); Browser.closeAll(true, undoable = false); Browser.forgetClosed() }
                Browser.host?.snack("Browsing data cleared")
                onDone()
            }) { Text("Clear".t) }
        },
        dismissButton = { TextButton(onDone) { Text("Cancel".t) } },
    )
}

@Composable
internal fun SettingBlock(title: String, index: Int, count: Int, content: @Composable () -> Unit) {
    Surface(shape = segmentShape(index, count), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Text(title.t, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
internal fun ChoiceGroup(title: String, options: List<String>, selected: Int, enabled: Boolean = true, index: Int, count: Int, onSelect: (Int) -> Unit) {
    SettingBlock(title, index, count) {
        Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            options.forEachIndexed { i, o ->
                ToggleButton(
                    checked = i == selected, onCheckedChange = { onSelect(i) }, enabled = enabled,
                    shapes = when (i) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(o.t, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
internal fun ClickRow(title: String, subtitle: String?, index: Int, count: Int, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = segmentShape(index, count), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(title.t, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle.t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TextRow(title: String, value: String, hint: String, index: Int, count: Int, onChange: (String) -> Unit) {
    var v by remember { mutableStateOf(value) }
    SettingBlock(title, index, count) {
        OutlinedTextField(
            v, { v = it }, placeholder = { Text(hint.t, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, shape = RoundedCornerShape(latchCorner(16.dp)),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onChange(v.trim()) }),
            trailingIcon = { if (v.trim() != value) TextButton({ onChange(v.trim()) }) { Text("Save".t) } },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ======================================================================= History

@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    val v = HistoryStore.version.intValue
    LaunchedEffect(query, v, Prefs.activeProfileId) {
        items = withContext(Dispatchers.IO) { if (query.isBlank()) HistoryStore.recent(500) else HistoryStore.search(query, 300) }
    }
    var confirm by remember { mutableStateOf(false) }
    FullScreen("History", onBack, actions = { IconButton(onClick = { confirm = true }) { MIcon(Sym.DeleteSweep, "Clear history") } }) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp), modifier = Modifier.navigationBarsPadding()) {
            item {
                OutlinedTextField(
                    query, { query = it }, placeholder = { Text("Search history".t) }, singleLine = true, shape = CircleShape,
                    leadingIcon = { MIcon(Sym.Search, null) }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            // Tabs you closed, newest first: tap one and it comes back with its back/forward history.
            val shut = Browser.closed.filter { it.profileId == Prefs.activeProfileId }.take(8)
            if (query.isBlank() && shut.isNotEmpty()) {
                item(key = "closed") { SectionLabel("Recently closed tabs") }
                itemsIndexed(shut, key = { _, c -> "c${c.id}" }) { i, c ->
                    val host = android.net.Uri.parse(c.url).host?.removePrefix("www.") ?: ""
                    Surface(onClick = { Browser.reopen(c); onBack() }, shape = segmentShape(i, shut.size), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                        Row(Modifier.heightIn(min = 72.dp).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Favicon(Net.faviconFor(host), host, 40.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.title.ifBlank { host }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(c.url, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            MIcon(Sym.History, "Reopen", tint = cs.onSurfaceVariant)
                        }
                    }
                }
            }
            val groups = items.groupBy { Instant.ofEpochMilli(it.lastVisit).atZone(ZoneId.systemDefault()).toLocalDate() }
            groups.forEach { (day, list) ->
                item(key = "d$day") {
                    SectionLabel(
                        when (day) {
                            LocalDate.now() -> "Today"; LocalDate.now().minusDays(1) -> "Yesterday"
                            else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date.from(day.atStartOfDay(ZoneId.systemDefault()).toInstant()))
                        }
                    )
                }
                itemsIndexed(list, key = { _, h -> h.url }) { i, h ->
                    val host = android.net.Uri.parse(h.url).host?.removePrefix("www.") ?: ""
                    Surface(onClick = { Browser.newTab(h.url); onBack() }, shape = segmentShape(i, list.size), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                        Row(Modifier.heightIn(min = 72.dp).padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Favicon(Net.faviconFor(host), host, 40.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(h.title.ifBlank { host }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(h.url, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { HistoryStore.delete(h.url) }) { MIcon(Sym.Delete, "Delete", tint = cs.onSurfaceVariant) }
                        }
                    }
                }
            }
            if (items.isEmpty()) item { Text("Nothing here yet.".t, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Clear all history?".t) },
        confirmButton = { TextButton({ HistoryStore.clear(); confirm = false }) { Text("Clear".t) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel".t) } },
    )
}

// ======================================================================= Downloads

@Composable
fun DownloadsScreen(activity: MainActivity, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val list = Downloads.all()
    val active = Downloads.active.values.sortedBy { it.startedAt }
    val failed = Downloads.failed.toList()
    FullScreen("Downloads", onBack, actions = { IconButton(onClick = { activity.openDownloadsFolder() }) { MIcon(Sym.FolderOpen, "Open folder") } }) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp), modifier = Modifier.navigationBarsPadding()) {
            if (active.isNotEmpty()) {
                item { SectionLabel("In progress") }
                items(active, key = { "a" + it.id }) { task -> DownloadTaskCard(activity, task, Modifier.animateItem()) }
            }
            if (failed.isNotEmpty()) {
                item { SectionLabel("Failed") }
                items(failed, key = { "f" + it.id }) { task -> FailedDownloadCard(activity, task, Modifier.animateItem()) }
            }
            if (list.isNotEmpty()) item { SectionLabel("Files") }
            itemsIndexed(list, key = { _, d -> d.id }) { i, d ->
                Surface(
                    onClick = { Downloads.open(activity, d) }, shape = segmentShape(i, list.size), color = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp).animateItem(),
                ) {
                    Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(MaterialShapes.Cookie6Sided.toShape()).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                            MIcon(Sym.Description, null, tint = cs.onSecondaryContainer)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${Downloads.formatBytes(activity, d.size)} · ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(d.time))}",
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { Downloads.remove(activity, d, deleteFile = true) }) { MIcon(Sym.Delete, "Delete", tint = cs.onSurfaceVariant) }
                    }
                }
            }
            if (list.isEmpty() && active.isEmpty() && failed.isEmpty()) item {
                Text("Downloads you start in Latch show up here. Files are saved to your phone's Downloads folder.".t, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(activity: MainActivity, task: Downloads.Task, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val host = remember(task.source) { runCatching { android.net.Uri.parse(task.source).host }.getOrNull()?.removePrefix("www.") ?: "" }
    Surface(shape = RoundedCornerShape(latchCorner(28.dp)), color = cs.surfaceContainerHigh, modifier = modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Column(Modifier.padding(18.dp)) {
            val isPaused = task.state == Downloads.State.PAUSED
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(MaterialShapes.Cookie6Sided.toShape()).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                    MIcon(if (isPaused) Sym.Refresh else Sym.Download, null, tint = cs.onSecondaryContainer)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (host.isNotBlank()) Text(host, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(10.dp))
            val pct = task.percent
            if (pct == null) {
                LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LinearWavyProgressIndicator(
                    progress = { pct / 100f },
                    modifier = Modifier.fillMaxWidth().semantics { progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(pct / 100f, 0f..1f) },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text((if (isPaused) "Paused · " else "") + Downloads.progressText(activity, task), style = MaterialTheme.typography.bodySmall)
            val speed = if (isPaused) "" else Downloads.speedText(activity, task)
            if (speed.isNotBlank()) Text(speed, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            if (isPaused && task.error != null) {
                Text(task.error, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { if (isPaused) Downloads.resume(activity, task.id) else Downloads.pause(activity, task.id) }) {
                    Text(if (isPaused) "Resume" else "Pause")
                }
                TextButton(onClick = { Downloads.cancel(activity, task.id) }) { Text("Cancel".t) }
            }
        }
    }
}

@Composable
private fun FailedDownloadCard(activity: MainActivity, task: Downloads.Task, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(latchCorner(28.dp)), color = cs.surfaceContainerHigh, modifier = modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Column(Modifier.padding(start = 18.dp, end = 10.dp, top = 18.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(MaterialShapes.Cookie6Sided.toShape()).background(cs.errorContainer), contentAlignment = Alignment.Center) {
                    MIcon(Sym.Close, null, tint = cs.onErrorContainer)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(task.error ?: "Download failed", style = MaterialTheme.typography.bodySmall, color = cs.error)
                    if (task.outUri != null || task.filePath != null) {
                        Text("Partial file kept · Retry continues it".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (task.canRetry) TextButton(onClick = { Downloads.retry(activity, task.id, task.source) }) { Text("Retry".t) }
                TextButton(onClick = { Downloads.dismissFailed(activity, task.id) }) { Text("Remove".t) }
            }
        }
    }
}

// ---------------------------------------------------------------------------- AI providers

@Composable
fun AiProvidersScreen(onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var custom by remember { mutableStateOf(Prefs.aiCustomEnabled) }
    var providerId by remember { mutableStateOf(Prefs.aiProvider) }
    var providerMenu by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(Prefs.aiModel) }
    var base by remember { mutableStateOf(Prefs.aiBaseUrl) }
    var key by remember { mutableStateOf(Prefs.aiApiKey) }
    val providers = AiSummary.providers
    val selected = providers.indexOfFirst { it.id == providerId }.coerceAtLeast(0)

    FullScreen("AI providers", onBack) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp), modifier = Modifier.navigationBarsPadding()) {
            item {
                Text("Summarize and Browse for me use Pollinations for free by default. Turn on a custom provider to send page text and questions to OpenAI, Google Gemini, Anthropic, OpenRouter, or any OpenAI-compatible endpoint.".t,
                    color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp),
                )
            }
            item {
                ToggleRow("Use custom provider", custom, 0, 1,
                    "Off: Pollinations (free, no account). On: your API key is sent only to the provider you choose below.",
                ) { on -> custom = on; Prefs.aiCustomEnabled = on }
            }

            if (!custom) {
                item {
                    SettingBlock("Pollinations", 0, 1) {
                        Text("Free and open source. No key, no account. It can be rate-limited at busy times.".t,
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        )
                    }
                }
            } else {
                item { SectionLabel("Provider") }
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Surface(
                            onClick = { providerMenu = true },
                            shape = RoundedCornerShape(latchCorner(20.dp)),
                            color = cs.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Where requests go".t, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                                    Spacer(Modifier.height(3.dp))
                                    Text(providers[selected].name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                MIcon(Sym.KeyboardArrowDown, "Choose provider", tint = cs.onSurfaceVariant)
                            }
                        }
                        DropdownMenu(
                            expanded = providerMenu,
                            onDismissRequest = { providerMenu = false },
                        ) {
                            providers.forEach { next ->
                                DropdownMenuItem(
                                    text = { Text(next.name) },
                                    onClick = {
                                        val previousDefault = AiSummary.defaultModel(providerId)
                                        if (model.isBlank() || model == previousDefault) model = next.defaultModel
                                        providerId = next.id
                                        providerMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
                item {
                    val p = AiSummary.provider(providerId)
                    Text(
                        when (p.id) {
                            "openai" -> "API key from platform.openai.com"
                            "google" -> "API key from Google AI Studio"
                            "anthropic" -> "API key from console.anthropic.com"
                            "openrouter" -> "API key from openrouter.ai"
                            else -> "Use a full OpenAI-compatible /chat/completions URL"
                        },
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp),
                    )
                }
                item {
                    OutlinedTextField(
                        value = key,
                        onValueChange = { key = it.trim() },
                        label = { Text("API key".t) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
                item {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it.trim() },
                        label = { Text("Model".t) },
                        placeholder = { Text(AiSummary.defaultModel(providerId).ifBlank { "model name" }) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
                if (providerId == "custom") {
                    item {
                        OutlinedTextField(
                            value = base,
                            onValueChange = { base = it.trim() },
                            label = { Text("Endpoint".t) },
                            placeholder = { Text("https://example.com/v1/chat/completions".t) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                    }
                }
                item {
                    FilledTonalButton(
                        onClick = {
                            Prefs.aiProvider = providerId
                            Prefs.aiModel = model.trim()
                            Prefs.aiBaseUrl = base.trim()
                            Prefs.aiApiKey = key.trim()
                            Browser.host?.snack("AI provider saved")
                        },
                        modifier = Modifier.padding(top = 12.dp),
                    ) { Text("Save".t) }
                }
                item {
                    Text("The key is stored on this phone in Latch's settings and is only sent to the provider you selected. Requests go directly from your device; Latch has no proxy.".t,
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 14.dp, start = 8.dp, end = 8.dp),
                    )
                }
            }
        }
    }
}

// ======================================================================= Add-ons

private data class Featured(val name: String, val desc: String, val xpi: String)

private val featured = listOf(
    Featured("uBlock Origin", "Efficient, open-source ad & tracker blocker", "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"),
    Featured("Dark Reader", "Dark mode for every website", "https://addons.mozilla.org/firefox/downloads/latest/darkreader/latest.xpi"),
    Featured("SponsorBlock", "Skip sponsor segments on YouTube", "https://addons.mozilla.org/firefox/downloads/latest/sponsorblock/latest.xpi"),
    Featured("Bitwarden", "Open-source password manager", "https://addons.mozilla.org/firefox/downloads/latest/bitwarden-password-manager/latest.xpi"),
    Featured("Privacy Badger", "Learns to block invisible trackers", "https://addons.mozilla.org/firefox/downloads/latest/privacy-badger17/latest.xpi"),
)

@Composable
fun ExtensionsScreen(onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<dev.latch.browser.browser.Addons.Info>>(emptyList()) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf<dev.latch.browser.browser.Addons.Info?>(null) }
    var installedDetails by remember { mutableStateOf<org.mozilla.geckoview.WebExtension?>(null) }
    var updates by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var checking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }

    fun snack(msg: String) = Browser.host?.snack(msg)

    fun install(info: dev.latch.browser.browser.Addons.Info) {
        val xpi = info.xpiUrl ?: return
        busy = info.slug
        Engine.install(xpi) { err ->
            busy = null
            if (err == null) { snack("${info.name} installed"); Engine.refreshExtensions() }
            else snack("Couldn't install ${info.name}: ${err.message ?: "unknown error"}")
        }
    }

    fun checkUpdates() {
        if (checking) return
        checking = true
        scope.launch {
            val found = LinkedHashMap<String, String>()
            for (ext in Engine.extensions.toList()) {
                val info = runCatching { dev.latch.browser.browser.Addons.latestFor(ext) }.getOrNull() ?: continue
                if (dev.latch.browser.browser.Addons.isNewer(info.version, ext.metaData.version)) found[ext.id] = info.version
            }
            updates = found
            checking = false
        }
    }

    LaunchedEffect(Unit) {
        Engine.refreshExtensions()
        kotlinx.coroutines.delay(500)
        checkUpdates()
    }

    // Search only after a short pause, so typing doesn't fire one request per key.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { results = emptyList(); searchError = null; searching = false; return@LaunchedEffect }
        searching = true
        searchError = null
        kotlinx.coroutines.delay(350)
        runCatching { dev.latch.browser.browser.Addons.search(q) }
            .onSuccess { if (query.trim() == q) results = it }
            .onFailure { if (query.trim() == q) searchError = it.message ?: "Couldn't reach addons.mozilla.org" }
        if (query.trim() == q) searching = false
    }

    FullScreen("Add-ons", onBack) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp), modifier = Modifier.navigationBarsPadding()) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search addons.mozilla.org".t) },
                    singleLine = true,
                    leadingIcon = { MIcon(Sym.Search, null) },
                    trailingIcon = {
                        if (query.isNotBlank()) IconButton(onClick = { query = "" }) { MIcon(Sym.Close, "Clear") }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (query.trim().length >= 2) {
                            searching = true
                            scope.launch {
                                runCatching { dev.latch.browser.browser.Addons.search(query.trim()) }
                                    .onSuccess { results = it; searchError = null }
                                    .onFailure { searchError = it.message ?: "Couldn't reach addons.mozilla.org" }
                                searching = false
                            }
                        }
                    }),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                )
            }

            if (query.trim().length >= 2) {
                if (searching) item { LoadingIndicator(Modifier.fillMaxWidth().padding(32.dp)) }
                searchError?.let { err -> item { Text(err, color = cs.error, modifier = Modifier.padding(8.dp)) } }
                if (!searching && searchError == null && results.isEmpty()) {
                    item { Text("No add-ons found for “${query.trim()}”.", color = cs.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
                }
                item { SectionLabel("From addons.mozilla.org") }
                itemsIndexed(results, key = { _, r -> r.slug }) { i, r ->
                    AmoResultRow(r, last = i == results.lastIndex, busy = busy == r.slug, installed = Engine.extensions.any { it.metaData.name.equals(r.name, true) }) {
                        details = r
                    }
                }
            } else {
                item {
                    Text("Latch runs real Firefox add-ons. Search addons.mozilla.org above, install from the list, or open the site and tap “Add to Firefox”.".t,
                        color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                if (Engine.extensions.isNotEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel("Installed", Modifier.weight(1f))
                            TextButton(onClick = { checkUpdates() }, enabled = !checking) {
                                Text(if (checking) "Checking…" else "Check for updates")
                            }
                        }
                    }
                    itemsIndexed(Engine.extensions, key = { _, e -> e.id }) { i, e ->
                        val md = e.metaData
                        val update = updates[e.id]
                        Surface(shape = segmentShape(i, Engine.extensions.size), color = cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                            Column(Modifier.padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    AddonIcon(md.icon, 28.dp)
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f).clickable { installedDetails = e }) {
                                        Text(md.name ?: e.id, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            buildString {
                                                append("v${md.version}")
                                                if (md.allowedInPrivateBrowsing) append(" · private")
                                                if (update != null) append(" · update $update")
                                            },
                                            style = MaterialTheme.typography.bodySmall, color = if (update != null) cs.primary else cs.onSurfaceVariant,
                                        )
                                    }
                                    if (update != null) FilledTonalButton(
                                        enabled = busy == null,
                                        onClick = {
                                            busy = e.id
                                            Engine.updateExtension(e) { err ->
                                                busy = null
                                                if (err == null) {
                                                    updates = updates - e.id
                                                    snack("${md.name ?: "Add-on"} updated")
                                                    Engine.refreshExtensions()
                                                } else snack("Couldn't update: ${err.message ?: "unknown error"}")
                                            }
                                        },
                                    ) { Text(if (busy == e.id) "…" else "Update") }
                                    Switch(checked = md.enabled, onCheckedChange = { on ->
                                        Engine.setExtensionEnabled(e, on) { Engine.refreshExtensions() }
                                    })
                                    IconButton(onClick = { installedDetails = e }) { MIcon(Sym.Settings, "Details") }
                                }
                            }
                        }
                    }
                }
                item { SectionLabel("Recommended") }
                itemsIndexed(featured) { i, f ->
                    val installed = Engine.extensions.any { it.metaData.name.equals(f.name, true) }
                    Surface(shape = segmentShape(i, featured.size), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.titleMedium)
                                Text(f.desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(10.dp))
                            FilledTonalButton(enabled = !installed && busy == null, onClick = {
                                busy = f.name
                                Engine.install(f.xpi) { err ->
                                    busy = null
                                    snack(if (err == null) "${f.name} installed" else "Couldn't install ${f.name}: ${err.message}")
                                }
                            }) { Text(if (installed) "Added" else if (busy == f.name) "…" else "Add") }
                        }
                    }
                }
                item {
                    FilledTonalButton(onClick = { Browser.newTab("https://addons.mozilla.org/android/"); onBack() }, modifier = Modifier.padding(top = 16.dp)) {
                        Text("Browse all add-ons".t)
                    }
                }
            }
        }
    }

    // Detail sheet for a result from AMO.
    details?.let { info ->
        AlertDialog(
            onDismissRequest = { details = null },
            title = { Text(info.name) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    if (info.author.isNotBlank()) Text("by ${info.author}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    if (info.summary.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(info.summary, style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Version ${info.version}" + if (info.users > 0) " · ${compactCount(info.users)} users" else "", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    if (info.rating > 0) Text("★ %.1f (%d reviews)".format(info.rating, info.ratingCount), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    Text("Permissions".t, style = MaterialTheme.typography.titleSmall)
                    val perms = (info.permissions + info.origins).distinct()
                    if (perms.isEmpty()) Text("No special permissions listed.".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    perms.forEach { p ->
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                            MIcon(Sym.Shield, null, Modifier.size(16.dp), tint = cs.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(dev.latch.browser.browser.Addons.permissionLabel(p), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (info.optionalPermissions.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Optional: " + info.optionalPermissions.joinToString { dev.latch.browser.browser.Addons.permissionLabel(it) }, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Installed add-ons can read and change what their permissions allow. Only install add-ons you trust.".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            },
            confirmButton = {
                val installed = Engine.extensions.any { it.metaData.name.equals(info.name, true) }
                TextButton(
                    enabled = info.xpiUrl != null && !installed && busy == null,
                    onClick = { details = null; install(info) },
                ) { Text(if (installed) "Installed" else "Add") }
            },
            dismissButton = { TextButton(onClick = { details = null }) { Text("Close".t) } },
        )
    }

    // Detail sheet for an installed add-on: permissions and the private-tabs allowance.
    installedDetails?.let { ext ->
        val md = ext.metaData
        AlertDialog(
            onDismissRequest = { installedDetails = null },
            icon = { AddonIcon(md.icon, 32.dp) },
            title = { Text(md.name ?: ext.id) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("Version ${md.version}" + if (!md.creatorName.isNullOrBlank()) " · by ${md.creatorName}" else "", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    md.description?.takeIf { it.isNotBlank() }?.let { desc ->
                        Spacer(Modifier.height(8.dp))
                        Text(desc, style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Permissions".t, style = MaterialTheme.typography.titleSmall)
                    val perms = (md.requiredPermissions.toList() + md.requiredOrigins.toList()).distinct()
                    if (perms.isEmpty()) Text("No special permissions.".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    perms.forEach { p ->
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                            MIcon(Sym.Shield, null, Modifier.size(16.dp), tint = cs.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(dev.latch.browser.browser.Addons.permissionLabel(p), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Allow in private tabs".t, style = MaterialTheme.typography.titleSmall)
                            Text("Off keeps this add-on out of private tabs and their pages.".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Switch(checked = md.allowedInPrivateBrowsing, onCheckedChange = { on ->
                            Engine.setAllowedInPrivate(ext, on) { Engine.refreshExtensions() }
                        })
                    }
                    val shown = ext.id !in Prefs.menuHidden.split(',')
                    Row(
                        Modifier.fillMaxWidth().clip(CircleShape).toggleable(shown) { on ->
                            val ids = Prefs.menuHidden.split(',').filter { it.isNotBlank() && it != ext.id }
                            Prefs.menuHidden = (if (on) ids else ids + ext.id).joinToString(",")
                        }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { Text("Show in menu".t, Modifier.weight(1f)); Switch(shown, null) }
                    if (updates[ext.id] != null) {
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(onClick = {
                            installedDetails = null
                            busy = ext.id
                            Engine.updateExtension(ext) { err ->
                                busy = null
                                if (err == null) { updates = updates - ext.id; snack("${md.name ?: "Add-on"} updated"); Engine.refreshExtensions() }
                                else snack("Couldn't update: ${err.message ?: "unknown error"}")
                            }
                        }) { Text("Update to ${updates[ext.id]}") }
                    }
                }
            },
            confirmButton = {
                Row {
                    // The add-on's own panel: what its toolbar button opens in a desktop browser.
                    dev.latch.browser.browser.AddonActions.buttonOf(ext, Browser.current)?.takeIf { it.action.enabled != false }?.let { b ->
                        TextButton(onClick = { installedDetails = null; onBack(); b.run() }) { Text("Open".t) }
                    }
                    if (md.optionsPageUrl != null) TextButton(onClick = { Browser.newTab(md.optionsPageUrl); installedDetails = null; onBack() }) { Text("Options".t) }
                    TextButton(onClick = {
                        Engine.uninstallExtension(ext) { Engine.refreshExtensions() }
                        installedDetails = null
                    }) { Text("Remove".t) }
                }
            },
            dismissButton = { TextButton(onClick = { installedDetails = null }) { Text("Close".t) } },
        )
    }
}

@Composable
private fun AmoResultRow(
    r: dev.latch.browser.browser.Addons.Info,
    last: Boolean,
    busy: Boolean,
    installed: Boolean,
    onOpen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = segmentShape(if (last) 1 else 0, 1), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        Row(Modifier.clickable(onClick = onOpen).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(cs.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(r.name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = cs.onPrimaryContainer)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    r.summary.ifBlank { "Firefox add-on" },
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val meta = buildString {
                    if (r.users > 0) append("${compactCount(r.users)} users")
                    if (r.rating > 0) { if (isNotEmpty()) append(" · "); append("★ %.1f".format(r.rating)) }
                }
                if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            if (installed) Text("Added".t, style = MaterialTheme.typography.labelMedium, color = cs.primary)
            else if (busy) LoadingIndicator(Modifier.size(28.dp))
            else MIcon(Sym.OpenInNew, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
        }
    }
}

private fun compactCount(n: Int): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 1_000 -> "%.0fK".format(n / 1_000.0)
    else -> n.toString()
}

// ---------------------------------------------------------------------------- Firefox Sync

private fun syncAgo(ms: Long): String {
    if (ms <= 0L) return "never synced"
    val d = System.currentTimeMillis() - ms
    return when {
        d < 60_000 -> "synced just now"
        d < 3_600_000 -> "synced ${d / 60_000} min ago"
        d < 86_400_000 -> "synced ${d / 3_600_000} h ago"
        else -> "synced ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))}"
    }
}

@Composable
fun SyncScreen(activity: MainActivity, onBack: () -> Unit, onClose: () -> Unit, onOpenTabs: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { FirefoxSync.init(ctx) }
    val cs = MaterialTheme.colorScheme
    var signOut by remember { mutableStateOf(false) }

    FullScreen("Firefox Sync", onBack) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item {
                Surface(shape = RoundedCornerShape(latchCorner(28.dp)), color = cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            if (FirefoxSync.signedIn) "Connected to Mozilla" else "Sync with Firefox or Zen",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when {
                                !FirefoxSync.available -> "This build has no Mozilla OAuth client, so Sync is hidden."
                                FirefoxSync.signedIn -> "${FirefoxSync.email.ifBlank { Prefs.syncEmail }} · ${syncAgo(FirefoxSync.lastSync)}"
                                else -> "Use the Mozilla account from your other Firefox devices."
                            },
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        )
                        if (FirefoxSync.syncing) {
                            Spacer(Modifier.height(10.dp))
                            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        FirefoxSync.lastError?.let {
                            Spacer(Modifier.height(10.dp))
                            Text(it, style = MaterialTheme.typography.bodySmall, color = cs.error)
                        }
                    }
                }
            }

            if (!FirefoxSync.available) return@LazyColumn

            if (!FirefoxSync.signedIn) {
                item { Spacer(Modifier.height(12.dp)) }
                item {
                    Text("Sync uses Firefox's encrypted service. Sign-in opens accounts.firefox.com.".t,
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                item { Spacer(Modifier.height(8.dp)) }
                item {
                    FilledTonalButton(
                        onClick = { FirefoxSync.signIn(); onClose() },
                        enabled = !FirefoxSync.syncing,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Sign in with Mozilla".t) }
                }
            } else {
                item { Spacer(Modifier.height(12.dp)) }
                item {
                    FilledTonalButton(
                        onClick = { FirefoxSync.syncNow() },
                        enabled = !FirefoxSync.syncing,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (FirefoxSync.syncing) "Syncing…" else "Sync now") }
                }
                item { Spacer(Modifier.height(6.dp)) }
                item {
                    TextButton(onClick = { onOpenTabs() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Tabs from your other devices".t)
                    }
                }

                item { SectionLabel("What syncs") }
                val enabled = Prefs.syncEngines.split(',').filter { it.isNotBlank() }.toSet()
                fun setEngine(engine: String, on: Boolean) {
                    val next = enabled.toMutableSet()
                    if (on) next += engine else next -= engine
                    Prefs.syncEngines = listOf("tabs", "bookmarks", "passwords")
                        .filter { it in next }.joinToString(",")
                }
                item { ToggleRow("Open tabs", "tabs" in enabled, 0, 3, "Sleeping tabs are shared as inactive") { setEngine("tabs", it) } }
                item { ToggleRow("Pins", "bookmarks" in enabled, 1, 3, "Stored as the “Latch Pins” bookmark folder in Firefox and Zen") { setEngine("bookmarks", it) } }
                item { ToggleRow("Passwords", "passwords" in enabled, 2, 3, "The same encrypted password store Firefox uses") { setEngine("passwords", it) } }

                item { Spacer(Modifier.height(16.dp)) }
                item { TextButton(onClick = { signOut = true }, modifier = Modifier.fillMaxWidth()) { Text("Sign out".t, color = cs.error) } }
            }

            item { Spacer(Modifier.height(20.dp)) }
            item {
                Text("Private tabs and Fire-mode data stay on this phone.".t,
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }

    if (signOut) AlertDialog(
        onDismissRequest = { signOut = false },
        title = { Text("Sign out of Firefox Sync?".t) },
        text = { Text("Latch disconnects from your Mozilla account. Local tabs, pins and passwords stay on this phone.".t) },
        confirmButton = {
            TextButton(onClick = { signOut = false; FirefoxSync.signOut() }) { Text("Sign out".t) }
        },
        dismissButton = { TextButton(onClick = { signOut = false }) { Text("Cancel".t) } },
    )
}

@Composable
fun SyncedTabsScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    LaunchedEffect(Unit) { FirefoxSync.loadDevices() }
    FullScreen("Other devices", onBack) {
        val devices = FirefoxSync.devices
        if (devices.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(40.dp))
                Text("No tabs from other devices yet".t, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text("Open Firefox or Zen on desktop with the same Mozilla account, then tap Sync now here.".t,
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp),
                modifier = Modifier.navigationBarsPadding(),
            ) {
                devices.forEach { d ->
                    item(key = "h-${d.id}") {
                        SectionLabel("${d.name} · ${d.tabs.size} ${if (d.tabs.size == 1) "tab" else "tabs"}")
                    }
                    items(d.tabs) { t ->
                        Surface(
                            onClick = { onOpen(t.url) },
                            shape = RoundedCornerShape(latchCorner(20.dp)),
                            color = cs.surfaceContainerHighest,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                        ) {
                            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                                Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    t.url.substringAfter("://").substringBefore('/') + if (t.inactive) " · sleeping" else "",
                                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
