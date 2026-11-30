# Changelog

## Unreleased (0.2.0)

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
