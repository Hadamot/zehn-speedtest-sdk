import Foundation
import Testing
@testable import RmbtSdkUI

struct BackgroundScheduleTests {

    private let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Dushanbe")!
        return calendar
    }()
    private let config = RmbtBackgroundConfig()
    private let seed: UInt64 = 2026

    /// 7 December 2026, `hour`:`minute` in Dushanbe.
    private func at(_ hour: Int, _ minute: Int, day: Int = 7) -> Date {
        calendar.date(from: DateComponents(year: 2026, month: 12, day: day, hour: hour, minute: minute))!
    }

    private func slot(_ hour: Int, _ minute: Int) -> Slot? {
        BackgroundSchedule.slot(at: at(hour, minute), config: config, calendar: calendar)
    }

    @Test func threePartsBetween8And23ByDefault() {
        #expect(slot(7, 59) == nil)
        #expect(slot(8, 0) == Slot(key: 2026120700, start: at(8, 0), end: at(13, 0)))
        #expect(slot(12, 59)?.key == 2026120700)
        #expect(slot(13, 0) == Slot(key: 2026120701, start: at(13, 0), end: at(18, 0)))
        #expect(slot(22, 59) == Slot(key: 2026120702, start: at(18, 0), end: at(23, 0)))
        #expect(slot(23, 0) == nil)
    }

    @Test func theLastPartTakesTheMinutesLeftOver() {
        // 900 minutes in 7 parts: 128 each, 4 left over for the last.
        let config = RmbtBackgroundConfig(testsPerDay: 7)

        #expect(BackgroundSchedule.slot(at: at(22, 59), config: config, calendar: calendar)
            == Slot(key: 2026120706, start: at(20, 48), end: at(23, 0)))
    }

    @Test func eachDeviceHasItsOwnMomentLeavingIOSTimeToBeLate() throws {
        let morning = try #require(slot(8, 0))
        let moments = (1...200).map { BackgroundSchedule.plannedTime(morning, seed: UInt64($0) &* 7919) }

        #expect(moments.allSatisfy { $0 >= morning.start && $0 < morning.end.addingTimeInterval(-BackgroundSchedule.lateness) })
        #expect(Set(moments).count > 190)
        #expect(moments.contains { $0.timeIntervalSince(morning.start) > 3 * 3600 })
        #expect(BackgroundSchedule.plannedTime(morning, seed: 7919) == moments[0])
    }

    @Test func aCheckSaysWhyItDoesntTest() throws {
        let morning = try #require(slot(8, 0))
        let moment = BackgroundSchedule.plannedTime(morning, seed: seed)
        func check(_ now: Date, doneUpTo: Int64 = 0, wake: Bool = false) -> BackgroundSchedule.Decision {
            BackgroundSchedule.check(now: now, config: config, calendar: calendar, seed: seed, doneUpTo: doneUpTo, wake: wake)
        }

        #expect(check(at(6, 0)) == .outsideHours)
        #expect(check(morning.start) == .waiting(morning, until: moment))
        #expect(check(moment) == .due(morning))
        #expect(check(moment, doneUpTo: morning.key) == .alreadyTested(morning))
        #expect(check(morning.start, wake: true) == .due(morning))
        #expect(check(at(6, 0), wake: true) == .outsideHours)
        #expect(BackgroundSchedule.describe(morning, calendar: calendar) == "08:00–13:00")
    }

    @Test func asksForTheMomentOfTheNextPartToTest() throws {
        let morning = try #require(slot(8, 0))
        let afternoon = try #require(slot(13, 0))
        let tomorrow = try #require(BackgroundSchedule.slot(at: at(8, 0, day: 8), config: config, calendar: calendar))
        func next(_ now: Date, doneUpTo: Int64 = 0) -> Date {
            BackgroundSchedule.nextCheck(after: now, config: config, calendar: calendar, seed: seed, doneUpTo: doneUpTo)
        }

        #expect(next(at(6, 0)) == BackgroundSchedule.plannedTime(morning, seed: seed))
        #expect(next(at(9, 0), doneUpTo: morning.key) == BackgroundSchedule.plannedTime(afternoon, seed: seed))
        #expect(next(at(23, 30), doneUpTo: 2026120702) == BackgroundSchedule.plannedTime(tomorrow, seed: seed))
        // The moment has passed and the part is still to test: as soon as possible.
        #expect(next(at(12, 50)) == at(12, 50))
    }

    @Test func thePartsMustLeaveRoomForATest() {
        #expect(RmbtBackgroundConfig.isValid(testsPerDay: 10, fromHour: 8, untilHour: 23))
        #expect(!RmbtBackgroundConfig.isValid(testsPerDay: 11, fromHour: 8, untilHour: 23))
        #expect(!RmbtBackgroundConfig.isValid(testsPerDay: 3, fromHour: 23, untilHour: 8))
        #expect(!RmbtBackgroundConfig.isValid(testsPerDay: 0, fromHour: 8, untilHour: 23))
        #expect(RmbtBackgroundConfig(checkedTestsPerDay: 0, fromHour: 8, untilHour: 23, tag: nil, keepInHistory: false) == nil)
    }
}

