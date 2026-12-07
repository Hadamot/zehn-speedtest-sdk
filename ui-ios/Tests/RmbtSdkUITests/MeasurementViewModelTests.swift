import Foundation
import Testing
@testable import RmbtSdkUI

@MainActor
struct MeasurementViewModelTests {

    private let wifi = NetworkState(isConnected: true, kind: .wifi)

    @Test func passesTheStoredClientAndTheNetworkToTheCore() async {
        let engine = FakeEngine(result: .success(.sample))
        let store = FakeSink(clientUuid: "known-client")
        let viewModel = MeasurementViewModel(network: wifi, engine: engine, store: store)

        await viewModel.run()

        #expect(engine.settings?.clientUuid == "known-client")
        #expect(engine.settings?.networkType == 99)
    }

    @Test func sendsNoLocationToTheCoreWhenTheHostTurnedItOff() async throws {
        let engine = FakeEngine(result: .success(.sample))
        let store = FakeSink(clientUuid: nil)
        let viewModel = MeasurementViewModel(
            network: wifi, engine: engine, store: store,
            locate: { LocationFix(lat: 38.56, lon: 68.79, time: Date()) },
            sendLocation: { false }
        )

        await viewModel.run()

        #expect(engine.settings != nil)
        #expect(engine.settings?.location == nil)
        // It stays on the device: the history still has it.
        #expect(try #require(store.records.first).location?.lat == 38.56)
    }

    @Test func tellsGpsFixesFromNetworkOnesAsNetCheckDoes() {
        #expect(LocationFix.provider(verticalAccuracy: 8) == "gps")
        #expect(LocationFix.provider(verticalAccuracy: 900) == "network")
        #expect(LocationFix.provider(verticalAccuracy: -1) == "network")
    }

    @Test func sendsTheScreensLanguageToTheCore() async {
        RmbtUI.configure(RmbtUiConfig(language: "tg"))
        defer { RmbtUI.configure(RmbtUiConfig()) }
        let engine = FakeEngine(result: .success(.sample))
        let viewModel = MeasurementViewModel(network: wifi, engine: engine, store: FakeSink(clientUuid: nil))

        await viewModel.run()

        #expect(engine.settings?.language == "tg")
    }

    @Test func namesTheNetworkByTheOperatorTheServerResolved() async throws {
        var result = SpeedTestResult.sample
        result.provider = "Tcell"
        let engine = FakeEngine(result: .success(result))
        var shown: String?
        engine.events = [.provider("Tcell")]
        let store = FakeSink(clientUuid: nil)
        let viewModel = MeasurementViewModel(network: wifi, engine: engine, store: store)
        engine.afterEvent = { shown = viewModel.state.provider }

        await viewModel.run()

        #expect(shown == "Tcell")
        #expect(try #require(store.records.first).networkName == "Tcell")
    }

    @Test func showsTheStartScreensOperatorUntilTheServerAnswers() async {
        let engine = FakeEngine(result: .success(.sample))
        var before: String?
        var after: String?
        engine.events = [.phase(.initializing), .provider("Tcell")]
        let viewModel = MeasurementViewModel(network: wifi, engine: engine, store: FakeSink(clientUuid: nil), provider: "Babilon-M")
        var seen = 0
        engine.afterEvent = {
            seen += 1
            if seen == 1 { before = viewModel.state.provider } else { after = viewModel.state.provider }
        }

        await viewModel.run()

        #expect(before == "Babilon-M")
        #expect(after == "Tcell")
    }

    @Test func withoutAnOperatorTheNetworkHasNoName() async throws {
        let store = FakeSink(clientUuid: nil)
        let viewModel = MeasurementViewModel(network: wifi, engine: FakeEngine(result: .success(.sample)), store: store)

        await viewModel.run()

        #expect(try #require(store.records.first).networkName == nil)
    }

