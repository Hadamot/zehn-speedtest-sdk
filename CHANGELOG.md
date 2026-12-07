# Changelog

## Unreleased (0.3.0)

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