@MainActor
struct BackgroundTestTests {

    private let mobile = NetworkState(isConnected: true, kind: .cellular, technology: "4G")
    private let now = Date(timeIntervalSince1970: 1_765_090_800)

    private func newTest(
        engine: FakeBackgroundEngine,
        store: FakeBackgroundSink,
        runs: BackgroundRuns,
        network: NetworkState? = nil,
        marks: Counter = Counter(),
        logged: Lines = Lines(),
        locate: @escaping @MainActor () async -> LocationFix? = { nil },
        sendLocation: Bool = true,
        locationAllowed: Bool = true
    ) -> BackgroundTest {
        let network = network ?? mobile
        return BackgroundTest(
            engine: engine,
            store: store,
            network: { network },
            markRun: { marks.value += 1 },
            now: { now },
            log: { logged.values.append($0) },
            runs: runs,
            locate: locate,
            sendLocation: { sendLocation },
            locationAllowed: { locationAllowed }
        )
    }

    @Test func runsWithTheHostsServerTheScreensClientABackgroundTagAndShortPhases() async throws {
        RmbtUI.configure(RmbtUiConfig(controlUrl: "https://control.example", apiKey: "secret-api-key", tag: "mytelecom-ios", language: "tg"))
        defer { RmbtUI.configure(RmbtUiConfig()) }
        let engine = FakeBackgroundEngine(result: .success(.background))
        let store = FakeBackgroundSink(clientUuid: "client-1")
        let marks = Counter()
        let logged = Lines()

        let outcome = await newTest(engine: engine, store: store, runs: BackgroundRuns(), marks: marks, logged: logged)
            .run(RmbtBackgroundConfig(), tag: "mytelecom-ios-background")

        #expect(outcome == .finished(.background))
        let settings = try #require(engine.settings.first)
        #expect(settings.controlUrl == "https://control.example")
        #expect(settings.apiKey == "secret-api-key")
        #expect(settings.clientUuid == "client-1")
        #expect(settings.tag == "mytelecom-ios-background")
        #expect(settings.networkType == 105)
        #expect(settings.language == "tg")
        #expect(settings.durationSec == 5)
        #expect(marks.value == 1)
        #expect(store.clientUuid == "client-2")
        #expect(store.records.isEmpty)
        #expect(logged.values.count == 2)
        #expect(logged.values.last == "No location to send")
        #expect(!logged.values.contains { $0.contains("secret-api-key") })
    }

