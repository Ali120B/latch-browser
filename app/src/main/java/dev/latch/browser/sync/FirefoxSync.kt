package dev.latch.browser.sync

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.latch.browser.BuildConfig
import dev.latch.browser.browser.Browser
import dev.latch.browser.data.Prefs
import dev.latch.browser.data.Pin
import dev.latch.browser.data.Vault
import mozilla.appservices.RustComponentsInitializer
import mozilla.appservices.viaduct.RustHttpConfig
import mozilla.appservices.db_crypto.KeyManager
import mozilla.appservices.db_crypto.createManagedEncdec
import mozilla.appservices.fxaclient.DeviceCapability
import mozilla.appservices.fxaclient.DeviceConfig
import mozilla.appservices.fxaclient.FirefoxAccount
import mozilla.appservices.fxaclient.FxaConfig
import mozilla.appservices.fxaclient.FxaEvent
import mozilla.appservices.fxaclient.FxaServer
import mozilla.appservices.fxaclient.FxaState
import mozilla.appservices.logins.LoginEntry
import mozilla.appservices.logins.LoginStore
import mozilla.appservices.places.BookmarkRoot
import mozilla.appservices.places.PlacesApi
import mozilla.appservices.places.PlacesWriterConnection
import mozilla.appservices.places.uniffi.BookmarkItem
import mozilla.appservices.remotetabs.ClientRemoteTabs
import mozilla.appservices.remotetabs.RemoteTabRecord
import mozilla.appservices.remotetabs.TabsStore
import mozilla.appservices.sync15.DeviceType
import mozilla.appservices.sync15.EngineChoicesModel
import mozilla.appservices.syncmanager.DeviceSettings
import mozilla.appservices.syncmanager.SyncAuthInfo
import mozilla.appservices.syncmanager.SyncEngineSelection
import mozilla.appservices.syncmanager.SyncManager
import mozilla.appservices.syncmanager.SyncParams
import mozilla.appservices.syncmanager.SyncReason
import mozilla.components.lib.fetch.httpurlconnection.HttpURLConnectionClient
import java.io.File
import java.util.concurrent.Executors

/**
 * Firefox Sync, the same protocol Firefox and Zen use.
 *
 * Application Services owns the protocol and the end-to-end encryption; this object owns the account
 * lifecycle (sign in with Mozilla, restore, sign out), the four engines Latch syncs, and the small
 * translations between Latch's own data and Firefox's records:
 *
 *  - pins      <-> bookmarks inside a dedicated "Latch Pins" folder
 *  - tabs      <-> the tabs collection (sleeping tabs are published as inactive)
 *  - passwords <-> the logins store (Vault and Firefox Sync stay in step in both directions)
 *  - history   stays in Latch's local history database and is not synced
 */
object FirefoxSync {
    private const val TAG = "LatchSync"
    private const val SCOPE = "https://identity.mozilla.com/apps/oldsync"
    private const val PINS_FOLDER = "Latch Pins"
    /** Ark 1.8 and earlier used this name; keep reading it so existing synced pins do not disappear. */
    private const val OLD_PINS_FOLDER = "Ark Pins"

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var ctx: Context

    private var account: FirefoxAccount? = null
    private var manager: SyncManager? = null
    private var places: PlacesApi? = null
    private var tabsStore: TabsStore? = null
    private var logins: LoginStore? = null
    private var loginsKey = ""
    private var authTabId: Long? = null
    private var started = false
    @Volatile private var tabRecords: List<RemoteTabRecord> = emptyList()

    /** No OAuth client was compiled in: the whole feature stays hidden. */
    val available: Boolean get() = BuildConfig.FXA_CLIENT_ID.isNotBlank() && BuildConfig.FXA_REDIRECT_URI.isNotBlank()

    var signedIn by mutableStateOf(false); private set
    var email by mutableStateOf(""); private set
    var syncing by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set
    var lastSync by mutableStateOf(0L); private set
    var lastError by mutableStateOf<String?>(null); private set
    var devices by mutableStateOf<List<SyncedDevice>>(emptyList()); private set

    data class SyncedTab(val title: String, val url: String, val inactive: Boolean)
    data class SyncedDevice(val id: String, val name: String, val lastModified: Long, val tabs: List<SyncedTab>)

