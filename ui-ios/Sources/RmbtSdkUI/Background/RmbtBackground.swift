import BackgroundTasks
import Foundation
import UIKit

/// Settings of the background tests: `testsPerDay` tests between `fromHour` and `untilHour`, device local time. The
/// hours are cut into `testsPerDay` equal parts (8–13, 13–18, 18–23 by default) and each part gets one test, not
/// before a random moment of its own on every device, so devices don't test together.
public struct RmbtBackgroundConfig: Equatable {
    /// Tests a day, 1 or more; each part of the hours is at least 90 minutes long.
    public let testsPerDay: Int
    /// The first hour of the tests, 0...23.
    public let fromHour: Int
    /// The hour the tests end, after `fromHour`, up to 24 (midnight).
    public let untilHour: Int
    /// Stored with every background test on the server, apart from the tests the user starts;
    /// `"<RmbtUiConfig.tag>-background"` by default (`"background"` without a tag).
    public var tag: String?
    /// Add the background tests to the history the SDK's screens show. Off by default.
    public var keepInHistory: Bool

    public init(testsPerDay: Int = 3, fromHour: Int = 8, untilHour: Int = 23, tag: String? = nil, keepInHistory: Bool = false) {
        precondition(
            Self.isValid(testsPerDay: testsPerDay, fromHour: fromHour, untilHour: untilHour),
            "\(testsPerDay) tests in \(fromHour):00–\(untilHour):00: hours 0...24 in order, parts of 90 minutes at least"
        )
        self.testsPerDay = testsPerDay
        self.fromHour = fromHour
        self.untilHour = untilHour
        self.tag = tag
        self.keepInHistory = keepInHistory
    }

    /// A stored config; nil when it doesn't hold.
    init?(checkedTestsPerDay testsPerDay: Int, fromHour: Int, untilHour: Int, tag: String?, keepInHistory: Bool) {
        guard Self.isValid(testsPerDay: testsPerDay, fromHour: fromHour, untilHour: untilHour) else { return nil }
        self.init(testsPerDay: testsPerDay, fromHour: fromHour, untilHour: untilHour, tag: tag, keepInHistory: keepInHistory)
    }

    static func isValid(testsPerDay: Int, fromHour: Int, untilHour: Int) -> Bool {
        (0...23).contains(fromHour) && untilHour > fromHour && untilHour <= 24 && testsPerDay >= 1
            && (untilHour - fromHour) * 60 / testsPerDay >= 90
    }
}

/// Speed tests in the background, without a screen: ``RmbtBackgroundConfig/testsPerDay`` a day in the given hours (3
/// between 8:00 and 23:00 by default), with the host's ``RmbtUiConfig`` (server, API key) and the client of the SDK's
/// screens. Results go to the Control Server only (tagged, see ``RmbtBackgroundConfig/tag``); nothing is shown.
///
/// iOS decides when an app runs in the background. The SDK asks for a background app refresh task
/// (`BGAppRefreshTask`, about 30 seconds) not before this device's moment in the next part of the hours; iOS runs it
/// then or later, more often for apps the user opens often, not at all for an app the user swiped away from the app
/// switcher, nor with Background App Refresh turned off. So a test runs when iOS gives the time, at most once per
/// part, and the download and upload take 5 s each instead of the server's 7 to fit in it. A silent push
/// (``handleNotification(_:)``) runs the missed test of the current part at once.
///
/// The server can also ask for a test now, apart from the schedule: a silent push with `"rmbt": "test"` (and an
/// optional `"rmbt_id"`) tests at once on every device that can, see ``handleNotification(_:)``.
///
/// No test starts without "Always" access to the location: iOS gives a background app a location only with it. The
/// SDK never asks for it; the host app does, before or after ``enable(_:)``. The part of the hours then stays untested,
/// and a later run in it tests once the access is given.
///
/// The host app:
/// 1. Info.plist: `BGTaskSchedulerPermittedIdentifiers` with ``taskIdentifier``; `UIBackgroundModes` with `fetch`
///    (and `remote-notification` for the push).
/// 2. Calls ``register()`` on every launch, before it finishes launching (`App.init` or
///    `application(_:didFinishLaunchingWithOptions:)`).
/// 3. Calls ``enable(_:)`` once the user agreed, after `RmbtUI.configure`; ``disable()`` when the user turns it off.
public enum RmbtBackground {