    @Test func addsTheTestToTheHistoryWhenAskedNamedByTheOperator() async throws {
        let store = FakeBackgroundSink(clientUuid: nil)

        _ = await newTest(engine: FakeBackgroundEngine(result: .success(.background)), store: store, runs: BackgroundRuns())
            .run(RmbtBackgroundConfig(keepInHistory: true), tag: "background")

        let record = try #require(store.records.first)
        #expect(record.testUuid == "test-1")
        #expect(record.network == .cellular)
        #expect(record.technology == "4G")
        #expect(record.networkName == "Tcell")
        #expect(record.location == nil)
        #expect(record.time == 1_765_090_800_000)
    }

    @Test func sendsTheLocationFoundNextToTheTestAndKeepsItInTheHistoryWhenAsked() async throws {
        let engine = FakeBackgroundEngine(result: .success(.background))
        let store = FakeBackgroundSink(clientUuid: nil)
        let logged = Lines()
        let fix = LocationFix(lat: 38.5598, lon: 68.787, time: now, accuracy: 20, provider: "gps")

        _ = await newTest(engine: engine, store: store, runs: BackgroundRuns(), logged: logged, locate: { fix })
            .run(RmbtBackgroundConfig(keepInHistory: true), tag: "background")

        #expect(try #require(engine.settings.first).location?.latest == fix)
        #expect(try #require(store.records.first).location == GeoPoint(lat: 38.5598, lon: 68.787, accuracy: 20))
    }

    @Test func looksUpNoLocationWhenTheHostSendsNoneAndTheHistoryKeepsNone() async throws {
        let engine = FakeBackgroundEngine(result: .success(.background))
        let lookups = Counter()

        _ = await newTest(
            engine: engine, store: FakeBackgroundSink(clientUuid: nil), runs: BackgroundRuns(),
            locate: {
                lookups.value += 1
                return nil
            },
            sendLocation: false
        ).run(RmbtBackgroundConfig(), tag: "background")

        #expect(try #require(engine.settings.first).location == nil)
        // Started lazily on the main actor: give it the chance it would have taken.
        await Task.yield()
        #expect(lookups.value == 0)
    }

    @Test func skipsWhileTheUserRunsATest() async {
        let runs = BackgroundRuns()
        runs.foregroundStarted()
        let engine = FakeBackgroundEngine(result: .success(.background))
        let marks = Counter()

        let outcome = await newTest(engine: engine, store: FakeBackgroundSink(clientUuid: nil), runs: runs, marks: marks)
            .run(RmbtBackgroundConfig(), tag: "background")

        #expect(outcome == .skipped("a test of the screens is running"))
        #expect(engine.settings.isEmpty)
        #expect(marks.value == 0)
    }

    @Test func skipsOfflineWithoutCountingARun() async {
        let engine = FakeBackgroundEngine(result: .success(.background))
        let marks = Counter()

        let outcome = await newTest(engine: engine, store: FakeBackgroundSink(clientUuid: nil), runs: BackgroundRuns(),
                                    network: .offline, marks: marks)
            .run(RmbtBackgroundConfig(), tag: "background")

        #expect(outcome == .skipped("offline"))
        #expect(engine.settings.isEmpty)
        #expect(marks.value == 0)
    }

    @Test func doesNotStartWithoutTheBackgroundLocationPermissionLeavingThePartUntested() async {
        let engine = FakeBackgroundEngine(result: .success(.background))
        let marks = Counter()

        let outcome = await newTest(engine: engine, store: FakeBackgroundSink(clientUuid: nil), runs: BackgroundRuns(),
                                    marks: marks, locationAllowed: false)
            .run(RmbtBackgroundConfig(), tag: "background")

        #expect(outcome == .skipped("no permission to get the location in the background"))
        #expect(engine.settings.isEmpty)
        #expect(marks.value == 0)
    }

    @Test func aFailedTestCountsAsARunAndKeepsNothing() async {
        let store = FakeBackgroundSink(clientUuid: "client-1")
        let marks = Counter()

        let outcome = await newTest(engine: FakeBackgroundEngine(result: .failure(URLError(.timedOut))), store: store,
                                    runs: BackgroundRuns(), marks: marks)
            .run(RmbtBackgroundConfig(keepInHistory: true), tag: "background")

        guard case .failed = outcome else { Issue.record("expected a failure, got \(outcome)"); return }
        #expect(marks.value == 1)
        #expect(store.clientUuid == "client-1")
        #expect(store.records.isEmpty)
    }