    fun init(ctx: Context) {
        if (started) return
        started = true
        this.ctx = ctx.applicationContext
        Vault.loginChangeListener = ::onVaultLoginChange
        FxaStore.init(this.ctx)
        lastSync = Prefs.syncLastAt
        email = Prefs.syncEmail
        io.execute {
            // Application Services loads a large Rust library and sets up its HTTP client. Doing it here
            // keeps it off the main thread: with Sync enabled, that was a visible pause on every start.
            runCatching {
                RustComponentsInitializer.init()
                RustHttpConfig.setClient(lazy { HttpURLConnectionClient() })
            }.onFailure { Log.w(TAG, "appservices init failed: ${it.javaClass.simpleName}") }
            runCatching {
                val a = restore()
                if (a != null) {
                    prepared(a)
                    account = a
                    val st = a.getState()
                    Log.i(TAG, "restored state ${st.javaClass.simpleName}")
                    signedIn = st is FxaState.Connected
                    if (signedIn) {
                        openStores(a)
                        ui { status = "Ready" }
                        syncNow(SyncReason.STARTUP)
                    }
                }
            }.onFailure { Log.w(TAG, "restore failed: ${it.javaClass.simpleName}") }
        }
    }

    // ------------------------------------------------------------------ account

    private fun config() = FxaConfig(FxaServer.Release, BuildConfig.FXA_CLIENT_ID, BuildConfig.FXA_REDIRECT_URI, null)

    private fun deviceName(): String = Prefs.syncDeviceName.ifBlank { Build.MODEL ?: "Android" }

    private fun restore(): FirefoxAccount? {
        val json = FxaStore.read() ?: return null
        return runCatching { FirefoxAccount.fromJson(json) }.getOrNull()
    }

    private fun newAccount(): FirefoxAccount {
        val a = FirefoxAccount(config())
        a.processEvent(
            FxaEvent.Initialize(DeviceConfig(deviceName(), DeviceType.MOBILE, listOf(DeviceCapability.SEND_TAB))),
        )
        persist(a)
        return a
    }

    private fun account(): FirefoxAccount = account ?: (restore()?.let { prepared(it) } ?: newAccount()).also { account = it }

    /** A restored account can come back Uninitialized: appservices only persists the device config after an event. */
    private fun prepared(a: FirefoxAccount): FirefoxAccount {
        if (a.getState() is FxaState.Uninitialized) {
            a.processEvent(
                FxaEvent.Initialize(DeviceConfig(deviceName(), DeviceType.MOBILE, listOf(DeviceCapability.SEND_TAB))),
            )
            persist(a)
        }
        return a
    }

    private fun persist(a: FirefoxAccount) {
        runCatching { FxaStore.write(a.toJson()) }
    }

    /** Opens accounts.firefox.com in a normal Latch tab; the redirect is caught in Browser.onLoadRequest. */
    fun signIn() {
        if (!available || syncing) return
        lastError = null
        status = "Opening Mozilla sign-in…"
        io.execute {
            runCatching {
                val a = account()
                Log.i(TAG, "state before begin: ${a.getState().javaClass.simpleName}")
                runCatching { a.getTokenServerEndpointUrl() }
                    .onSuccess { Log.i(TAG, "token server: $it") }
                    .onFailure { Log.w(TAG, "token server failed: ${it.javaClass.simpleName}: ${it.message}") }
                val state = a.processEvent(
                    FxaEvent.BeginOAuthFlow("sync", listOf("profile", SCOPE), "latch-android"),
                )
                Log.i(TAG, "begin sign-in -> ${state.javaClass.simpleName}")
                val url = (state as? FxaState.Authenticating)?.oauthUrl
                    ?: error("Could not start sign-in (${state.javaClass.simpleName})")
                persist(a)
                ui {
                    status = ""
                    authTabId = Browser.newTab(url).id
                }
            }.onFailure { fail("Sign-in could not start", it) }
        }
    }

    /** Called from NavigationDelegate before anything loads. Returns true when this was the OAuth redirect. */
    fun interceptAuthRedirect(uri: String): Boolean {
        if (!available) return false
        val expected = runCatching { Uri.parse(BuildConfig.FXA_REDIRECT_URI) }.getOrNull() ?: return false
        val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
        if (expected.scheme?.equals("https", ignoreCase = true) != true ||
            !parsed.scheme.equals(expected.scheme, ignoreCase = true) ||
            !parsed.host.equals(expected.host, ignoreCase = true) ||
            parsed.port != expected.port ||
            parsed.encodedPath != expected.encodedPath ||
            parsed.userInfo != null
        ) return false
        val error = parsed.getQueryParameter("error")
        if (error != null) {
            ui { lastError = "Mozilla sign-in failed: $error" }
            closeAuthTab()
            return true
        }
        val code = parsed.getQueryParameter("code") ?: return false
        val state = parsed.getQueryParameter("state") ?: return false
        ui { status = "Finishing sign-in…" }
        closeAuthTab()
        io.execute {
            runCatching {
                val a = account()
                a.processEvent(FxaEvent.CompleteOAuthFlow(code, state))
                persist(a)
                account = a
                val mail = runCatching { a.getProfile(false).email }.getOrDefault("")
                Prefs.syncEmail = mail
                Prefs.syncEnabled = true
                ui { email = mail; signedIn = true; status = "Signed in" }
                openStores(a)
                syncNow(SyncReason.STARTUP)
            }.onFailure { fail("Sign-in failed", it) }
        }
        return true
    }