    /// The identifier of the SDK's background task, for `BGTaskSchedulerPermittedIdentifiers`.
    public static let taskIdentifier = "tj.zehn.rmbt.background"

    /// The key of a wake-up push's custom data; its value is ``messageWake``.
    public static let messageKey = "rmbt"

    /// The value of ``messageKey`` in a wake-up push.
    public static let messageWake = "wake"

    /// The value of ``messageKey`` in a test request: a test now, apart from the schedule.
    public static let messageTest = "test"

    /// The key of a test request's id, optional: a request delivered twice tests once. Any short string, e.g. a UUID
    /// per request.
    public static let messageIdKey = "rmbt_id"

    @MainActor private static var registered = false
    @MainActor private static var lastAskedFor: Date?

    private static var journal: BackgroundLog { .shared }

    /// Registers the background task with iOS. Call it on every launch, before the app finishes launching, whether the
    /// tests are on or not (iOS may launch the app in the background for the task). Does nothing, with a line in
    /// ``log()``, when Info.plist doesn't list ``taskIdentifier``.
    @MainActor
    public static func register() {
        guard !registered else { return }
        let permitted = Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String] ?? []
        guard permitted.contains(taskIdentifier) else {
            journal.warn("Not registered: add \(taskIdentifier) to BGTaskSchedulerPermittedIdentifiers in Info.plist")
            return
        }
        let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] ?? []
        if !modes.contains("fetch") {
            journal.warn("UIBackgroundModes has no \"fetch\" in Info.plist: iOS won't run the background task")
        }
        registered = BGTaskScheduler.shared.register(forTaskWithIdentifier: taskIdentifier, using: .main) { task in
            MainActor.assumeIsolated { handle(task) }
        }
        guard registered else {
            journal.warn("Background task not registered by iOS")
            return
        }
        // iOS suggests asking for the next task when the app goes to the background.
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { askForNextTask() }
        }
        askForNextTask()
    }

    /// Turns the background tests on with `config`, or applies a new `config`. Safe to call on every launch. Call it
    /// after `RmbtUI.configure`: the server tag is taken from it now.
    @MainActor
    public static func enable(_ config: RmbtBackgroundConfig = RmbtBackgroundConfig()) {
        let settings = BackgroundSettings.shared
        let tag = config.tag ?? BackgroundTest.backgroundTag(hostTag: RmbtUI.config.tag)
        if !settings.enabled || settings.config != config || settings.tag != tag {
            journal.info(
                "Enabled: \(config.testsPerDay) tests a day, \(config.fromHour):00–\(config.untilHour):00, tag \(tag), "
                    + "history \(config.keepInHistory ? "on" : "off")"
            )
        }
        settings.enable(config, tag: tag)
        if !LocationSource.allowedInBackground {
            journal.info("No test until the app may get the location in the background (\"Always\" access)")
        }
        lastAskedFor = nil
        askForNextTask()
    }

    /// Turns the background tests off and stops a running one.
    @MainActor
    public static func disable() {
        if BackgroundSettings.shared.enabled { journal.info("Disabled") }
        BackgroundSettings.shared.disable()
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: taskIdentifier)
        lastAskedFor = nil
        BackgroundRuns.shared.cancel()
    }

    /// Whether the background tests are on.
    public static var isEnabled: Bool { BackgroundSettings.shared.enabled }

    /// Handles a wake-up push: call it from `application(_:didReceiveRemoteNotification:fetchCompletionHandler:)` and
    /// pass the result to the handler. Returns nil for other notifications, which the host handles as before.
    ///
    /// A silent push (`"aps": {"content-available": 1}`, `"rmbt": "wake"`) runs the current part's test at once when
    /// the tests are on and the part had none yet, within iOS's 30 seconds; outside the hours it runs none. iOS
    /// delivers silent pushes at its discretion, and not to an app the user swiped away.
    ///
    /// A test request (`"rmbt": "test"`, optional `"rmbt_id"`) runs a test at once, in any hour and whether the current
    /// part had its test or not; the schedule goes on as before. It needs what any background test needs (tests on,
    /// "Always" location access, a network). A request with the ``messageIdKey`` of the last one is a duplicate and runs
    /// none, and requests run at most one test every 15 minutes.
    @MainActor
    public static func handleNotification(_ userInfo: [AnyHashable: Any]) async -> UIBackgroundFetchResult? {
        let message = userInfo[messageKey] as? String
        guard message == messageWake || message == messageTest else { return nil }
        let id = RequestedTests.id(of: userInfo[messageIdKey])
        let work = Task {
            message == messageTest ? await runRequested(id: id) : await runIfDue(trigger: "Wake-up push")
        }
        // Ends before iOS's limit, so the completion handler is called in time.
        let deadline = Task {
            try? await Task.sleep(nanoseconds: 25_000_000_000)
            work.cancel()
        }
        let result = await work.value
        deadline.cancel()
        askForNextTask()
        switch result {
        case .finished: return .newData
        case .failed: return .failed
        case .nothingToDo, .skipped: return .noData
        }
    }

    /// What the background tests did, oldest first: tests and their results, background tasks and pushes, one line
    /// each ("2026-12-07 15:42:10 I Test finished: download 45.2 Mbit/s, …"), about the last 500. Kept in the app's
    /// Application Support, also written to the unified log (subsystem `tj.zehn.rmbt`, category `background`); e.g.
    /// for a debug screen or a support report.
    public static func log() -> [String] {
        BackgroundLog.shared.lines()
    }

    /// Empties ``log()``.
    public static func clearLog() {
        BackgroundLog.shared.clear()
    }

    // MARK: - Running

    enum RunResult {
        case nothingToDo, finished, failed, skipped
    }

    @MainActor
    private static func handle(_ task: BGTask) {
        // Asked again first, in case iOS ends this one before it is done.
        askForNextTask()
        let work = Task { @MainActor in
            let result = await runIfDue(trigger: "Background task")
            lastAskedFor = nil
            askForNextTask()
            task.setTaskCompleted(success: result != .failed)
        }
        task.expirationHandler = {
            work.cancel()
        }
    }

    /// Tests when the current part of the hours had no test yet. iOS starts a task or a push when it chooses, after
    /// the moment asked for, so any run in an untested part tests.
    @MainActor
    static func runIfDue(trigger: String) async -> RunResult {
        let settings = BackgroundSettings.shared
        guard settings.enabled, let config = settings.config else {
            journal.info("\(trigger): background tests are off")
            return .nothingToDo
        }
        let calendar = Calendar.current
        let decision = BackgroundSchedule.check(
            now: Date(), config: config, calendar: calendar, seed: settings.seed, doneUpTo: settings.doneUpTo, wake: true
        )
        let slot: Slot
        switch decision {
        case .outsideHours:
            journal.info("\(trigger): outside \(config.fromHour):00–\(config.untilHour):00, no test")
            return .nothingToDo
        case .alreadyTested(let tested):
            journal.info("\(trigger): \(BackgroundSchedule.describe(tested, calendar: calendar)) already tested")
            return .nothingToDo
        case .waiting(let waiting, _), .due(let waiting):
            slot = waiting
        }
        journal.info("\(trigger): test of \(BackgroundSchedule.describe(slot, calendar: calendar))")
        return await test(config, markRun: { settings.doneUpTo = slot.key }, next: "next one in the next part")
    }

    /// Tests at once, apart from the schedule, unless the request is a duplicate or comes too soon after the last.
    @MainActor
    static func runRequested(id: String?) async -> RunResult {
        let settings = BackgroundSettings.shared
        let name = "Test request" + (id.map { " \($0)" } ?? "")
        guard settings.enabled, let config = settings.config else {
            journal.info("\(name): background tests are off")
            return .nothingToDo
        }
        let now = Date()
        switch RequestedTests.check(now: now, id: id, last: settings.lastRequest, lastId: settings.lastRequestId) {
        case .duplicate:
            journal.info("\(name): already received, no test")
            return .nothingToDo
        case .tooSoon(let last):
            journal.info(
                "\(name): the last one was at \(BackgroundSchedule.moment(last, calendar: .current)), "
                    + "less than \(Int(RequestedTests.minInterval / 60)) minutes ago, no test"
            )
            return .nothingToDo
        case .accepted:
            settings.recordRequest(at: now, id: id)
        }
        journal.info("\(name): test apart from the schedule")
        // Leaves the current part of the hours as it was: its scheduled test still comes.
        return await test(config, markRun: {}, next: "the server may ask again")
    }

    /// Runs a ``BackgroundTest`` and logs how it ended; `next` says what comes after a failed one.
    @MainActor
    private static func test(_ config: RmbtBackgroundConfig, markRun: @escaping () -> Void, next: String) async -> RunResult {
        let settings = BackgroundSettings.shared
        // Kept for the test: the manager answers only while it lives.
        let location = LocationSource.allowedInBackground ? LocationSource() : nil
        let outcome = await BackgroundTest(
            engine: KmpSpeedTestEngine(),
            store: HistoryStore.shared,
            network: { await NetworkMonitor.current() },
            markRun: markRun,
            log: { journal.info($0) },
            locate: { await location?.current() },
            locationAllowed: { LocationSource.allowedInBackground }
        ).run(config, tag: settings.tag ?? BackgroundTest.backgroundTag(hostTag: RmbtUI.config.tag))
        switch outcome {
        case .finished(let result):
            journal.info(
                "Test finished: download \(String(format: "%.1f", result.downloadMbps)) Mbit/s, "
                    + "upload \(String(format: "%.1f", result.uploadMbps)) Mbit/s, ping \(String(format: "%.0f", result.pingMs)) ms, "
                    + "server \(result.serverName), operator \(result.provider ?? "unknown"), test \(result.testUuid)"
            )
            return .finished
        case .failed(let error):
            journal.warn("Test failed, \(next): \(error)")
            return .failed
        case .skipped(let reason):
            journal.info("Test skipped: \(reason)")
            return .skipped
        }
    }

    /// Asks iOS for the next background task, not before this device's moment in the part of the hours to test next.
    @MainActor
    private static func askForNextTask() {
        let settings = BackgroundSettings.shared
        guard registered, settings.enabled, let config = settings.config else { return }
        let calendar = Calendar.current
        let date = BackgroundSchedule.nextCheck(
            after: Date(), config: config, calendar: calendar, seed: settings.seed, doneUpTo: settings.doneUpTo
        )
        // Asked on every move to the background: once per moment is enough.
        if let lastAskedFor, abs(lastAskedFor.timeIntervalSince(date)) < 1 { return }
        let request = BGAppRefreshTaskRequest(identifier: taskIdentifier)
        request.earliestBeginDate = date
        do {
            try BGTaskScheduler.shared.submit(request)
            lastAskedFor = date
            journal.info("Next background task asked for \(BackgroundSchedule.moment(date, calendar: calendar)) or later")
        } catch {
            // E.g. in the Simulator, or with Background App Refresh off.
            journal.warn("Background task not scheduled", error: error)
        }
    }
}