    @Test func aTestTheUserStartsStopsIt() async {
        let runs = BackgroundRuns()
        let engine = FakeBackgroundEngine(result: .success(.background), hangs: true)
        let test = newTest(engine: engine, store: FakeBackgroundSink(clientUuid: nil), runs: runs)
        let running = Task { await test.run(RmbtBackgroundConfig(), tag: "background") }
        while engine.settings.isEmpty { await Task.yield() }

        runs.foregroundStarted()

        #expect(await running.value == .skipped("stopped by a test of the screens"))
        runs.foregroundEnded()
        #expect(!runs.isRunning)
    }

    @Test func iOSEndingTheTaskStopsTheTest() async {
        let engine = FakeBackgroundEngine(result: .success(.background), hangs: true)
        let test = newTest(engine: engine, store: FakeBackgroundSink(clientUuid: nil), runs: BackgroundRuns())
        let running = Task { await test.run(RmbtBackgroundConfig(), tag: "background") }
        while engine.settings.isEmpty { await Task.yield() }

        running.cancel()

        #expect(await running.value == .skipped("stopped by iOS: the background time is up"))
    }

    @Test func oneBackgroundTestAtATime() async {
        let runs = BackgroundRuns()
        let engine = FakeBackgroundEngine(result: .success(.background), hangs: true)
        let first = Task { await newTest(engine: engine, store: FakeBackgroundSink(clientUuid: nil), runs: runs).run(RmbtBackgroundConfig(), tag: "background") }
        while engine.settings.isEmpty { await Task.yield() }

        let second = await newTest(engine: engine, store: FakeBackgroundSink(clientUuid: nil), runs: runs)
            .run(RmbtBackgroundConfig(), tag: "background")

        #expect(second == .skipped("another background test is running"))
        #expect(engine.settings.count == 1)
        first.cancel()
        _ = await first.value
    }

    @Test func theTagWithoutAHostTag() {
        #expect(BackgroundTest.backgroundTag(hostTag: nil) == "background")
        #expect(BackgroundTest.backgroundTag(hostTag: "mytelecom-ios") == "mytelecom-ios-background")
    }
}

struct BackgroundLogTests {

    private func newLog(_ file: URL, now: @escaping () -> Date, mirrored: Lines? = nil) -> BackgroundLog {
        BackgroundLog(file: file, now: now) { warning, message in mirrored?.values.append("\(warning ? "W" : "I") \(message)") }
    }

    private func temporaryFile() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).appendingPathComponent("background.log")
    }

    @Test func oneLinePerEventWithTheTimeAndTheLevelOldestFirst() {
        let file = temporaryFile()
        var time = DateComponents(calendar: .current, year: 2026, month: 12, day: 7, hour: 15, minute: 42, second: 10).date!
        let mirrored = Lines()
        let log = newLog(file, now: { time }, mirrored: mirrored)

        log.info("Background task: test of 13:00–18:00")
        time.addTimeInterval(60)
        log.warn("Test failed", error: URLError(.timedOut))

        let lines = log.lines()
        #expect(lines.count == 2)
        #expect(lines[0] == "2026-12-07 15:42:10 I Background task: test of 13:00–18:00")
        #expect(lines[1].hasPrefix("2026-12-07 15:43:10 W Test failed: "))
        #expect(mirrored.values.count == 2)
        // A new instance, as after a relaunch, reads the same file.
        #expect(newLog(file, now: { time }).lines().count == 2)
    }

    @Test func keepsAboutTheLast500LinesOnOneLineEach() {
        let log = newLog(temporaryFile(), now: Date.init)

        for index in 0..<(BackgroundLog.maxLines + 120) { log.info("line \(index)\nwrapped") }

        let lines = log.lines()
        #expect((BackgroundLog.maxLines...(BackgroundLog.maxLines + 50)).contains(lines.count))
        #expect(lines.last?.hasSuffix("line \(BackgroundLog.maxLines + 119) wrapped") == true)
    }

    @Test func cleared() {
        let log = newLog(temporaryFile(), now: Date.init)
        log.info("Enabled")

        log.clear()

        #expect(log.lines().isEmpty)
    }
}

