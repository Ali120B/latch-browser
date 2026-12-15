<div align="center">

<img src="docs/icon.png" width="112" alt="Latch icon" />

# Latch

**A fast, private Android browser with the Arc mobile layout, on Firefox's engine, in Material 3 Expressive.**
No ads, no tracking, no account required. Everything the web asks for actually works.

<a href="https://github.com/Ali120B/latch-browser/releases/latest">
  <img src="https://img.shields.io/badge/Download-APK-white?style=for-the-badge&logo=android&logoColor=black&labelColor=white&color=black" alt="Download APK">
</a>

<a href="https://github.com/Ali120B/latch-browser/releases/latest">
  <img src="https://img.shields.io/github/v/release/Ali120B/latch-browser?style=flat-square&label=GitHub%20Releases&color=8E3F63" alt="GitHub Releases">
</a>
[![Get it on Orion Store](https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png)](https://rookieenough.github.io/Orion-Data/app/?id=latch-browser)

<br><br>

<img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
<img src="https://img.shields.io/badge/version-2.8.0-8E3F63?style=flat-square" alt="Version 2.8.0">
<img src="https://img.shields.io/badge/engine-GeckoView%20(Firefox)-ff7139?style=flat-square&logo=firefox&logoColor=white" alt="GeckoView">
<img src="https://img.shields.io/badge/license-PolyForm%20Noncommercial%20%2B%20credit-black?style=flat-square" alt="PolyForm Noncommercial 1.0.0 + Ark terms">
<img src="https://img.shields.io/badge/written%20in-Kotlin%20%2B%20Compose-black?style=flat-square" alt="Kotlin + Jetpack Compose">

</div>



## Screenshots

<table align="center">
  <tr>
    <td align="center" valign="top"><p align="center"><img src="docs/screenshots/home_ss.jpg" width="210" alt="Latch home screen with pinned sites and local weather"/></p><p align="center"><strong>Home</strong></p></td>
    <td align="center" valign="top"><p align="center"><img src="docs/screenshots/browseforme_ss.jpg" width="210" alt="Browse for me buttons beside search suggestions"/></p><p align="center"><strong>Browse for me</strong></p></td>
    <td align="center" valign="top"><p align="center"><img src="docs/screenshots/browserformeAnswer_ss.jpg" width="210" alt="AI answer with numbered sources"/></p><p align="center"><strong>Cited answers</strong></p></td>
  </tr>
  <tr>
    <td align="center" valign="top"><p align="center"><img src="docs/screenshots/tabSwitcher_ss.jpg" width="210" alt="Swipeable tab switcher with page previews"/></p><p align="center"><strong>Tab switcher</strong></p></td>
    <td align="center" valign="top"><p align="center"><img src="docs/screenshots/quickbar_ss.jpg" width="210" alt="Quick browser menu with page actions"/></p><p align="center"><strong>Quick menu</strong></p></td>
    <td align="center" valign="top"><p align="center"><img src="docs/screenshots/settings_ss.jpg" width="210" alt="Latch appearance settings"/></p><p align="center"><strong>Settings</strong></p></td>
  </tr>
  <tr>
    <td colspan="3" align="center"><p align="center"><img src="docs/screenshots/aiprovider_ss.jpg" width="210" alt="Custom AI provider settings with a blank API key field"/></p><p align="center"><strong>Custom AI providers</strong></p></td>
  </tr>
</table>

## At a glance

```text
Problem    Arc Search on Android has the nicest layout of any mobile browser, and it's broken.
           It supports almost nothing: no location, no file uploads, no extensions, no downloads
           worth the name. The one browser that feels right doesn't actually work.

Latch      The same layout, rebuilt on Mozilla's GeckoView, the real Firefox engine. The menu,
           the tab bar and the new-tab sheet match Arc's shape and gestures, but location, camera,
           microphone, downloads, notifications, file pickers, installable web apps and Firefox
           add-ons all work. Material 3 Expressive throughout, with a true-black OLED mode.

Setup      Install the APK and open it. Optionally set it as your default browser from Settings.
           That's it: no account, no setup, no Google Play Services.
```

## The layout

The chrome follows Arc Search: a three-button bottom bar (tabs · new tab · menu), the same rounded menu sheet that slides up with a URL pill and a row of big action tiles, and the same full-screen new-tab search with pinned sites. The difference is underneath: it's a full browser.

- **Bottom bar**: tap for tabs, new tab and the menu. Swipe up for the menu, swipe left/right to flick between tabs, long-press for a private tab. Optionally slides out of the way while you scroll down a page and comes back when you scroll up (Settings › Appearance).
- **Menu sheet**: Summarize · Pin · Find · Share across the top, then Translate, Zoom, Desktop Site and Site Settings. Scroll down (or tap **More**) for History, Downloads, Add-ons, Settings, Private, Install app, PDF, Print, Reader, Hide, Duplicate and Reopen. Hold the reload button to reload without the cache; hold the link button to copy the address without its tracking tags.
- **Tab switcher**: a swipeable card deck with page previews, plus a grid view, a search across open tabs, a button that reopens the tab you just closed, and a separate private space.
- **One field**: type an address or a few words. Your text stays as typed, with open tabs, history and web suggestions underneath.

## Everything works

Because Latch runs on GeckoView, the things a layout-only browser can't do are just... there:

| | |
|---|---|
| **Location** | Real GPS and network location, with a proper Android permission prompt |
| **Camera & mic** | `getUserMedia` for calls, QR scanners and voice |
| **Downloads** | Progress notifications, saved to your Downloads folder, with a manager that survives a restart |
| **File uploads** | File picker and direct camera capture for `<input type=file>` |
| **Firefox add-ons** | Search addons.mozilla.org inside Latch, see an add-on's permissions before installing, update it in place, and choose whether it runs in private tabs |
| **Installable web apps** | Install any site with a web app manifest as a standalone app with its own icon, splash screen and back stack |
| **Notifications** | Web push and the Web Notifications API as real Android notifications |
| **The rest** | WebAuthn/passkeys, autofill, fullscreen video, picture-in-picture, print, share |

## Firefox Sync

Sign in with a Mozilla account from **Settings › Sync**. Latch talks to the same Firefox Sync servers as Firefox and Zen, using Mozilla's own Application Services libraries.

- **Open tabs** sync both ways and appear under Tabs from your other devices.
- **Pins** map to a dedicated **Latch Pins** bookmark folder under mobile, merged in both directions. Spaces and their pins are never uploaded.
- **Passwords** sync both ways through the Application Services `LoginStore`. Existing Latch passwords are merged on the first sync; new saves, edits and deletes are mirrored, and Firefox passwords appear in **Your stuff**.
- **History is never synced.** Latch keeps its history database on the phone.
- Account state (tokens, scoped keys, device id) is encrypted with AES-256-GCM under an Android Keystore key.
- Per-type toggles, **Sync now**, last-sync status, errors and sign-out are all in one screen.

This build uses Mozilla's public Firefox for Android OAuth client and Mozilla-hosted callback, so Latch needs no domain or webhook for sign-in. Firefox Accounts identifies the shared client as **Firefox for Android**, not Latch; a Latch-specific label would require its own Mozilla client. See [docs/firefox-sync.md](docs/firefox-sync.md) for details.

## Browse for me

A compact **Browse for me** pill sits on the right of each search suggestion on the new-tab sheet. Tap the pill beside a suggestion and Latch searches DuckDuckGo for that wording, quietly opens the top results, extracts their text, closes them, and asks the AI for one answer that cites its sources.

The answer sheet shows progress per page, the cited answer, numbered sources, the model, **Cancel** and **Retry**. It is hidden in private tabs, only runs when you ask, and can be turned off under **Settings › Summarize**. It depends on the free Pollinations service by default, so it can hit rate limits.

## Spaces

Up to five local, named, coloured tab groups, each with an optional emoji icon picked with your phone's own emoji keyboard.

The row floats centred above the new-tab pill, the plus disappears at five, and **All** shows every space. Every tab card shows its space badge; each space has its own pins. Spaces are device-local: never synced, never in the widget, never in private mode.

## Browser profiles

Create up to five profiles from the top of **Settings**. Each profile has its own open tabs, browsing history, cookies, local storage and website permissions, so signing in to a site in one profile doesn't sign you in to the others. The original **Personal** profile keeps the existing browsing data. Private tabs stay temporary and are grouped with the profile that opened them.

## Encrypted backup

Choose **Settings › Backup & restore › Encrypted backup** to export or restore a password-protected file. It includes profiles, spaces and pins, settings, open tab addresses, local history, saved passwords, cards and addresses. The file uses a password-derived AES-GCM key; Firefox account sign-in and website cookies are not included, so those accounts need to be signed in again on a new phone. Keep the backup password safe: it cannot be recovered if lost.

## Installable web apps

When a page has a web app manifest with a name and a start URL, the menu offers **Install app** instead of the plain home-screen shortcut.

Latch saves the app's name, start URL, scope, colours, icon and `share_target`, pins a shortcut on the launcher, and opens it in a standalone window: the site's own theme and splash, its own back/forward history, downloads and notifications, and an **Open in Latch** button when you want the full browser. Web apps that declare a share target appear in Android's share sheet.

## Reader tools

- **Reading mode**: the article alone, in Latch's own colours, with the text size you like. Menu › More › Reader; Back or the × leaves it.
- **Listen**: read the article aloud with Android's TextToSpeech engine. Playback uses Latch's MediaSession and foreground service, so lock-screen and notification play-pause, previous/next sentence, Bluetooth buttons and watches work. It pauses for calls and other audio, resumes afterwards, and stops when the reader closes or the tab navigates.
- **Hide anything, for good**: Menu › More › Hide, tap a cookie banner, a newsletter box or a rail of "related" links, check the outline (Wider selects more), then Hide. It stays hidden on that site on every later visit, before the page draws. Site Settings shows what is hidden and brings it back.
- **Reopen and duplicate**: a closed tab comes back with its back/forward history, from the Undo note, the tab switcher, Menu › More › Reopen, or the Recently closed list in History. Duplicate opens a second tab on the same page with the same history.
- **Summarize**: a real AI summary of any article, with a one-line TL;DR, the key points with the names, numbers and dates that matter, and topics. It uses [Pollinations](https://pollinations.ai) (free, open source, no account) and only after you say yes; private tabs never use it. Prefer to keep everything local? Turn it off and Latch picks the key sentences on your device instead. Or point Summarize and Browse for me at your own provider: choose OpenAI, Google Gemini, Anthropic, OpenRouter or any OpenAI-compatible endpoint from the provider menu, then save your model and API key on the phone.
- **Translate**: full-page translation using Firefox's on-device translation engine. The page never leaves your phone; language models download once.

## A home worth opening

The new-tab screen is a small dashboard built only from free, open, key-less APIs:

- **Weather** from [Open-Meteo](https://open-meteo.com): current conditions, 12-hour and 6-day forecast, from your location or a city you set.
- **Wikipedia** featured article, in the news, on this day and most-read.
- **Hacker News** top stories.
- Your **pinned sites** and **recent history**.

No account, no API key, no tracking. Place names use [OpenStreetMap Nominatim](https://nominatim.org); search suggestions come from DuckDuckGo and are never sent in private tabs.

Prefer Arc's empty new tab? **Settings › Home › Homepage** switches between this dashboard, **Blank** (just the Latch L mark, without its launcher tile or background. Grab it, throw and spin it, with haptics. Once it's loose, shake your phone to rattle it around; double-tap it to pin it back) or **any page** you like.

## Built-in ad blocker

[uBlock Origin](https://github.com/gorhill/uBlock) ships inside the app and turns itself on the first time you launch. It blocks ads, trackers, malware domains and annoyances out of the box, works in private tabs, and keeps its filter lists up to date. Turn it off or open its dashboard from **Settings › Ad blocker**.

## Fast and light

Latch is built to stay out of the way of the engine.

- **Tabs that cost nothing until you open them.** A restored tab is a title and an address. Its page is created when you switch to it.
- **Sleeping tabs.** A tab you haven't looked at for a while (30 minutes by default, your choice in Settings › Tabs & speed) goes to sleep: its page is closed, its history, scroll position and form text are kept, and it comes back when you open it. Tabs playing audio or video, on a call, private tabs, and sites you mark **Keep awake** in Site Settings never sleep. When the phone runs short of memory, everything that can sleep does.
- **Quiet in the background.** When Latch leaves the screen, the page in front stops drawing and running timers unless it is playing something.
- **Connections opened ahead.** While you type, Latch opens the connection to your search engine, and to a site whose address it recognises, so the page starts loading the moment you press Go. Never in private tabs, and you can turn it off.
- **HTTP/3 and 0-RTT** are enabled for sites that support them.
- **Nothing rewritten that hasn't changed.** Each tab's state is its own small file, written off the main thread, only when that tab changes. Icons and the home screen's cards are kept on disk, so they are there on the next launch instead of being fetched again.
- **A startup profile** ships in the APK, so Android compiles Latch's own code ahead of time instead of while the first screen is drawing.
- **Firefox Sync starts off the main thread**, so having Sync enabled does not add a pause to startup.
- **Motion keeps its existing feel without rebuilding whole UI sections each frame.** Animated bar colors draw directly, tab scaling stays on the graphics layer, and the bottom bar keeps a fixed layout slot through keyboard and sheet changes. Settings remain in a lazy list with their scroll position kept when opening and closing a settings page.

## Downloads that survive

Downloads are no longer lost when Android kills the app.

- In-progress, paused and failed downloads are persisted. Interrupted rows come back as paused after a restart.
- **Resume** continues from the bytes already on disk with an HTTP `Range` request. If the server ignores `Range`, the file is restarted cleanly.
- **Failed** rows persist too. **Retry** continues the partial file; **Remove** deletes it and its pending MediaStore row.
- Files that had already finished writing before the process died are published as completed downloads instead of being fetched again.
- Private downloads stay memory-only and never appear after a restart.

## Updates

Latch checks the [latch-browser](https://github.com/Ali120B/latch-browser) releases once a day in the background. When a new version is out you get a notification (if you allow it) and an **Update available** card on the home screen and in Settings. Android's download service keeps the APK download running if Latch is closed; after it finishes, Latch verifies its signing certificate and asks Android to install it.

Tap **Update now**: it reads the release's `latch-update.json`, compares both `versionCode` and `versionName`, downloads the APK built for your phone's CPU, checks its signing certificate, and hands it to Android's installer. Tabs, pins and settings stay. Turn this off under **Settings › Updates**.

## Theme studio

- **Website appearance**: Auto follows Android's system appearance; Light and Dark set the page scheme. Dark Reader is bundled to darken sites that do not provide a dark theme.
- Accent from eight presets plus a custom HSV colour, with on-colours chosen by luminance so text stays readable.
- Corner roundness (40–160%) scales cards, sheets, settings rows and tab cards.
- Bar opacity tints the bottom bar. Reset restores the defaults.

## Forget everything, lock everything

- **Forget everything when closed** (Settings › Forget & lock): every start is a blank slate. Close Latch and it erases your tabs, history, cookies, site data, caches and permissions, so it's private browsing all the time. Latch warns you before turning it on and lets you keep the sites you're signed in to.
- **Fireproofing**: right after you sign in to a site, Latch asks whether to fireproof it: **Fireproof**, **Not now** or **Don't ask again**. Fireproofed sites keep their cookies and stay signed in; everything else goes. Manage them in Settings or from a site's info sheet.
- **App lock**: open Latch with your fingerprint, face or screen lock. Latch locks when you leave it, and on Android 13+ its preview in Recents is hidden.

## Privacy

- No analytics, no telemetry, no account, no Google Play Services.
- Once a day Latch asks GitHub whether a newer release exists (it sends only the app version). You can turn this off.
- Enhanced Tracking Protection, HTTPS-only mode, Global Privacy Control and optional encrypted DNS (DNS over HTTPS: Cloudflare, Quad9, Mullvad, AdGuard, NextDNS or any resolver URL you enter) are all built in.
- Private tabs keep no history, cookies or cache.
- Websites see Firefox's normal user agent with `Latch/<version>` added at the end (like Edge adds `Edg/`). Turn it off in **Settings › Advanced** if a site misbehaves.

## Compatibility

Android 8.0 (API 26) and up. The `latch-<version>-arm64.apk` release targets **arm64** (most phones). Phones whose Android is 32-bit, such as many Android Go phones, need `latch-<version>-armeabi-v7a.apk`; an **x86_64** build is provided for emulators.

## Build

```bash
git clone https://github.com/Ali120B/latch-browser
cd latch-browser
./gradlew assembleArm64Release
# APK in app/build/outputs/apk/arm64/release/
```

Requires JDK 17 and the Android SDK (compileSdk 37). Release signing is read from `~/.ark-signing/signing.properties` (or the file named by `ARK_SIGNING`); without it, release builds are unsigned and debug builds use the normal Android debug key.

## Credits

- [Mozilla GeckoView](https://mozilla.github.io/geckoview/): the Firefox web engine (MPL 2.0)
- [Mozilla Application Services](https://github.com/mozilla/application-services): Firefox Sync, Places and logins (MPL 2.0)
- [Dark Reader](https://github.com/darkreader/darkreader): bundled website darkening (MIT; license included with the bundled extension)
- [uBlock Origin](https://github.com/gorhill/uBlock) by Raymond Hill: bundled ad blocker (GPL 3.0)
- [Material Symbols](https://fonts.google.com/icons): icons (Apache 2.0)
- Data: Open-Meteo, OpenStreetMap, Wikipedia, Hacker News, DuckDuckGo, addons.mozilla.org

## License

Latch is a fork of Ark and keeps the same terms. It is **free for noncommercial use, and credit is mandatory**: [PolyForm Noncommercial 1.0.0](https://polyformproject.org/licenses/noncommercial/1.0.0) plus the Ark Additional Terms, both in [LICENSE](LICENSE).

- **You can** use Latch as your browser (at home or at work), read and modify the code, share it for free, and fork it under your own name. Schools, charities, research and reviews are all fine.
- **You must** credit "Based on Ark by visiuun" with a link to the original repo, both inside your app and wherever you offer it, and keep the license with every copy.
- **You can't**, without written permission: sell it, add ads or paid placements, monetize user data, ship it in a for-profit product, or pass a fork off as Ark.

Bundled components (GeckoView, uBlock Origin, Material Symbols) keep their own licenses, listed in [LICENSE](LICENSE).

Not affiliated with The Browser Company or Arc. "Arc" is referenced only to describe the layout this app reproduces.

> Latch is based on [Ark](https://github.com/visiuun/ark-browser) by visiuun. 