    @Test func storesTheFinishedTestAndTheAssignedClient() async throws {
        let engine = FakeEngine(result: .success(.sample))
        let store = FakeSink(clientUuid: nil)
        let cellular = NetworkState(isConnected: true, kind: .cellular, technology: "4G")
        let location = LocationFix(lat: 38.56, lon: 68.79, time: Date(timeIntervalSince1970: 1_764_149_990), accuracy: 20)
        let viewModel = MeasurementViewModel(
            network: cellular, engine: engine, store: store,
            locate: { location },
            now: { Date(timeIntervalSince1970: 1_764_150_000) }
        )

        await viewModel.run()

        let record = try #require(store.records.first)
        #expect(store.clientUuid == "assigned-client")
        #expect(record.testUuid == "test-1")
        #expect(record.time == 1_764_150_000_000)
        #expect(record.network == .cellular)
        #expect(record.technology == "4G")
        #expect(record.location == GeoPoint(lat: 38.56, lon: 68.79, accuracy: 20))
        // The same fix went to the core, for the Control Server.
        #expect(engine.settings?.location?.latest == location)
        #expect(viewModel.state.outcome == .finished(record))
        #expect(viewModel.state.pingMs == 18)
        #expect(viewModel.state.totalPercent == 100)
    }

    @Test func showsLiveSpeedAndKeepsTheDownloadOnceTheUploadStarts() async {
        let engine = FakeEngine(result: .success(.sample))
        engine.events = [
            .phase(.initializing),
            .phase(.ping),
            .phase(.download),
            .progress(.download, fraction: 0.5, mbps: 40),
            .progress(.download, fraction: 1, mbps: 44),
            .phase(.upPretest),
            .progress(.upPretest, fraction: 0.5, mbps: 3),
            .phase(.upload),
            .progress(.upload, fraction: 0.4, mbps: 11),
        ]
        var seen: [MeasurementUiState] = []
        let viewModel = MeasurementViewModel(network: wifi, engine: engine, store: FakeSink(clientUuid: nil))
        engine.afterEvent = { seen.append(viewModel.state) }

        await viewModel.run()

        let download = seen[4]
        #expect(download.step == .download)
        #expect(download.liveMbps == 44)
        #expect(download.chart.count == 2)
        let upPretest = seen[6]
        #expect(upPretest.step == .upload)
        #expect(upPretest.downloadMbps == 44)
        // The pretest's progress is not the upload's.
        #expect(upPretest.liveMbps == 0)
        let upload = seen[8]
        #expect(upload.uploadMbps == 11)
        #expect(upload.totalPercent == 82)
    }

    @Test func aFailedTestAsksToRetryAndStoresNothing() async {
        let engine = FakeEngine(result: .failure(NSError(domain: "kotlin", code: 1)))
        let store = FakeSink(clientUuid: nil)
        let viewModel = MeasurementViewModel(network: wifi, engine: engine, store: store)

        await viewModel.run()

        #expect(viewModel.state.outcome == .failed)
        #expect(store.records.isEmpty)
    }

    @Test func aRetryStartsFromTheBeginning() async {
        let engine = FakeEngine(result: .failure(NSError(domain: "kotlin", code: 1)))
        let viewModel = MeasurementViewModel(network: wifi, engine: engine, store: FakeSink(clientUuid: nil))
        await viewModel.run()

        engine.result = .success(.sample)
        await viewModel.run()

        #expect(engine.runs == 2)
        if case .finished = viewModel.state.outcome {} else { Issue.record("expected a finished test") }
    }

    @Test func leavingTheScreenIsNotAnError() async {
        let engine = FakeEngine(result: .failure(CancellationError()))
        let store = FakeSink(clientUuid: nil)
        let viewModel = MeasurementViewModel(network: wifi, engine: engine, store: store)

        await viewModel.run()

        #expect(viewModel.state.outcome == nil)
        #expect(store.records.isEmpty)
    }

    @Test func aMissingLocationDoesNotHoldTheResultBack() async throws {
        let engine = FakeEngine(result: .success(.sample))
        let store = FakeSink(clientUuid: nil)
        let viewModel = MeasurementViewModel(
            network: wifi, engine: engine, store: store,
            // Like LocationSource: no fix for a long time, nil once cancelled.
            locate: {
                try? await Task.sleep(nanoseconds: 60_000_000_000)
                return Task.isCancelled ? nil : LocationFix(lat: 0, lon: 0, time: Date())
            }
        )
        let started = Date()

        await viewModel.run()

        let record = try #require(store.records.first)
        #expect(record.location == nil)
        // Far below the fake fix's 60 s, not close to `locationWait`: the tests share the main actor and run in
        // parallel, so on a slow CI runner the timeout's hop back to it can take several seconds more.
        #expect(Date().timeIntervalSince(started) < 30)
    }
}