final class Counter {
    var value = 0
}

final class Lines {
    var values: [String] = []
}

@MainActor
final class FakeBackgroundEngine: SpeedTestEngine {
    private let result: Result<SpeedTestResult, Error>
    private let hangs: Bool
    private(set) var settings: [SpeedTestSettings] = []

    init(result: Result<SpeedTestResult, Error>, hangs: Bool = false) {
        self.result = result
        self.hangs = hangs
    }

    func run(_ settings: SpeedTestSettings, onEvent: @escaping @MainActor (SpeedTestEvent) -> Void) async throws -> SpeedTestResult {
        self.settings.append(settings)
        // Like the core: a cancelled test throws.
        if hangs { try await Task.sleep(nanoseconds: 60_000_000_000) }
        return try result.get()
    }
}

@MainActor
final class FakeBackgroundSink: TestRecordSink {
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
    static let background = SpeedTestResult(
        testUuid: "test-1", openTestUuid: "O-1", clientUuid: "client-2",
        downloadMbps: 45.2, uploadMbps: 12.1, pingMs: 18, serverName: "Dushanbe", provider: "Tcell"
    )
}

struct RequestedTestsTests {

    private let now = Date(timeIntervalSince1970: 1_765_000_000)

    @Test func theFirstRequestTests() {
        #expect(RequestedTests.check(now: now, id: "a", last: nil, lastId: nil) == .accepted)
        #expect(RequestedTests.check(now: now, id: nil, last: nil, lastId: nil) == .accepted)
    }

    @Test func aRequestDeliveredTwiceTestsOnceWheneverTheCopyComes() {
        #expect(RequestedTests.check(now: now, id: "a", last: now.addingTimeInterval(-7200), lastId: "a") == .duplicate)
    }

    @Test func requestsTestAtMostOnceEvery15Minutes() {
        let last = now.addingTimeInterval(-14 * 60)

        #expect(RequestedTests.check(now: now, id: "b", last: last, lastId: "a") == .tooSoon(last: last))
        #expect(RequestedTests.check(now: now, id: nil, last: last, lastId: nil) == .tooSoon(last: last))
        #expect(RequestedTests.check(now: now, id: "b", last: now.addingTimeInterval(-15 * 60), lastId: "a") == .accepted)
    }

    @Test func aClockSetBackHoldsNoRequestBack() {
        #expect(RequestedTests.check(now: now, id: "b", last: now.addingTimeInterval(3600), lastId: "a") == .accepted)
    }

    @Test func aBlankIdIsNoIdALongOneIsCut() {
        #expect(RequestedTests.id(of: nil) == nil)
        #expect(RequestedTests.id(of: "  ") == nil)
        #expect(RequestedTests.id(of: 42) == nil)
        #expect(RequestedTests.id(of: " x1 ") == "x1")
        #expect(RequestedTests.id(of: String(repeating: "y", count: 100))?.count == 64)
    }

    @Test func settingsKeepTheLastRequest() throws {
        let defaults = try #require(UserDefaults(suiteName: "RequestedTestsTests"))
        defaults.removePersistentDomain(forName: "RequestedTestsTests")
        let settings = BackgroundSettings(defaults: defaults)

        #expect(settings.lastRequest == nil)
        settings.recordRequest(at: now, id: "a")

        #expect(settings.lastRequest == now)
        #expect(settings.lastRequestId == "a")
    }
}
