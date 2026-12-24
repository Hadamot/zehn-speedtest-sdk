import Foundation
import RmbtSdk

/// What the test screen needs from a speed test; ``KmpSpeedTestEngine`` runs the SDK core, tests pass fakes.
@MainActor
protocol SpeedTestEngine {
    /// Runs one test. `onEvent` is called on the main actor, in order, before the result returns. Throws
    /// `CancellationError` when the surrounding task is cancelled.
    func run(_ settings: SpeedTestSettings, onEvent: @escaping @MainActor (SpeedTestEvent) -> Void) async throws -> SpeedTestResult
}

struct SpeedTestSettings: Equatable {
    var controlUrl: String
    var apiKey: String?
    var clientUuid: String?
    var tag: String?
    var networkType: Int32
    /// Language sent to the Control Server ("tg"): the screens' language, so its texts follow the host app's pick.
    var language: String
    /// Seconds of the download and of the upload; nil for the Control Server's (usually 7).
    var durationSec: Int32? = nil
    /// The device's location, sent with the test (`RmbtUiConfig.sendLocation`); nil sends none.
    var location: LocationFeed? = nil
}

extension SpeedTestSettings {
    /// The settings of a test (or an operator lookup) now: the configured server, the screens' language.
    @MainActor
    static func current(clientUuid: String?, network: NetworkState) -> SpeedTestSettings {
        let config = RmbtUI.config
        return SpeedTestSettings(
            controlUrl: config.controlUrl,
            apiKey: config.apiKey,
            clientUuid: clientUuid,
            tag: config.tag,
            networkType: (network.kind ?? .other).rmbtNetworkType,
            language: L10n.languageCode
        )
    }
}

enum SpeedTestEvent: Equatable {
    case phase(SpeedTestPhase)
    /// `fraction` of the running download or upload, its live speed.
    case progress(SpeedTestPhase, fraction: Double, mbps: Double)
    /// The operator/ISP the Control Server resolved from the client's IP ("Tcell"), before the measurement. iOS
    /// doesn't tell apps the carrier name (`CTCarrier` returns "--" since iOS 16.4), so this is the only one.
    case provider(String)
}

struct SpeedTestResult: Equatable {
    var testUuid: String
    var openTestUuid: String?
    var clientUuid: String
    var downloadMbps: Double
    var uploadMbps: Double
    var pingMs: Double
    var serverName: String
    /// The operator/ISP the Control Server resolved from the client's IP; nil when it doesn't know it.
    var provider: String? = nil
}

/// The SDK core (`RmbtClient`). Its callbacks arrive on a background thread; they are moved to the main
/// queue, which keeps their order, and the result follows the last event the same way.
@MainActor
struct KmpSpeedTestEngine: SpeedTestEngine {

    func run(_ settings: SpeedTestSettings, onEvent: @escaping @MainActor (SpeedTestEvent) -> Void) async throws -> SpeedTestResult {
        let client = Self.client(for: settings)
        // A client per test, closed with it: it owns the sockets' selector and an HTTP client.
        defer { client.close() }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                client.run(
                    onEvent: { event in
                        guard let event = Self.map(event) else { return }
                        DispatchQueue.main.async { MainActor.assumeIsolated { onEvent(event) } }
                    },
                    completionHandler: { result, error in
                        let outcome: Result<SpeedTestResult, Error> = result.map { .success(Self.map($0)) }
                            ?? .failure(error ?? CancellationError())
                        DispatchQueue.main.async { continuation.resume(with: outcome) }
                    }
                )
            }
        } onCancel: {
            client.cancel()
        }
    }

    private static func client(for settings: SpeedTestSettings) -> RmbtClient {
        // Read per call: the core's platform info is the system language, the screens may be in another one.
        let platformInfo = Platform.shared.clientInfo
        let clientInfo = ClientInfo(
            platform: platformInfo.platform,
            type: platformInfo.type,
            language: settings.language,
            timezone: platformInfo.timezone,
            model: platformInfo.model,
            device: platformInfo.device,
            product: platformInfo.product,
            osVersion: platformInfo.osVersion,
            apiLevel: platformInfo.apiLevel
        )
        return RmbtClient(config: RmbtConfig(
            controlUrl: settings.controlUrl,
            apiKey: settings.apiKey,
            clientUuid: settings.clientUuid,
            // WebSocket on iOS: the core can't do TLS over TCP sockets on Kotlin/Native.
            transport: Platform.shared.defaultTransport,
            threads: nil,
            durationSec: settings.durationSec.map { KotlinInt(int: $0) },
            tag: settings.tag,
            networkType: settings.networkType,
            clientInfo: clientInfo,
            measurementHost: nil,
            location: settings.location.map(CoreLocationSource.init),
            // iOS tells apps no cells.
            radio: nil
        ))
    }

    private nonisolated static func map(_ event: RmbtEvent) -> SpeedTestEvent? {
        if let event = event as? RmbtEventPhase, let phase = SpeedTestPhase(rawValue: event.phase.name) {
            return .phase(phase)
        }
        if let event = event as? RmbtEventProgress, let phase = SpeedTestPhase(rawValue: event.phase.name) {
            return .progress(phase, fraction: event.fraction, mbps: event.mbps)
        }
        if let event = event as? RmbtEventServer, let provider = event.provider {
            return .provider(provider)
        }
        // Finished and Failed come as the result or the error of `run`.
        return nil
    }

    private nonisolated static func map(_ result: RmbtResult) -> SpeedTestResult {
        SpeedTestResult(
            testUuid: result.testUuid,
            openTestUuid: result.openTestUuid,
            clientUuid: result.clientUuid,
            downloadMbps: result.downloadMbps,
            uploadMbps: result.uploadMbps,
            pingMs: result.pingMs,
            serverName: result.serverName,
            provider: result.provider
        )
    }
}

extension KmpSpeedTestEngine: OperatorLookup {
    func provider(_ settings: SpeedTestSettings) async throws -> String? {
        let client = Self.client(for: settings)
        defer { client.close() }
        return try await withCheckedThrowingContinuation { continuation in
            client.provider { provider, error in
                let outcome: Result<String?, Error> = error.map { .failure($0) } ?? .success(provider)
                DispatchQueue.main.async { continuation.resume(with: outcome) }
            }
        }
    }
}

/// The test's location for the core, read on the core's thread.
private final class CoreLocationSource: NSObject, RmbtLocationSource {
    private let feed: LocationFeed

    init(feed: LocationFeed) {
        self.feed = feed
    }

    func current() -> RmbtLocation? {
        guard let fix = feed.latest else { return nil }
        return RmbtLocation(
            latitude: fix.lat,
            longitude: fix.lon,
            timeMillis: Int64((fix.time.timeIntervalSince1970 * 1000).rounded()),
            accuracy: fix.accuracy.map { KotlinDouble(double: $0) },
            altitude: fix.altitude.map { KotlinDouble(double: $0) },
            bearing: fix.bearing.map { KotlinDouble(double: $0) },
            speed: fix.speed.map { KotlinDouble(double: $0) },
            provider: fix.provider,
            mock: false
        )
    }
}