    fun signOut() {
        io.execute {
            runCatching {
                account?.processEvent(FxaEvent.Disconnect)
                manager?.disconnect()
                manager = null
            }
            FxaStore.clear()
            places?.close(); places = null
            tabsStore?.close(); tabsStore = null
            logins?.close(); logins = null
            loginsKey = ""
            account = null
            Prefs.syncEnabled = false
            Prefs.syncPersistedState = ""
            Prefs.syncEmail = ""
            Prefs.syncLastAt = 0
            ui {
                signedIn = false; email = ""; devices = emptyList(); lastSync = 0; status = ""; lastError = null
            }
        }
    }

    private fun closeAuthTab() {
        val id = authTabId ?: return
        authTabId = null
        ui {
            Browser.tabs.firstOrNull { it.id == id }?.let { Browser.close(it, undoable = false) }
        }
    }

    // ------------------------------------------------------------------ stores

    private fun openStores(a: FirefoxAccount) {
        if (places == null) {
            places = PlacesApi(File(ctx.filesDir, "places.sqlite").path).also { it.registerWithSyncManager() }
        }
        if (tabsStore == null) {
            tabsStore = TabsStore(File(ctx.filesDir, "tabs-sync.sqlite").path).also { it.registerWithSyncManager() }
        }
        if (manager == null) manager = SyncManager()
        openLogins(a)
        ui { snapshotTabs() }
    }

    private fun openLogins(a: FirefoxAccount) {
        val access = a.getAccessToken(SCOPE) ?: return
        val key = access.key ?: return
        if (logins != null && loginsKey == key.k) return
        logins?.close()
        val km = object : KeyManager {
            override fun getKey(): ByteArray = java.util.Base64.getUrlDecoder().decode(key.k)
        }
        val encdec = createManagedEncdec(km)
        logins = LoginStore(File(ctx.filesDir, "logins.sqlite").path, encdec).also { it.registerWithSyncManager() }
        loginsKey = key.k
    }

    private fun loginEntry(login: Vault.Login) = LoginEntry(
        origin = login.origin,
        httpRealm = login.httpRealm,
        formActionOrigin = login.formActionOrigin,
        usernameField = "username",
        passwordField = "password",
        password = login.password,
        username = login.username,
    )

    /** Merge local saved logins into the encrypted Sync store before each password sync. */
    private fun pushLoginsToStore() {
        val store = logins ?: return
        runCatching {
            Vault.logins.toList().filter { it.origin.isNotBlank() && it.password.isNotEmpty() }.forEach { local ->
                val stored = store.addOrUpdate(loginEntry(local))
                Vault.bindSyncGuid(local.origin, local.username, stored.id)
            }
        }.onFailure { Log.w(TAG, "local password merge failed: ${it.javaClass.simpleName}") }
    }

    /** Copy the successfully synchronized login records back into the encrypted Latch vault. */
    private fun pullLoginsFromStore() {
        val synced = logins?.list().orEmpty().mapNotNull { login ->
            val origin = login.origin.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val password = login.password.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Vault.Login(
                guid = login.id,
                origin = origin,
                formActionOrigin = login.formActionOrigin,
                httpRealm = login.httpRealm,
                username = login.username.orEmpty(),
                password = password,
                created = login.timeCreated,
                changed = login.timePasswordChanged,
                lastUsed = login.timeLastUsed,
                timesUsed = login.timesUsed.toInt().coerceAtLeast(0),
            )
        }
        Vault.replaceLoginsFromSync(synced)
    }

