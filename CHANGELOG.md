# Changelog

## Unreleased (0.3.0)

### Core (`rmbt-sdk`, Swift `RmbtSdk`, npm)

- **The operator from the Control Server:** `RmbtEvent.Server.provider` and `RmbtResult.provider`, the
  operator/ISP the server resolved from the client's IP (`/testRequest` `"provider"`, e.g. "Tcell"), or null.
  iOS no longer tells apps the carrier name (since iOS 16.4), so it is the only operator name there. JS:
  `onServer(name, provider)`, `RmbtWebResult.provider`.
- **The operator before a test:** `RmbtClient.provider()` (JS `RmbtWebClient.provider()`) asks the Control
  Server's `/ip` for the operator/ISP of the device's IP, the same one the test gets, e.g. for a start screen.
- **The current language:** `Platform.clientInfo` reads the language each time instead of once per process, so
  a language picked while the app runs reaches the Control Server (its texts follow it).

### Android UI (`rmbt-sdk-ui`)

- Without a Wi-Fi name (location permission) or an operator name (SIM), the test screen, the result, the
  history and the shared result name the network by the operator the Control Server resolved.
- The test sends the language of the screen that starts it (the host's `wrapContext` or the app's own pick),
  not the system's.

### iOS UI (`RmbtSdkUI`)

- The network is named by the operator the Control Server resolved (iOS gives apps neither the carrier nor the
  Wi-Fi name): on the test screen once the server has answered, on the result ("4G" over "Tcell"), in the
  history and in the shared result ("4G · Tcell").
- The start screen names the network by the operator the Control Server resolves from the device's IP (`/ip`),
  asked again when the network changes ("4G" over "Tcell", "Wi-Fi" over the ISP); the test screen shows it
  until the test's own answer.
- The test sends the screens' language (`RmbtUiConfig.language`, else the system's choice), not the system's.
- **Privacy manifest** `PrivacyInfo.xcprivacy`: no tracking, the client UUID (device ID, not linked), the
  `UserDefaults` and system uptime API reasons. The test location stays on the device and is not declared.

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