@MainActor
private final class FakeEngine: SpeedTestEngine {
    var result: Result<SpeedTestResult, Error>
    var events: [SpeedTestEvent] = []
    var afterEvent: () -> Void = {}
    private(set) var settings: SpeedTestSettings?
    private(set) var runs = 0

    init(result: Result<SpeedTestResult, Error>) {
        self.result = result
    }

    func run(_ settings: SpeedTestSettings, onEvent: @escaping @MainActor (SpeedTestEvent) -> Void) async throws -> SpeedTestResult {
        self.settings = settings
        runs += 1
        for event in events {
            onEvent(event)
            afterEvent()
        }
        return try result.get()
    }
}

@MainActor
private final class FakeSink: TestRecordSink {
    var clientUuid: String?
    private(set) var records: [TestRecord] = []

    init(clientUuid: String?) {
        self.clientUuid = clientUuid
    }

    func add(_ record: TestRecord) {
        records.insert(record, at: 0)
    }
}

private extension SpeedTestResult {
    static let sample = SpeedTestResult(
        testUuid: "test-1", openTestUuid: "O-1", clientUuid: "assigned-client",
        downloadMbps: 45.2, uploadMbps: 12.1, pingMs: 18, serverName: "Dushanbe"
    )
}

@MainActor
struct OperatorSourceTests {

    private let wifi = NetworkState(isConnected: true, kind: .wifi)
    private let cellular = NetworkState(isConnected: true, kind: .cellular, technology: "4G")

    @Test func namesTheNetworkOfTheKindItWasResolvedOn() async {
        let lookup = FakeLookup(answers: [.success("Tcell")])
        let source = OperatorSource(lookup: lookup)

        await source.refresh(for: cellular, clientUuid: "c-1")

        #expect(source.name(for: cellular) == "Tcell")
        #expect(source.name(for: wifi) == nil)
        #expect(source.name(for: .offline) == nil)
        #expect(lookup.settings.first?.clientUuid == "c-1")
    }

    @Test func anotherKindOfNetworkDropsTheOperatorAtOnce() async {
        let lookup = FakeLookup(answers: [.success("Tcell"), .success("Babilon-M")])
        let source = OperatorSource(lookup: lookup)
        await source.refresh(for: cellular, clientUuid: nil)
        var duringLookup: OperatorSource.Known?
        lookup.onCall = { duringLookup = source.known }

        await source.refresh(for: wifi, clientUuid: nil)

        #expect(duringLookup == nil)
        #expect(source.name(for: wifi) == "Babilon-M")
    }

    @Test func aFailedOrEmptyLookupLeavesNoOperator() async {
        let lookup = FakeLookup(answers: [.success("Tcell"), .failure(URLError(.notConnectedToInternet)), .success("Tcell"), .success(nil)])
        let source = OperatorSource(lookup: lookup)

        await source.refresh(for: cellular, clientUuid: nil)
        await source.refresh(for: cellular, clientUuid: nil)
        #expect(source.name(for: cellular) == nil)

        await source.refresh(for: cellular, clientUuid: nil)
        await source.refresh(for: cellular, clientUuid: nil)
        #expect(source.name(for: cellular) == nil)
    }

    @Test func ethernetAndOfflineAskNothing() async {
        let lookup = FakeLookup(answers: [])
        let source = OperatorSource(lookup: lookup)

        await source.refresh(for: NetworkState(isConnected: true, kind: .ethernet), clientUuid: nil)
        await source.refresh(for: .offline, clientUuid: nil)

        #expect(lookup.settings.isEmpty)
    }

    @Test func remembersTheOperatorOfAFinishedTest() {
        let source = OperatorSource(lookup: FakeLookup(answers: []))

        source.remember("Tcell", on: cellular)
        source.remember(nil, on: cellular)

        #expect(source.name(for: cellular) == "Tcell")
    }
}

@MainActor
private final class FakeLookup: OperatorLookup {
    var answers: [Result<String?, Error>]
    var onCall: () -> Void = {}
    private(set) var settings: [SpeedTestSettings] = []

    init(answers: [Result<String?, Error>]) {
        self.answers = answers
    }

    func provider(_ settings: SpeedTestSettings) async throws -> String? {
        self.settings.append(settings)
        onCall()
        return try answers.removeFirst().get()
    }
}