    private fun onVaultLoginChange(change: Vault.LoginChange) {
        if (!Prefs.syncEnabled || !signedIn || "passwords" !in Prefs.syncEngines.split(',').map { it.trim() }) return
        io.execute {
            runCatching {
                val a = account()
                openStores(a)
                val store = logins ?: return@runCatching
                when (change) {
                    is Vault.LoginChange.Upsert -> {
                        val login = change.login
                        if (login.origin.isNotBlank() && login.password.isNotEmpty()) {
                            val saved = store.addOrUpdate(loginEntry(login))
                            Vault.bindSyncGuid(login.origin, login.username, saved.id)
                        }
                    }
                    is Vault.LoginChange.Delete -> {
                        val login = change.login
                        val stored = store.list().firstOrNull {
                            it.id == login.guid || (it.origin == login.origin && it.username == login.username)
                        }
                        stored?.let { store.delete(it.id) }
                    }
                }
                main.post { syncNow(SyncReason.USER) }
            }.onFailure { Log.w(TAG, "password update failed: ${it.javaClass.simpleName}") }
        }
    }

    // ------------------------------------------------------------------ sync

    fun syncNow(reason: SyncReason = SyncReason.USER) {
        if (!available || !signedIn || syncing) return
        syncing = true
        ui { lastError = null; status = "Syncing…" }
        io.execute {
            runCatching {
                val a = account()
                openStores(a)
                val engines = Prefs.syncEngines.split(',').map { it.trim() }
                    .filter { it in setOf("tabs", "bookmarks", "passwords") }
                if (engines.isEmpty()) error("No data types selected")
                val migrationKey = Prefs.syncEmail.ifBlank {
                    runCatching { a.getCurrentDeviceId() }.getOrNull().orEmpty()
                }
                if ("passwords" in engines && migrationKey.isNotBlank() && Prefs.syncLoginMigrationEmail != migrationKey) {
                    pushLoginsToStore()
                }
                pushPins()
                tabsStore?.let { runCatching { it.setLocalTabs(tabRecords) } }
                val access = a.getAccessToken(SCOPE) ?: error("Sign in again")
                val key = access.key ?: error("No sync key")
                // History is deliberately never synced: Latch is privacy-focused and keeps it on-device.
                val deviceId = runCatching { a.getCurrentDeviceId() }.getOrNull()
                    ?: a.initializeDevice(deviceName(), DeviceType.MOBILE, listOf(DeviceCapability.SEND_TAB)).id
                val params = SyncParams(
                    reason = reason,
                    engines = SyncEngineSelection.Some(engines),
                    engineChoicesModel = EngineChoicesModel.Account(engines.associateWith { true }),
                    localEncryptionKeys = emptyMap(),
                    authInfo = SyncAuthInfo(key.kid, access.token, key.k, a.getTokenServerEndpointUrl()),
                    persistedState = Prefs.syncPersistedState,
                    deviceSettings = DeviceSettings(deviceId, deviceName(), DeviceType.MOBILE, engines),
                )
                val result = manager!!.sync(params)
                Prefs.syncPersistedState = result.persistedState
                val now = System.currentTimeMillis()
                Prefs.syncLastAt = now
                pullPins()
                if ("passwords" in engines && "passwords" !in result.failures.keys) {
                    pullLoginsFromStore()
                    if (migrationKey.isNotBlank()) Prefs.syncLoginMigrationEmail = migrationKey
                }
                loadDevicesNow()
                ui {
                    lastSync = now
                    status = if (result.failures.isEmpty()) "Synced" else "Synced with errors"
                    lastError = result.failures.entries.takeIf { it.isNotEmpty() }
                        ?.joinToString("\n") { (engine, why) -> "$engine: $why" }
                }
            }.onFailure { fail("Sync failed", it) }
            ui { syncing = false }
        }
    }

    private fun fail(prefix: String, t: Throwable) {
        Log.w(TAG, "$prefix: ${t.javaClass.simpleName}: ${t.message}")
        ui {
            syncing = false
            status = ""
            lastError = "$prefix. ${t.message ?: t.javaClass.simpleName}"
        }
    }

    // ------------------------------------------------------------------ pins <-> "Latch Pins" bookmarks

    private fun writer(): PlacesWriterConnection? = places?.getWriter()

    private fun pinsFolder(w: PlacesWriterConnection, create: Boolean): String? {
        val mobile = w.getBookmarksTree(BookmarkRoot.Mobile.id, false) as? BookmarkItem.Folder
        val found = mobile?.f?.childNodes.orEmpty().filterIsInstance<BookmarkItem.Folder>()
            ?.firstOrNull { it.f.title == PINS_FOLDER || it.f.title == OLD_PINS_FOLDER }?.f?.guid
        if (found != null) return found
        return if (create) runCatching { w.createFolder(BookmarkRoot.Mobile.id, PINS_FOLDER, 0u) }.getOrNull() else null
    }

