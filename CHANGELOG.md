# Changelog

## 0.4.0 (unreleased)

### Core (`rmbt-sdk`, Swift `RmbtSdk`)

- **Cell towers go with the result:** `/result` now carries `radioInfo` (cells and signals, as open-rmbt-control
  reads them) and `telephony_network_operator` / `_name`, `telephony_network_sim_operator` / `_name` ("436-05"), so
  the server fills `radio_cell` / `radio_signal` and the test's cell, area code, band and signal; before, SDK tests
  had none. New `RmbtConfig.radio: RmbtRadioSource?` (`RmbtRadio`, `RmbtCell`, `RmbtCellSignal`,
  `RmbtCellTechnology`), read when the test is requested, every second while it runs and before the result is
  sent; a failing source sends no cells. Sent only with a mobile network type, whose signals keep the test's type
  (HSPA+, 5G NSA). Swift: `RmbtConfig(…)` with every argument now takes `radio:` too (pass `nil`).

### Android UI (`rmbt-sdk-ui`)

- **The cells of the data SIM** (`getAllCellInfo`, refreshed with `requestCellInfoUpdate` on Android 10+) are sent
  with every mobile test of the screens and in the background, with `ACCESS_FINE_LOCATION` (and
  `ACCESS_BACKGROUND_LOCATION` in the background), as the location is (`RmbtUiConfig.sendLocation`). The background
  log says how many cells a test sent, or why none.

## 0.3.4 (2026-12-16)

### Android UI (`rmbt-sdk-ui`) and iOS UI (`RmbtSdkUI`)

- **A test the server asks for:** a push `{"rmbt": "test", "rmbt_id": "<id>"}` (Android: FCM data message to
  `RmbtBackground.handleMessage`; iOS: silent push to `RmbtBackground.handleNotification`) runs a background test now
  on every device that can (tests on, background location allowed, a network), in any hour and apart from the
  schedule, which goes on as before. The same `rmbt_id` twice runs one test, and requests test at most once every 15
  minutes. New constants `MESSAGE_TEST` / `MESSAGE_ID_KEY` (Swift `messageTest` / `messageIdKey`). Hosts that already
  pass the wake-up push on need no change.

### Core (`rmbt-sdk`, Swift `RmbtSdk`)

- **The device goes with the result:** `/result` now carries `model`, `device`, `product`, `os_version` and
  `api_level`, as the NetCheck apps send them (Android `Build.MODEL` "SM-S916B", iOS "iPhone18,2"), so the server's
  statistics show the device; before, SDK tests had none. New optional `ClientInfo` fields, filled by
  `Platform.clientInfo` on Android and iOS. Swift: `ClientInfo(…)` takes them too (`nil` sends none).

### Android UI (`rmbt-sdk-ui`)

- **The mobile generation without `READ_PHONE_STATE`:** 2G/3G/4G/5G (and 5G NSA) is read from the display info on
  Android 12+ and from the serving cells on Android 10–11, so the test is sent with its network type (13 LTE, 41 5G
  NSA, …) instead of "any mobile network" (105) in apps without the permission; the screens and the history show it
  too. Background tests listen for the display info for up to a second first. The values are the data SIM's.
- **Fix: the test stopped after about 10 seconds on Xiaomi phones.** HyperOS stops the test's job early and says the
  user stopped it, and the SDK then cancelled the test and closed its screen. A job stopped while the test screen is
  open now leaves the test running; only a stop from Task Manager with the screen closed still cancels it. Logcat
  (tag `RmbtSdk`) says why the job stopped.

### iOS UI (`RmbtSdkUI`)

- **Fix: the test's numbers showed doubled.** The percent and the live speed faded from the old value into the
  new one on every update, so two numbers overlapped most of the time ("1909" for 100 %). They now change at once;
  only the gauges' arcs still move smoothly.
- **Fix: the history's title cut to "И…" on iOS 26.** The title next to the back button sat in a glass button as
  wide as that button; it now shows in full, without the glass.

## 0.3.3 (2026-12-08)

### Android UI (`rmbt-sdk-ui`)

