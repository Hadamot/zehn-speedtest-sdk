# zehn-speedtest-sdk

Kotlin Multiplatform SDK for internet speed tests (download, upload, ping) against an
[Open-RMBT](https://github.com/rtr-nettest) backend. One API for Android, iOS, Web and JVM.

```
app ──► RmbtClient ──HTTP──► Control Server   (/settings, /testRequest, /result)
                   └─TCP/TLS/WebSocket──► rmbtd measurement server (RMBT protocol)
```

| Platform | Package | Transport |
|---|---|---|
| Android (minSdk 24) | Maven `tj.zehn.rmbt:rmbt-sdk` | TCP, TLS, WebSocket |
| JVM 17+ (backend, probes, CLI) | Maven `tj.zehn.rmbt:rmbt-sdk` | TCP, TLS, WebSocket |
| iOS 16+ | Swift Package `RmbtSdk` (+ `RmbtSdkUI` screens) | WebSocket (default), TCP |
| Browser, Node | npm `@hadamot/speedtest-sdk` | WebSocket |

Current version: **0.2.0**.

Default backend (Tojiktelecom, IPv4 only):

| | Address |
|---|---|
| Control Server (API, statistics, map) | `https://speedtest.tojiktelecom.tj/RMBTControlServer` |
| Measurement server | `speedtest-m1.tojiktelecom.tj:443` (TLS), assigned by `/testRequest` |

With no configuration the SDK uses this backend; the measurement server never needs to
be configured. Set `controlUrl` only for another backend (e.g. the local stack).

---

## 1. Access to packages

Everything is public and installs without a GitHub account or token.

| Platform | Source |
|---|---|
| Android / JVM | Maven repo on GitHub Pages: `https://hadamot.github.io/zehn-speedtest-sdk/maven` |
| Web / Node | npm tarball attached to each [GitHub Release](https://github.com/Hadamot/zehn-speedtest-sdk/releases) |
| iOS | Swift Package from this repository |

Packages are also mirrored to GitHub Packages (`maven.pkg.github.com`, `npm.pkg.github.com`);
those need a `read:packages` token, so prefer the sources above. Tokenless install starts at **0.1.2**.

---

## 2. Install

### Android / JVM (Gradle)

`settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://hadamot.github.io/zehn-speedtest-sdk/maven")
    }
}
```

Module `build.gradle.kts`:

```kotlin
dependencies {
    implementation("tj.zehn.rmbt:rmbt-sdk:0.2.0")
}
```

0.1.2 also needs `implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")`; later versions
expose it transitively.

Gradle picks the right variant (`rmbt-sdk-android`, `rmbt-sdk-jvm`) automatically.
Android apps need `<uses-permission android:name="android.permission.INTERNET" />`, and
`android:usesCleartextTraffic="true"` (or a network security config) when the Control
Server is plain `http://`.

### Web (npm, pnpm, yarn)

```bash
pnpm add https://github.com/Hadamot/zehn-speedtest-sdk/releases/download/v0.2.0/speedtest-sdk-0.2.0.tgz
```

The package name stays `@hadamot/speedtest-sdk`; to upgrade, change the version in the URL.
TypeScript typings are included. Browsers use the native `WebSocket`; Node uses the
bundled `ws` dependency.

### iOS (Swift Package Manager)

File → Add Package Dependencies → `https://github.com/Hadamot/zehn-speedtest-sdk`,
rule "Up to Next Major" from `0.2.0`, product **RmbtSdk** (and **RmbtSdkUI** for the ready-made
screens). No account or token needed. iOS 16+ (the package required iOS 15 before 0.2.0).

Manual alternative: download `RmbtSdk.xcframework.zip` from the GitHub Release, unzip
and drag `RmbtSdk.xcframework` into the project (Embed & Sign).

### Local development (no publishing)

```bash
./gradlew :rmbt-sdk:publishToMavenLocal                     # then use mavenLocal()
./gradlew :rmbt-sdk:jsBrowserProductionLibraryDistribution  # then:
pnpm add file:../zehn-speedtest-sdk/core/build/dist/js/productionLibrary
```

Or a Gradle composite build: `includeBuild("../zehn-speedtest-sdk")` in `settings.gradle.kts`.

---

## 3. Usage

### Android / JVM (Kotlin)

```kotlin
val client = RmbtClient(
    RmbtConfig(
        apiKey = "android-app",
        clientUuid = prefs.getString("rmbt_client_uuid", null),
        networkType = 99,
    )
)

lifecycleScope.launch {
    client.start().collect { event ->
        when (event) {
            is RmbtEvent.Phase -> phaseView.text = event.phase.name
            is RmbtEvent.Server -> serverView.text = event.name
            is RmbtEvent.Ping -> pingView.text = "${event.medianMs} ms"
            is RmbtEvent.Progress -> gauge.value = event.mbps
            is RmbtEvent.Finished -> {
                prefs.edit().putString("rmbt_client_uuid", event.result.clientUuid).apply()
                showResult(event.result)
            }
            is RmbtEvent.Failed -> showError(event.error)
        }
    }
}

cancelButton.setOnClickListener { client.cancel() }
```

Without progress UI (backend job, probe, CLI):

```kotlin
val result = RmbtClient(RmbtConfig(tag = "probe-dushanbe-1")).run()
println("↓ ${result.downloadMbps} ↑ ${result.uploadMbps} Mbit/s, ping ${result.pingMs} ms")
```

### Android ready-made screens (`rmbt-sdk-ui`)

Start screen, running test, result and history, copied from the NetCheck app
(open-rmbt-android). Views + view binding, minSdk 24; includes `rmbt-sdk`.

```kotlin
dependencies {
    implementation("tj.zehn.rmbt:rmbt-sdk-ui:<version>")
}
```

```kotlin
RmbtUi.configure(RmbtUiConfig(apiKey = "my-app"))   // optional: controlUrl, apiKey, tag, appName
RmbtUi.start(context)                                // start screen + history with bottom navigation
```

Or embed `RmbtHomeFragment` / `RmbtHistoryFragment` in your own activity (any `FragmentActivity`,
also a Compose one with `AndroidFragment`; the fragments bring their own theme and give the status
bar back as they found it). `RmbtUi.startHistory(context)` opens the history as a screen of its own
with a back arrow. A host with a floating bottom bar keeps the start screen's last test card above it:

```kotlin
AndroidFragment<RmbtHomeFragment>(onUpdate = { it.setContentBottomPadding(bottomBarHeightPx) })
```

An app that switches its language itself (not via the system or `AppCompatDelegate`) passes the same
wrapper to the SDK screens: `RmbtUiConfig(wrapContext = { MyLocale.wrap(it) })`.

**Test location on a map.** The result screen shows where the test ran: a Google map with the point
and the coordinates. The SDK declares no location permission and no key; the host app opts in:

```xml
<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
<application>
    <meta-data android:name="com.google.android.geo.API_KEY" android:value="${mapsApiKey}" />
</application>
```

**Background.** The test runs in a JobScheduler job: on Android 14+ a user-initiated data transfer job
(`RUN_USER_INITIATED_JOBS`, a normal permission the SDK declares), on 12–13 an expedited job, before that a job
without delay. It goes on with the app in the background, closed from the recent apps or the screen off. There is
no foreground service, so nothing to declare in Play Console. Its notification shows the step, the speed and
"Cancel", then the result when the test ended while its screen was not open; a tap opens the result. On
Android 13+ the SDK asks for the notification permission when the user taps "Start"
(`RmbtUiConfig(requestNotificationPermission = false)` if the app asks itself); without it the test still
runs, only the notification is not shown. The job's id is `1380794964`: JobScheduler ids are shared with the
host app's own jobs.

**Scheduled background tests** (since 0.3.0). `RmbtBackground` runs 3 tests a day between 8:00 and 23:00 (device
time) without a screen, with the settings of `RmbtUi.configure` and the same client. The host turns it on once the
user agreed (say so in the privacy policy), e.g. in `Application.onCreate` after `RmbtUi.configure`; the call is
safe on every start:

```kotlin
RmbtBackground.enable(context)                     // RmbtBackgroundConfig(testsPerDay, fromHour, untilHour, tag, keepInHistory)
RmbtBackground.disable(context)                    // the user turned it off
```

- The hours are cut into equal parts, 8–13, 13–18 and 18–23 by default, one test in each. Every device tests at a
  random moment of its own in each part (fixed per device), so devices don't test together.
- A WorkManager periodic job (`androidx.work`, which the SDK brings) checks the schedule every hour and tests once
  the device's moment in the current part has come; the checks are cheap, the tests run 3 times a day. It survives
  restarts and app updates, runs on any network (Wi-Fi or mobile) and on battery; it only waits for a connection.
- Results go to the Control Server only, tagged `"<RmbtUiConfig.tag>-background"` (e.g.
  `mytelecom-android-background`); they stay out of the history unless `keepInHistory = true`.
- **No test without the background location permission:** `ACCESS_FINE_LOCATION` or `ACCESS_COARSE_LOCATION`, and
  on Android 10+ `ACCESS_BACKGROUND_LOCATION`. The SDK never asks for them: the host app does, or no background test
  ever runs. Without them the part stays untested, so a later hourly check in it tests once they are given; the log
  says why it waited, and whether a test sent the location.
- A test the user starts stops a running background test; a background test doesn't start while the user's runs.
  A failed test counts for its part: the next one runs in the next part, it is not retried.
- The SDK declares no permission and no foreground service for it. Before Android 12 a test started by a push runs
  as WorkManager's foreground service with a silent "Speed test in progress" notification; from 12 on there is none.

**Log.** Every hourly check, test, result and wake-up push is one line in logcat (tag `RmbtSdk.Background`) and
in a small file in the app's private storage (the last ~500 lines, about two weeks), so the schedule can be checked on
a device without a debugger. `RmbtBackground.log(context)` returns the lines, oldest first (it reads a file: call it
off the main thread), e.g. for a debug screen or a support report; `RmbtBackground.clearLog(context)` empties it.
The API key is never logged.

```
2026-12-07 11:00:12 I Check: 08:00–13:00 tests at 11:37
2026-12-07 12:00:08 I Check: test of 08:00–13:00
2026-12-07 12:00:08 I Test starts: CELLULAR 4G, server https://speedtest.tojiktelecom.tj/RMBTControlServer, tag mytelecom-android-background, client 6f1c…, language tg
2026-12-07 12:00:41 I Test finished: download 45.2 Mbit/s, upload 12.1 Mbit/s, ping 18 ms, server Dushanbe, operator Tcell, test 2b7e…
2026-12-07 13:00:15 I Check: 13:00–18:00 tests at 16:20
2026-12-07 23:00:03 I Check: outside 8:00–23:00, no test
```

```
adb logcat -s RmbtSdk.Background
```

**Waking an app that has not been used.** Android defers the background work of an app the user hasn't opened for a
while (App Standby buckets: up to hours, once a day for a rarely used app), and stops it entirely after a force
stop until the app is opened again. A high-priority FCM data message wakes the app; the host passes it on first
thing in its `FirebaseMessagingService` (the SDK doesn't depend on Firebase):

```kotlin
override fun onMessageReceived(message: RemoteMessage) {
    if (RmbtBackground.handleMessage(this, message.data)) return   // {"rmbt": "wake"}
    // the app's own messages
}
```

Between 8:00 and 23:00 the message runs the current part's test at once (an expedited job), unless the part already
had it; outside the hours it runs none. It also restores the periodic job if the system dropped it, and shows
nothing. So the backend can send it to every device once in each part, e.g. at 12:00, 17:00 and 22:00 to a topic the
app subscribes to (`FirebaseMessaging.getInstance().subscribeToTopic("rmbt-background")`), and only the devices the
periodic job missed test. FCM HTTP v1:

```json
{ "message": { "topic": "rmbt-background", "data": { "rmbt": "wake" }, "android": { "priority": "high" } } }
```

FCM may lower the priority of an app's high-priority messages that never show a notification, so don't send them
more often than needed.

**A test the server asks for.** `{"rmbt": "test", "rmbt_id": "<id>"}`, passed on the same way, runs a test now on
every device that can (tests on, background location allowed, a network): in any hour, whether the current part had
its test or not, and apart from the schedule, which goes on as before. A message with the `rmbt_id` of the last one
is a duplicate and runs none (FCM may deliver a message twice), and such requests run at most one test every 15
minutes. The test is stored with the background tag.

```json
{ "message": { "topic": "rmbt-background", "data": { "rmbt": "test", "rmbt_id": "6f1c…" }, "android": { "priority": "high" } } }
```

**Network name and technology.** Without the location the screens show "Wi-Fi"; with it the Wi-Fi name (SSID).
The mobile generation (2G…5G, 5G NSA) needs no permission: the SDK shows it on the start, test and result screens
and in the history, and sends the network type with the test (the server's statistics group tests by it). It reads
the data network type on Android 10 and older, the display info on Android 12+ (for an app targeting Android 12+),
and the kinds of the serving cells otherwise; with `READ_PHONE_STATE`, which the SDK never asks for, it reads the
type itself. On a dual-SIM phone these are the data SIM's.

With the permissions declared, the SDK asks for them when the user taps "Start" (turn off with
`RmbtUiConfig(requestLocationPermission = false)` if the app asks itself); the test runs whatever the
answer. The key needs "Maps SDK for Android" enabled in Google Cloud and should be restricted to the
app's package and signing certificate. Without the permission the result says the location is unknown;
without the key or Google Play services it shows the coordinates only.

**Location on the server** (since 0.3.0). As the NetCheck app does, the test sends the device's location to the
Control Server: the fix known when the test is requested (`location` of `/testRequest`) and the fixes known by
the end (`geoLocations` of `/result`, latitude, longitude, time, accuracy, altitude, bearing, speed, provider,
mock); the server keeps the last as the place of the test (`test.geo_lat`, `geo_long`) for its map. Only with a
location permission the user granted; the location is looked up next to the test and never delays it.
`RmbtUiConfig(sendLocation = false)` sends none (the history on the device still keeps the point). Say so in the
app's privacy policy.

**Cell towers on the server** (since 0.4.0). With a mobile test the SDK also sends the cells of the data SIM, as
the NetCheck app does (`radioInfo` of `/result`): each cell's technology, MCC/MNC, LAC/TAC, cell id, PCI/PSC and
channel (ARFCN/EARFCN/NR-ARFCN), and the serving cell's signal (RSRP/RSRQ/SINR, RSSI) every second while the test
runs, plus the network and SIM operators (`telephony_network_operator`, "436-05"). The server stores them in
`radio_cell` and `radio_signal` and keeps the serving cell, its band and the weakest signal with the test. Android
gives the cells only with `ACCESS_FINE_LOCATION` and the location turned on, and to a background test only with
`ACCESS_BACKGROUND_LOCATION` too; without them the test is sent without cells. `sendLocation = false` sends no
cells either. Background tests log "Cells sent with the test: N serving, M neighbouring" or why they sent none.
iOS gives apps no cells. Core: `RmbtConfig(radio = …)` takes any `RmbtRadioSource`.

The history is stored on the device (SharedPreferences of the host app). All resources are prefixed
`rmbt_`, so they never replace the host app's resources. Apps on Kotlin 2.2 or newer can use the SDK
(it is built with Kotlin 2.3). Status, limitations and next steps: [docs/UI_SDK_TZ.md](docs/UI_SDK_TZ.md).

### iOS (Swift)

```swift
import RmbtSdk

let client = RmbtClient(
    config: RmbtConfig(controlUrl: RmbtConfig.companion.DEFAULT_CONTROL_URL, apiKey: "ios-app")
)

Task {
    do {
        let result = try await client.run { event in
            if let progress = event as? RmbtEventProgress {
                DispatchQueue.main.async { gauge.value = progress.mbps }
            }
        }
        print("↓ \(result.downloadMbps) ↑ \(result.uploadMbps) ping \(result.pingMs)")
    } catch {
        print("failed: \(error)")
    }
}

client.cancel()
```

Before **0.2.0** a failed test (anything but cancellation) terminated the app instead of throwing,
and the default TCP+TLS transport never worked on iOS (ktor has no TLS sockets on Kotlin/Native):
use 0.2.0+, where `run` throws and iOS defaults to a secure WebSocket.

`RmbtClient()`, `RmbtClient(config:)`, `RmbtConfig()`, `RmbtConfig(controlUrl:apiKey:)`
and `run(onEvent:)` require SDK **0.1.1+**; `RmbtClient()` alone targets the default backend. `RmbtConfig(controlUrl:apiKey:)` uses platform defaults. For more options use the full
initializer; Kotlin default arguments are not visible in Swift, so pass every field
(`Platform.shared` holds the defaults).

### iOS ready-made screens (`RmbtSdkUI`)

Start screen, running test (progress and speed gauges), result and history, ported from the NetCheck
app (open-rmbt-ios) to SwiftUI; en/ru/tg. Product **RmbtSdkUI** of the same package, iOS 16+.

```swift
import RmbtSdkUI

RmbtUI.configure(RmbtUiConfig(apiKey: "my-app"))   // optional: controlUrl, apiKey, tag, appName, language

// SwiftUI: start screen + history in a tab bar
RmbtSpeedtestView()
// or one tab each (each brings its own NavigationStack)
RmbtHomeView()
RmbtHistoryView()

// UIKit
RmbtUI.present(from: viewController)                  // full screen, with a close button
let controller = RmbtUI.makeViewController()          // to push or embed yourself
```

An app with its own `NavigationStack` per tab keeps the navigation and puts the screens in its stacks
(as MyTelecom-iOS does):

```swift
NavigationStack(path: $path) {
    RmbtStartView(onOpenResult: { path.append(Route.speedtestResult($0)) })   // keep the navigation bar
        .navigationDestination(for: Route.self) { route in
            if case let .speedtestResult(uuid) = route { RmbtResultView(testUuid: uuid) }
        }
}
// history, pushed e.g. from a settings list
RmbtHistoryListView(onOpenResult: { path.append(Route.speedtestResult($0)) })
```

The screens follow the system language among the languages the host app declares (it needs `ru.lproj`
/ `tg.lproj` or the matching `CFBundleLocalizations`); an app that switches its language itself passes
it: `RmbtUiConfig(language: "tg")`.

**Test location on a map.** With `NSLocationWhenInUseUsageDescription` in the host's Info.plist the SDK
asks for the location when the user taps "Start" (turn off with `requestLocationPermission: false` if
the app asks itself); the test runs whatever the answer. The result then shows an Apple map with the
point (no key needed). As the NetCheck app does, the test also sends the location to the Control Server
(`location` of `/testRequest`, `geoLocations` of `/result`; the server keeps the last fix as the place of the test
for its map); `RmbtUiConfig(sendLocation: false)` sends none, the history on the device still keeps the point.
The text should say both, e.g. "Your location is used to show where a measurement was made, on the map and on the
network quality map." (ru: «Местоположение нужно, чтобы показать место измерения на карте и на карте качества
сети.», tg: «Макон барои нишон додани ҷойи ченкунӣ дар харита ва дар харитаи сифати шабака лозим аст.»).
Background tests need "Always" access and don't run without it (see below).

**The operator.** iOS gives apps neither the carrier name (since iOS 16.4) nor the Wi-Fi name, so the start
screen names the network by the operator the Control Server resolves from the device's IP ("4G" over
"Tcell"), asked again when the network changes, and the test screen shows it until the test's own answer.

**Privacy manifest.** `RmbtSdkUI` ships `PrivacyInfo.xcprivacy`: no tracking; the client UUID sent to the
Control Server (a device ID, not linked to the user, app functionality) and the precise location of the test (not
linked to the user, app functionality); the required-reason APIs `UserDefaults` (`CA92.1`) and the system uptime
(`35F9.1`). Xcode adds it to the app's privacy report; with `sendLocation: false` the host may leave the location
out of its own App Store privacy answers. The core binary (`RmbtSdk`) uses no required-reason API.

**Scheduled background tests** (since 0.3.0). As on Android, `RmbtBackground` runs up to 3 tests a day between
8:00 and 23:00 (device time), one in each of 8–13, 13–18 and 18–23, without a screen, with the settings of
`RmbtUI.configure` and the same client; results go to the Control Server only, tagged `"<tag>-background"`
(e.g. `mytelecom-ios-background`), out of the history unless `keepInHistory: true`.

iOS decides when an app runs in the background, so the times are not guaranteed. The SDK asks for a background
app refresh task (`BGAppRefreshTask`, about 30 seconds) not before this device's random moment in the next part
of the hours; iOS runs it then or later, more often for apps the user opens often, never for an app swiped away
from the app switcher or with Background App Refresh off. Any task iOS gives in a part that had no test yet runs
one. To fit in iOS's 30 seconds the download and the upload take 5 s each instead of the server's 7.

**No test without "Always" access to the location:** iOS gives a background app a location only with it. The SDK
never asks for it: the host app does (`NSLocationAlwaysAndWhenInUseUsageDescription` in Info.plist,
`requestAlwaysAuthorization()`), or no background test ever runs. Without it the part stays untested, so a later
task or push in it tests once it is given; the log says why it waited.

```xml
<!-- Info.plist -->
<key>BGTaskSchedulerPermittedIdentifiers</key>
<array><string>tj.zehn.rmbt.background</string></array>
<key>UIBackgroundModes</key>
<array><string>fetch</string><string>remote-notification</string></array>
```

```swift
// App.init or application(_:didFinishLaunchingWithOptions:), on every launch:
RmbtBackground.register()
// once the user agreed, after RmbtUI.configure (safe on every launch):
RmbtBackground.enable()                  // RmbtBackgroundConfig(testsPerDay:fromHour:untilHour:tag:keepInHistory:)
RmbtBackground.disable()                 // the user turned it off
```

A silent push wakes the app for the missed test of the current part (none outside the hours or when the part had
its test), e.g. sent to every device at 12:00, 17:00 and 22:00. APNs payload `{"aps": {"content-available": 1},
"rmbt": "wake"}` (`apns-push-type: background`, priority 5); with FCM, `apns.payload` likewise. The app passes it on:

```swift
func application(_ application: UIApplication, didReceiveRemoteNotification userInfo: [AnyHashable: Any],
                 fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void) {
    Task { @MainActor in
        if let result = await RmbtBackground.handleNotification(userInfo) { completionHandler(result); return }
        // the app's own notifications
        completionHandler(.noData)
    }
}
```

A silent push with `"rmbt": "test"` (and an optional `"rmbt_id"`) instead runs a test now, apart from the schedule,
on every device that can; duplicates (same `rmbt_id`) run none, and such requests test at most once every 15 minutes,
as on Android. iOS still delivers silent pushes at its discretion.

A test the user starts stops a running background test. Every task, push, test and result is logged to the unified
log (subsystem `tj.zehn.rmbt`, category `background`; Console.app) and to a file on the device:
`RmbtBackground.log()` returns the last ~500 lines, `clearLog()` empties it. To try a task in the debugger: pause
the app, then `e -l objc -- (void)[[BGTaskScheduler sharedScheduler] _simulateLaunchForTaskWithIdentifier:@"tj.zehn.rmbt.background"]`.

The history is stored on the device (`UserDefaults` suite `tj.zehn.rmbt.ui`, the same JSON as on
Android). The Wi-Fi name and the signal level are not shown: iOS gives them only to apps with special
entitlements. Demo app: `sample-ios/RmbtSample.swiftpm` (open in Xcode).

An app referencing this folder as a local package (Xcode → Add Local…) uses the locally built core when
`core/build/XCFrameworks/release/RmbtSdk.xcframework` exists (`./gradlew :rmbt-sdk:assembleRmbtSdkReleaseXCFramework`),
otherwise the released one; set `RMBT_RELEASED_CORE=1` to force the release.

### Web (TypeScript)

```ts
import sdk from "@hadamot/speedtest-sdk";

const { RmbtWebClient, RmbtWebOptions } = sdk.tj.zehn.rmbt.web;

const client = new RmbtWebClient(
  new RmbtWebOptions(
    undefined,
    "web-site",
    localStorage.getItem("rmbtClientUuid"),
  ),
);

const result = await client.start(
  (phase) => (state.phase = phase),
  (phase, fraction, mbps) => {
    state.progress = fraction;
    state.mbps = mbps;
  },
  (server, provider) => (state.server = server),     // optional, since 0.2.0 (provider since 0.3.0)
  (fraction, medianMs) => (state.ping = medianMs),   // optional, since 0.2.0
);
localStorage.setItem("rmbtClientUuid", result.clientUuid);

stopButton.onclick = () => client.cancel();
```

Run it in the browser only (in Nuxt: `onMounted` or a `.client` component), never
during SSR. `RmbtWebOptions(controlUrl?, apiKey?, clientUuid?, threads?, durationSec?, tag?, measurementHost?)`;
`new RmbtWebOptions()` targets the default backend.

---

## 4. Reference

### `RmbtConfig`

| Field | Default | Meaning |
|---|---|---|
| `controlUrl` | `https://speedtest.tojiktelecom.tj/RMBTControlServer` | Control Server base URL (`RmbtConfig.DEFAULT_CONTROL_URL`) |
| `apiKey` | `null` | Sent as `X-Api-Key` header on Control Server calls; identifies the source app at a gateway |
| `clientUuid` | `null` | Stored client id; `null` registers a new client via `/settings` |
| `transport` | JVM/Android `TCP`, iOS and JS `WEBSOCKET` | `TCP`/`TLS` or `WEBSOCKET`/`SECURE_WEBSOCKET`; encryption follows the server ticket |
| `threads` | from server | Parallel connections |
| `durationSec` | from server | Download and upload duration each |
| `tag` | `null` | Free label stored with the test (`test.tag`) |
| `networkType` | JVM/JS `98`, Android/iOS `99` | RMBT network type code, see below |
| `clientInfo` | platform | Platform, type (`MOBILE`/`DESKTOP`), language, timezone sent to the server; `Platform.clientInfo` reads the current language each time |
| `measurementHost` | `null` | Override the measurement server host from the ticket (NAT, local dev) |
| `location` | `null` | `RmbtLocationSource`, asked for the device's latest `RmbtLocation` when the test is requested and before the result is sent (on the core's thread, answer at once); sent as NetCheck does (`location`, `geoLocations`). Since 0.3.0 |

Network types: `98` LAN, `99` WLAN, `106` Ethernet, `105` cellular (unknown), mobile
codes `1`–`42` as in Android `TelephonyManager` (e.g. `13` LTE, `20` NR). `97` (CLI) is
rejected by the Control Server.

### Events

| Event | Fields |
|---|---|
| `RmbtEvent.Server` | `name` of the measurement server and `provider`, the operator/ISP the Control Server resolved from the client's IP (`"Tcell"`, or `null`; since 0.3.0), once, before `INIT` (since 0.2.0) |
| `RmbtEvent.Phase` | `phase`: `INIT`, `DOWN_PRETEST`, `PING`, `DOWNLOAD`, `UP_PRETEST`, `UPLOAD`, `SUBMIT` |
| `RmbtEvent.Ping` | after each ping of `PING`: `fraction` of the pings done, `medianMs` so far (the result's `pingMs` after the last; since 0.2.0) |
| `RmbtEvent.Progress` | `phase`, `fraction` 0..1, `mbps` (live, ~10 per second) |
| `RmbtEvent.Finished` | `result` |
| `RmbtEvent.Failed` | `error` |

### `RmbtResult`

| Field | Meaning |
|---|---|
| `testUuid` | Test id on the Control Server |
| `openTestUuid` | Public id (`O…`) for open-data links |
| `clientUuid` | Client id to persist and reuse |
| `downloadMbps`, `uploadMbps` | Mbit/s |
| `pingMs` | Median of server-measured round trips |
| `serverName` | Measurement server name |
| `provider` | Operator/ISP resolved by the Control Server from the client's IP, or `null` (since 0.3.0); the only operator name on iOS 16.4+ |

**The operator before a test:** `client.provider()` (Kotlin `suspend`, Swift `try await client.provider()`, JS
`await client.provider()`) asks the Control Server's `/ip` for the same operator/ISP, e.g. for a start screen; it
uses `RmbtConfig.clientUuid` when set and registers no client. Since 0.3.0.

### How a test runs

1. `POST /settings` registers the client (skipped when `clientUuid` is set).
2. `POST /testRequest` returns a token, measurement server, threads, duration and pings.
3. RMBT over n connections: handshake, ~2 s download pretest (picks chunk size), pings,
   download, upload pretest, upload.
4. `POST /result` stores speeds, pings and per-thread speed samples.

Speed per the RMBT spec: bytes of all threads at t* (earliest thread finish, slower
threads interpolated) divided by t*.

---

## 5. Backend requirements

- Open-RMBT Control Server and `rmbtd` reachable from the client (public IP or VPN).
  The address in `test_server.web_address` must be reachable by clients.
- Browsers: `rmbtd -w` (WebSocket). A page served over HTTPS needs the encrypted
  measurement port (`wss://`), otherwise the browser blocks mixed content.
- Control Server CORS (`CONTROL_ALLOWED_ORIGIN`) must allow the web origin. Production currently allows only `https://speedtest.tojiktelecom.tj`; other sites get a 403 preflight until added there.
- Local stack: `../local-speedtest` (`docker compose up -d`), Control Server on
  `:18080`, `rmbtd` on `:18081` (plain) and `:18082` (TLS).

---

## 6. Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `Could not resolve tj.zehn.rmbt:rmbt-sdk` | Missing `maven("https://hadamot.github.io/zehn-speedtest-sdk/maven")` or version below 0.1.2 |
| `401` from `*.pkg.github.com` | GitHub Packages mirror needs a `read:packages` token; use the tokenless sources instead |
| `Connection refused` to measurement server | Wrong `test_server.web_address` (e.g. stale `HOST_IP`); fix the backend or set `measurementHost` |
| `control server: SQL Error requesting from database.` on submit | Backend DB misses `interpolate_radio_signal_location_v2`; fix the database |
| `No enum constant ... NetworkGroupType.CLI` | `networkType = 97` is not supported; use 98/99/mobile codes |
| `Upload invalid` / `Download insane` | Measured 0 or impossible speed; check connectivity to `rmbtd` |
| `rmbtd` container exits with 139 | Old `rmbtd` crashes on large WebSocket chunks; the SDK caps them at 32 KiB, update `rmbtd` |

---

## 7. Development

Requirements: JDK 17+, Android SDK (`local.properties` → `sdk.dir=...`), macOS + Xcode
for iOS frameworks (Linux compiles iOS sources to klibs only).

```bash
./gradlew :rmbt-sdk:jvmTest :rmbt-sdk:jsNodeTest             # unit tests
./gradlew :rmbt-sdk:bundleAndroidMainAar                       # AAR
./gradlew :rmbt-sdk:jsBrowserProductionLibraryDistribution     # npm package
./gradlew :rmbt-sdk:assembleRmbtSdkReleaseXCFramework          # iOS (macOS)
```

Tests against a live backend are skipped unless the environment is set:

```bash
RMBT_IT_CONTROL=http://localhost:18080/RMBTControlServer RMBT_IT_HOST=localhost \
RMBT_IT_TRANSPORT=TCP ./gradlew :rmbt-sdk:jvmTest --tests '*EndToEndTest*' --rerun
```

iOS screens (`ui-ios/`, Swift package `RmbtSdkUI`) against the locally built core:

```bash
./gradlew :rmbt-sdk:assembleRmbtSdkReleaseXCFramework
xcodebuild -scheme RmbtSdk-Package \
  -destination 'platform=iOS Simulator,name=iPhone 17' test      # unit tests
# + TEST_RUNNER_RMBT_E2E=1: a real test against the default backend
# + TEST_RUNNER_RMBT_SNAPSHOTS=/tmp/shots: renders the screens to PNG (en/ru/tg, dark, large text)
```

Layout (`core/src`): `commonMain` (protocol, measurement, control client, `RmbtClient`),
`socketMain` (TCP/TLS for JVM and Android; plain TCP only on iOS), `jsMain` (browser/Node WebSocket, JS API),
platform folders for defaults.

---

## 8. Release

```bash
gh workflow run release -R Hadamot/zehn-speedtest-sdk -f version=0.3.0
```

The workflow builds the XCFramework on macOS, writes its URL and checksum into
`Package.swift`, commits `build: release <version>`, tags `v<version>`, creates the GitHub
Release, then publishes Maven artifacts to the `gh-pages` branch (served by GitHub Pages) and
GitHub Packages, attaches `speedtest-sdk-<version>.tgz` to the Release and publishes npm to GitHub Packages.
Versions are immutable: publish a new version for every change.

---

## 9. Limitations

- Not implemented: QoS tests (DNS, ports, traceroute, VoIP), location tracking during the test
  (one fix per test, as the host's `RmbtLocationSource` gives it), automatic network type detection.
- Cells and signals are sent only with a mobile test, and only on Android (iOS gives apps no cells) or from the
  host's own `RmbtRadioSource`; there is no coverage measurement outside a test.
- TLS to measurement servers accepts any certificate on JVM/Android (self-signed
  servers); iOS tests over a secure WebSocket with system trust.
- WebSocket chunks are capped at 32 KiB for `rmbtd` compatibility.

---

## License

[Apache License 2.0](LICENSE).