    /** Local pins changed: rewrite the folder so the bookmarks engine uploads the new list. */
    private fun pushPins() {
        if (!Prefs.pinsDirty) return
        val w = writer() ?: return
        val folder = pinsFolder(w, create = true) ?: return
        val tree = w.getBookmarksTree(folder, false) as? BookmarkItem.Folder
        tree?.f?.childNodes.orEmpty().forEach { node ->
            val guid = when (node) {
                is BookmarkItem.Bookmark -> node.b.guid
                is BookmarkItem.Folder -> node.f.guid
                is BookmarkItem.Separator -> node.s.guid
            }
            runCatching { w.deleteBookmarkNode(guid) }
        }
        Prefs.globalPins().forEachIndexed { i, p ->
            runCatching { w.createBookmarkItem(folder, p.url, p.title, i.toUInt()) }
        }
        Prefs.pinsDirty = false
    }

    /** Remote bookmarks changed (or first sync): replace local pins with the folder's contents. */
    private fun pullPins() {
        val w = writer() ?: return
        val folder = pinsFolder(w, create = false) ?: run {
            // Nothing on the server yet: publish the local pins instead of wiping them.
            Prefs.pinsDirty = true
            pushPins()
            return
        }
        val tree = w.getBookmarksTree(folder, false) as? BookmarkItem.Folder ?: return
        val remote = tree.f.childNodes.orEmpty().filterIsInstance<BookmarkItem.Bookmark>()
            .map { Pin(it.b.url.orEmpty(), it.b.title.orEmpty().ifBlank { it.b.url.orEmpty() }) }
        if (remote.isEmpty() && Prefs.globalPins().isNotEmpty()) {
            Prefs.pinsDirty = true
            pushPins()
            return
        }
        val local = Prefs.globalPins()
        if (local.isEmpty()) {
            Prefs.setGlobalPins(remote)
            Prefs.pinsDirty = false
            return
        }
        // Merge instead of replacing: pins added on this phone while offline must survive, and pins
        // added in Firefox/Zen must appear here. Local order and titles win for the same URL.
        val merged = local + remote.filter { r -> local.none { Prefs.samePinUrl(it.url, r.url) } }
        Prefs.setGlobalPins(merged)
        if (merged.size != remote.size) {
            Prefs.pinsDirty = true
            pushPins()
        } else {
            Prefs.pinsDirty = false
        }
    }

    // ------------------------------------------------------------------ open tabs

    /** Called from Browser.save() after tab changes; cheap when Sync is off. */
    fun tabsChanged() {
        if (!signedIn || tabsStore == null) return
        snapshotTabs()
        val store = tabsStore ?: return
        val records = tabRecords
        io.execute { runCatching { store.setLocalTabs(records) } }
    }

    /** Builds the record list on the main thread, where Browser.tabs is safe to read. */
    private fun snapshotTabs() {
        val records = Browser.tabs.filter { it.profileId == Prefs.activeProfileId && !it.private && (it.url.startsWith("http://") || it.url.startsWith("https://")) }
            .mapIndexed { i, t ->
                RemoteTabRecord(
                    title = t.title.ifBlank { t.url },
                    urlHistory = listOf(t.url),
                    icon = t.iconUrl ?: "",
                    lastUsed = t.lastUsed,
                    inactive = t.session == null,
                    pinned = Prefs.isPinned(t.url),
                    index = i.toUInt(),
                    windowId = "",
                    tabGroupId = "",
                )
            }
        tabRecords = records
    }

    fun loadDevices() {
        if (!signedIn) return
        io.execute {
            runCatching { loadDevicesNow() }.onFailure { Log.w(TAG, "tabs read failed: ${it.javaClass.simpleName}") }
        }
    }

    private fun loadDevicesNow() {
        val list = tabsStore?.getAll().orEmpty().map { it.toDevice() }
        ui { devices = list }
    }

    private fun ClientRemoteTabs.toDevice() = SyncedDevice(
        id = clientId,
        name = clientName.ifBlank { "Firefox" },
        lastModified = lastModified,
        tabs = remoteTabs.filter { it.urlHistory.isNotEmpty() }.map {
            SyncedTab(it.title.ifBlank { it.urlHistory.first() }, it.urlHistory.first(), it.inactive)
        },
    )


    private fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