- **Background tests need the background location permission:** no test starts without `ACCESS_FINE_LOCATION` or
  `ACCESS_COARSE_LOCATION` and, on Android 10+, `ACCESS_BACKGROUND_LOCATION` (before, it ran without a location).
  The host app asks for them; the SDK doesn't. The part of the hours stays untested, so a later check in it tests
  once they are given; the log says why it waited.
- **Fix: no location permission seen as given before Android 10.** The background check counted any app as
  allowed to get the location there, even one without a location permission.

### iOS UI (`RmbtSdkUI`)

- **Background tests need "Always" access to the location:** no test starts without it (before, it ran without a
  location). The host app asks for it; the SDK doesn't. The part of the hours stays untested, so a later task or push
  in it tests once it is given; the log says why it waited.

## 0.3.0 (2026-12-07)

### Core (`rmbt-sdk`, Swift `RmbtSdk`, npm)

- **The operator from the Control Server:** `RmbtEvent.Server.provider` and `RmbtResult.provider`, the
  operator/ISP the server resolved from the client's IP (`/testRequest` `"provider"`, e.g. "Tcell"), or null.
  iOS no longer tells apps the carrier name (since iOS 16.4), so it is the only operator name there. JS:
  `onServer(name, provider)`, `RmbtWebResult.provider`.
- **The operator before a test:** `RmbtClient.provider()` (JS `RmbtWebClient.provider()`) asks the Control
  Server's `/ip` for the operator/ISP of the device's IP, the same one the test gets, e.g. for a start screen.
- **The location, as NetCheck sends it:** `RmbtConfig.location`, an `RmbtLocationSource` the core asks for the
  device's latest `RmbtLocation` when it requests the test (`location` of `/testRequest`) and before it sends the
  result (`geoLocations` of `/result`: latitude, longitude, time, accuracy, altitude, bearing, speed, provider,
  mock); the server keeps the last fix as the place of the test. Fixes the server can't place (0/0, out of range,
  no time) and a failing source send none; the test goes on.
- **The current language:** `Platform.clientInfo` reads the language each time instead of once per process, so
  a language picked while the app runs reaches the Control Server (its texts follow it).
- **Fix (Android): TLS tests in apps with a network security config.** When the host app's
  `network_security_config` has a `<domain-config>`, every encrypted test failed at the handshake
  (`CertificateException: Domain specific configurations require that hostname aware checkServerTrusted… is used`):
  ktor checked the certificate without the host name. The check now goes through
  `X509TrustManagerExtensions` with the server's host, so the app's own rules apply to the measurement servers too.
- **Fix: a slow Control Server no longer loses the test.** Its requests had no timeouts of their own, so each
  engine's default applied (OkHttp on Android: 10 s per read), and a `/result` the server took longer to answer
  failed the finished test with `SocketTimeoutException`. Control Server requests now wait up to 60 s for data
  (15 s to connect, 90 s in all); the measurement itself is unchanged.

### Android UI (`rmbt-sdk-ui`)

- **The location goes to the Control Server** with every test, as in NetCheck, when the user granted a location
  permission (fused location provider: time, accuracy, altitude, bearing, speed, provider, mock flag), looked up
  next to the test. `RmbtUiConfig(sendLocation = false)` turns it off; the history keeps the point either way.
  Background tests send it only when the host holds `ACCESS_BACKGROUND_LOCATION`, and keep it with `keepInHistory`.
- Without a Wi-Fi name (location permission) or an operator name (SIM), the test screen, the result, the
  history and the shared result name the network by the operator the Control Server resolved.
- The test sends the language of the screen that starts it (the host's `wrapContext` or the app's own pick),
  not the system's.
- **Scheduled background tests:** `RmbtBackground.enable(context, RmbtBackgroundConfig(...))` runs 3 tests a day
  between 8:00 and 23:00, one in each of 8–13, 13–18 and 18–23 at a random moment per device (a WorkManager job
  checks the schedule hourly; any network, no screen, tagged `<tag>-background`, out of the history by default);
  `disable`, `isEnabled`. `RmbtBackground.handleMessage(context, data)` from the host's `FirebaseMessagingService`
  runs the current part's missed test at once on a high-priority data message `{"rmbt": "wake"}`, for an app
  Android has stopped running in the background. Every check, test, result and push is logged to logcat (tag
  `RmbtSdk.Background`) and kept on the device: `RmbtBackground.log(context)`, `clearLog`. The SDK now depends on
  `androidx.work:work-runtime-ktx`.

