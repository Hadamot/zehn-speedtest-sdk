import Foundation

/// How a background test ended.
enum BackgroundOutcome: Equatable {
    case finished(SpeedTestResult)
    case failed(String)
    /// Not run, or stopped: by a test the user started, or by iOS when its time was up.
    case skipped(String)
}

/// One background test, with the host's `RmbtUI.config` and the client UUID of the SDK's screens, so the server
/// sees one client. Run by ``RmbtBackground``; the real dependencies come from there, tests pass fakes.
@MainActor
final class BackgroundTest {

    /// Seconds of the download and of the upload: iOS gives a background task or a push about 30 seconds, which a
    /// test with the server's usual 7 s each doesn't fit with its pretests and pings.
    static let durationSec: Int32 = 5

    /// The longest the history waits for a location after the test: iOS gives the task about 30 seconds.
    static let locationWait: TimeInterval = 3

    static let noLocationPermission = "no permission to get the location in the background"

    private let engine: SpeedTestEngine
    private let store: TestRecordSink
    private let network: () async -> NetworkState
    private let markRun: () -> Void
    private let now: () -> Date
    private let log: (String) -> Void
    private let runs: BackgroundRuns
    private let locate: @MainActor () async -> LocationFix?
    private let sendLocation: () -> Bool
    private let locationAllowed: () -> Bool

    /// - Parameters:
    ///   - markRun: records that the test of the current part of the hours starts; a failed test counts too, so a
    ///     failing server is tried again in the next part, not on every wake-up.
    ///   - log: the steps, for ``BackgroundLog``; the outcome is the caller's to log.
    ///   - runs: the process's tests, ``BackgroundRuns/shared`` when nil; tests pass their own.
    ///   - locate: the device location or nil, looked up next to the test; nil without "Always" access. Sent with
    ///     the test (`RmbtUiConfig.sendLocation`), kept with ``RmbtBackgroundConfig/keepInHistory``.
    ///   - sendLocation: whether the location goes to the Control Server, read when the test starts.
    ///   - locationAllowed: whether the app may get the location in the background ("Always" access,
    ///     ``LocationSource/allowedInBackground``); without it no test starts and the part of the hours stays untested,
    ///     so a later run in it tests once the access is given.
    init(
        engine: SpeedTestEngine,
        store: TestRecordSink,
        network: @escaping () async -> NetworkState,
        markRun: @escaping () -> Void,
        now: @escaping () -> Date = Date.init,
        log: @escaping (String) -> Void = { _ in },
        runs: BackgroundRuns? = nil,
        locate: @escaping @MainActor () async -> LocationFix? = { nil },
        sendLocation: @escaping () -> Bool = { RmbtUI.config.sendLocation },
        locationAllowed: @escaping () -> Bool = { true }
    ) {
        self.engine = engine
        self.store = store
        self.network = network
        self.markRun = markRun
        self.now = now
        self.log = log
        // Resolved here, on the main actor: a default argument is evaluated in the caller's context.
        self.runs = runs ?? .shared
        self.locate = locate
        self.sendLocation = sendLocation
        self.locationAllowed = locationAllowed
    }

    func run(_ config: RmbtBackgroundConfig, tag: String) async -> BackgroundOutcome {
        if runs.foregroundActive { return .skipped("a test of the screens is running") }
        guard !runs.isRunning else { return .skipped("another background test is running") }
        guard locationAllowed() else { return .skipped(Self.noLocationPermission) }
        let network = await network()
        guard network.isConnected else { return .skipped("offline") }
        if runs.foregroundActive { return .skipped("a test of the screens is running") }
        let started = now()
        markRun()
        let sendLocation = sendLocation()
        // Looked up only when something takes it; cancelled with the test, it never holds the task back.
        let feed = LocationFeed()
        let location: Task<LocationFix?, Never>? = sendLocation || config.keepInHistory
            ? Task { [locate] in
                let fix = await locate()
                feed.update(fix)
                return fix
            }
            : nil
        defer { location?.cancel() }
        var settings = SpeedTestSettings.current(clientUuid: store.clientUuid, network: network)
        settings.tag = tag
        settings.durationSec = Self.durationSec
        if sendLocation { settings.location = feed }
        log(
            "Test starts: \(network.kind?.rawValue ?? "unknown network")\(network.technology.map { " \($0)" } ?? ""), "
                + "server \(settings.controlUrl), tag \(tag), client \(settings.clientUuid ?? "new"), "
                + "language \(settings.language), \(Self.durationSec) s per direction"
        )
        let engine = engine
        let test = Task { try await engine.run(settings) { _ in } }
        runs.started(test)
        defer { runs.ended(test) }
        let result: SpeedTestResult
        do {
            result = try await withTaskCancellationHandler {
                try await test.value
            } onCancel: {
                test.cancel()
            }
        } catch {
            if Task.isCancelled { return .skipped("stopped by iOS: the background time is up") }
            if runs.stoppedByUser(test) { return .skipped("stopped by a test of the screens") }
            return .failed(String(describing: error))
        }
        store.clientUuid = result.clientUuid
        if sendLocation { log(feed.latest != nil ? "Location sent with the test" : "No location to send") }
        if config.keepInHistory {
            var fix: LocationFix?
            if let location { fix = await LocationWait.value(of: location, waitingAtMost: Self.locationWait) }
            store.add(TestRecord(result: result, network: network, time: started, location: fix?.point, knownProvider: nil))
        }
        return .finished(result)
    }

    /// The host's tag with "-background", so the server tells background tests from the user's.
    nonisolated static func backgroundTag(hostTag: String?) -> String {
        hostTag.map { "\($0)-background" } ?? "background"
    }
}

/// The background test of this process, if any: one at a time, and a test the user starts stops it. Two tests at
/// once would share the connection and both measure less.
@MainActor
final class BackgroundRuns {

    static let shared = BackgroundRuns()

    private var current: Task<SpeedTestResult, Error>?
    private var stoppedByUserTest: Task<SpeedTestResult, Error>?
    private var foregroundCount = 0

    var isRunning: Bool { current != nil }

    /// Whether a test of the screens runs.
    var foregroundActive: Bool { foregroundCount > 0 }

    /// A test of the screens starts: it stops the background test and keeps new ones from starting until it ends.
    func foregroundStarted() {
        foregroundCount += 1
        if let current {
            stoppedByUserTest = current
            current.cancel()
        }
    }

    func foregroundEnded() {
        foregroundCount = max(foregroundCount - 1, 0)
    }

    /// Stops the background test, e.g. when the host turns the tests off.
    func cancel() {
        current?.cancel()
    }

    fileprivate func started(_ test: Task<SpeedTestResult, Error>) {
        current = test
        stoppedByUserTest = nil
    }

    fileprivate func ended(_ test: Task<SpeedTestResult, Error>) {
        if current == test { current = nil }
    }

    fileprivate func stoppedByUser(_ test: Task<SpeedTestResult, Error>) -> Bool {
        stoppedByUserTest == test
    }
}
