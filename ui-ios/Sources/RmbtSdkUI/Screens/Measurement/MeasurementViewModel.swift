import Foundation

/// A live speed point of the running download or upload, for the chart.
struct SpeedPoint: Equatable {
    let fraction: Double
    let mbps: Double
}

/// How a test ended.
enum MeasurementOutcome: Equatable {
    case finished(TestRecord)
    case failed
}

/// What the test screen shows.
struct MeasurementUiState: Equatable {
    var step: TestStep = .connecting
    /// Progress of the current step, 0...1.
    var stepFraction: Double = 0
    /// Live speed of the running download or upload.
    var liveMbps: Double = 0
    var downloadMbps: Double?
    var uploadMbps: Double?
    /// The core reports the ping only with the result.
    var pingMs: Double?
    /// The operator/ISP the Control Server resolved from the client's IP, once it has answered.
    var provider: String?
    var chart: [SpeedPoint] = []
    var outcome: MeasurementOutcome?

    /// "54" of "54 %": the whole test.
    var totalPercent: Int {
        let range = step.percentRange
        return Int(range.lowerBound + (range.upperBound - range.lowerBound) * stepFraction)
    }

    /// Filled part of the progress gauge, 0...1.
    var progressGauge: Double {
        let range = step.gaugeRange
        return range.lowerBound + (range.upperBound - range.lowerBound) * stepFraction
    }

    var speedGauge: Double { SpeedGauge.value(mbps: liveMbps) }

    /// Download and upload show their live speed and gauge; connecting and ping don't.
    var isTransferring: Bool { step == .download || step == .upload }
}

/// Runs one test for the test screen. The view starts it with `.task` (re-entry is ignored); leaving the screen
/// cancels the task and with it the test.
@MainActor
final class MeasurementViewModel: ObservableObject {

    @Published private(set) var state = MeasurementUiState()

    /// The network when the test started; stored with the test.
    let network: NetworkState
    /// The operator the start screen knew for this network, shown until the Control Server answers.
    private let knownProvider: String?

    private let engine: SpeedTestEngine
    private let store: TestRecordSink
    private let locate: @MainActor () async -> LocationFix?
    private let sendLocation: () -> Bool
    private let uptime: () -> TimeInterval
    private let now: () -> Date
    private var isRunning = false
    private var ticker: Task<Void, Never>?

    /// - Parameters:
    ///   - provider: the operator already known for `network` (the start screen's), shown until the server answers.
    ///   - locate: the device location or nil, asked once while the test runs; sent with the test
    ///     (`RmbtUiConfig.sendLocation`) and kept in the history.
    ///   - sendLocation: whether the location goes to the Control Server, read when the test starts.
    ///   - uptime: monotonic clock for the progress by time, in seconds.
    ///   - now: wall clock for the stored test time.
    init(
        network: NetworkState,
        engine: SpeedTestEngine,
        store: TestRecordSink,
        provider: String? = nil,
        locate: @escaping @MainActor () async -> LocationFix? = { nil },
        sendLocation: @escaping () -> Bool = { RmbtUI.config.sendLocation },
        uptime: @escaping () -> TimeInterval = { ProcessInfo.processInfo.systemUptime },
        now: @escaping () -> Date = Date.init
    ) {
        self.network = network
        self.engine = engine
        self.store = store
        self.knownProvider = provider
        self.locate = locate
        self.sendLocation = sendLocation
        self.uptime = uptime
        self.now = now
    }

    func run() async {
        guard !isRunning else { return }
        isRunning = true
        // Two tests at once would share the connection and both measure less: the user's test goes first.
        BackgroundRuns.shared.foregroundStarted()
        defer {
            isRunning = false
            ticker?.cancel()
            BackgroundRuns.shared.foregroundEnded()
        }
        state = MeasurementUiState(provider: knownProvider)
        enter(.connecting)
        // Looked up next to the test: the core takes the fix once there is one, usually before the result.
        let feed = LocationFeed()
        let location = Task { [locate] () -> LocationFix? in
            let fix = await locate()
            feed.update(fix)
            return fix
        }
        defer { location.cancel() }
        var settings = SpeedTestSettings.current(clientUuid: store.clientUuid, network: network)
        if sendLocation() { settings.location = feed }
        do {
            let result = try await engine.run(settings) { [weak self] event in self?.handle(event) }
            ticker?.cancel()
            let fix = await LocationWait.value(of: location, waitingAtMost: Self.locationWait)
            finish(with: result, location: fix?.point)
        } catch {
            ticker?.cancel()
            // Leaving the screen cancels the test; the core then fails with its own cancellation error.
            guard !Task.isCancelled, !(error is CancellationError) else { return }
            state.outcome = .failed
        }
    }

    private func handle(_ event: SpeedTestEvent) {
        switch event {
        case .phase(let phase):
            switch phase {
            // The last live value stays as the result of the step until the test ends.
            case .upPretest where state.liveMbps > 0:
                state.downloadMbps = state.liveMbps
            case .submit:
                state.stepFraction = 1
                if state.liveMbps > 0 { state.uploadMbps = state.liveMbps }
            default:
                break
            }
            let step = TestStep(phase)
            if step != state.step { enter(step) }
        case let .progress(phase, fraction, mbps):
            // Pretests report progress too; only the download and upload are shown.
            guard phase == .download || phase == .upload, TestStep(phase) == state.step else { return }
            state.stepFraction = min(max(fraction, 0), 1)
            state.liveMbps = mbps
            if phase == .download { state.downloadMbps = mbps } else { state.uploadMbps = mbps }
            state.chart.append(SpeedPoint(fraction: state.stepFraction, mbps: mbps))
        case .provider(let provider):
            state.provider = provider
        }
    }

    /// The core reports progress only while it transfers data; connecting and the pings advance by time,
    /// up to 95 %, so the gauge keeps moving.
    private func enter(_ step: TestStep) {
        ticker?.cancel()
        state.step = step
        state.stepFraction = 0
        state.liveMbps = 0
        state.chart = []
        guard let expected = step.expectedDuration else { return }
        let start = uptime()
        ticker = Task { [weak self] in
            while !Task.isCancelled {
                guard let self, self.state.step == step else { return }
                self.state.stepFraction = min((self.uptime() - start) / expected, Self.timedProgressMax)
                try? await Task.sleep(nanoseconds: Self.tickNanos)
            }
        }
    }

    private func finish(with result: SpeedTestResult, location: GeoPoint?) {
        store.clientUuid = result.clientUuid
        let record = TestRecord(result: result, network: network, time: now(), location: location, knownProvider: state.provider)
        store.add(record)
        state.step = .upload
        state.stepFraction = 1
        state.liveMbps = 0
        state.downloadMbps = result.downloadMbps
        state.uploadMbps = result.uploadMbps
        state.pingMs = result.pingMs
        state.outcome = .finished(record)
    }

    private static let tickNanos: UInt64 = 100_000_000
    private static let timedProgressMax = 0.95
    static let locationWait: TimeInterval = 3
}

/// The test takes far longer than a location fix; a missing one never holds the result back for long.
enum LocationWait {
    static func value(of task: Task<LocationFix?, Never>, waitingAtMost seconds: TimeInterval) async -> LocationFix? {
        let timeout = Task {
            try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
            task.cancel()
        }
        defer { timeout.cancel() }
        return await task.value
    }
}