### iOS UI (`RmbtSdkUI`)

- **The location goes to the Control Server** with every test, as in NetCheck, when the user allowed it (provider
  "gps" or "network" from the vertical accuracy, as NetCheck tells them). `RmbtUiConfig(sendLocation: false)`
  turns it off; the history keeps the point either way. Background tests send it only with "Always" access.
- The network is named by the operator the Control Server resolved (iOS gives apps neither the carrier nor the
  Wi-Fi name): on the test screen once the server has answered, on the result ("4G" over "Tcell"), in the
  history and in the shared result ("4G · Tcell").
- The start screen names the network by the operator the Control Server resolves from the device's IP (`/ip`),
  asked again when the network changes ("4G" over "Tcell", "Wi-Fi" over the ISP); the test screen shows it
  until the test's own answer.
- The test sends the screens' language (`RmbtUiConfig.language`, else the system's choice), not the system's.
- **Scheduled background tests:** `RmbtBackground.register()` (every launch), `enable(_:)`, `disable()`: up to 3
  tests a day between 8:00 and 23:00, one per part at a random moment per device, run when iOS gives a background
  app refresh task (`BGAppRefreshTask`, about 30 s; 5 s per direction). `handleNotification(_:)` runs the missed
  test on a silent push `"rmbt": "wake"`. Logged to the unified log and kept on the device: `log()`, `clearLog()`.
  The host lists `tj.zehn.rmbt.background` in `BGTaskSchedulerPermittedIdentifiers` and adds the `fetch` (and
  `remote-notification`) background modes.
- **Privacy manifest** `PrivacyInfo.xcprivacy`: no tracking, the client UUID (device ID, not linked), the precise
  location of the test (not linked, app functionality), the `UserDefaults` and system uptime API reasons.

## 0.2.0 (2026-11-30)

### Core (`rmbt-sdk`, Swift `RmbtSdk`, npm)

- **New events** `RmbtEvent.Server(name)` and `RmbtEvent.Ping(fraction, medianMs)`: the measurement server
  once the Control Server has picked it (before `INIT`), and after each ping the share of the pings done and
  the median so far (the result's `pingMs` after the last one).
  - **Breaking for Kotlin:** a `when (event)` over `RmbtEvent` used as an expression or without `else` no
    longer compiles until it handles (or ignores) `Server` and `Ping`.
  - Swift (`as?` casts) is unaffected; the events can be read as `RmbtEventServer` / `RmbtEventPing`.
  - JS: `RmbtWebClient.start(onPhase, onProgress, onServer?, onPing?)`, the new callbacks are optional.
- **TLS checks the certificate:** the measurement server's certificate is checked against the platform's
  trusted CAs and the host name. Before, any certificate was accepted, which Google Play rejects as an unsafe
  `X509TrustManager`. A server with a self-signed certificate no longer works over TLS.
- `RmbtClient.close()`; `RmbtConfig.toString()` no longer prints the API key; the protocol and transport
  types are internal.

### Android UI (`rmbt-sdk-ui`)

- The test runs in a JobScheduler job (user-initiated data transfer job on Android 14+, no foreground
  service, nothing to declare in Play Console) with a notification (progress, "Cancel", the result) and ends
  with the app in the background or the screen off. The SDK declares `RUN_USER_INITIATED_JOBS` and
  `POST_NOTIFICATIONS`, and asks for the notification permission on "Start" (Android 13+;
  `RmbtUiConfig.requestNotificationPermission`).
- The test screen shows the server and the ping while the test runs; connecting and the pings show real
  progress.
- The mobile generation (2G…5G) when the host app holds `READ_PHONE_STATE`: start, test and result screens,
  history (stored as `technology`, the same key as the iOS SDK) and the network type sent with the test.
