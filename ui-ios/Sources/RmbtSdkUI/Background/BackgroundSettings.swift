import Foundation

/// Whether the background tests are on, with which ``RmbtBackgroundConfig``, this device's seed and the last part of
/// the hours tested; in the SDK's defaults, so a launch by iOS in the background knows them.
final class BackgroundSettings {

    static let shared = BackgroundSettings(defaults: UserDefaults(suiteName: "tj.zehn.rmbt.ui") ?? .standard)

    private let defaults: UserDefaults

    init(defaults: UserDefaults) {
        self.defaults = defaults
    }

    var enabled: Bool { defaults.bool(forKey: Keys.enabled) }

    /// The config last enabled; nil before the first ``enable(_:tag:)``.
    var config: RmbtBackgroundConfig? {
        guard defaults.object(forKey: Keys.testsPerDay) != nil else { return nil }
        return RmbtBackgroundConfig(
            checkedTestsPerDay: defaults.integer(forKey: Keys.testsPerDay),
            fromHour: defaults.integer(forKey: Keys.fromHour),
            untilHour: defaults.integer(forKey: Keys.untilHour),
            tag: defaults.string(forKey: Keys.tag),
            keepInHistory: defaults.bool(forKey: Keys.keepInHistory)
        )
    }

    /// The tag the tests are stored with on the server, fixed when enabled: iOS may launch the app in the background
    /// before the host has called `RmbtUI.configure`.
    var tag: String? { defaults.string(forKey: Keys.effectiveTag) }

    /// This device's random number, picked once: its moments in the parts of the hours.
    var seed: UInt64 {
        if let stored = defaults.object(forKey: Keys.seed) as? Int64 {
            return UInt64(bitPattern: stored)
        }
        let seed = UInt64.random(in: .min ... .max)
        defaults.set(Int64(bitPattern: seed), forKey: Keys.seed)
        return seed
    }

    /// The key of the last part of the hours a background test started in (``Slot/key``); 0 before the first.
    var doneUpTo: Int64 {
        get { (defaults.object(forKey: Keys.doneUpTo) as? Int64) ?? 0 }
        set { defaults.set(newValue, forKey: Keys.doneUpTo) }
    }

    /// When the last test the server asked for was accepted (``RequestedTests``); nil before the first.
    var lastRequest: Date? { defaults.object(forKey: Keys.lastRequest) as? Date }

    /// The id of the last accepted test request, nil without one.
    var lastRequestId: String? { defaults.string(forKey: Keys.lastRequestId) }

    /// Records an accepted test request.
    func recordRequest(at time: Date, id: String?) {
        defaults.set(time, forKey: Keys.lastRequest)
        defaults.set(id, forKey: Keys.lastRequestId)
    }

    func enable(_ config: RmbtBackgroundConfig, tag: String) {
        defaults.set(true, forKey: Keys.enabled)
        defaults.set(config.testsPerDay, forKey: Keys.testsPerDay)
        defaults.set(config.fromHour, forKey: Keys.fromHour)
        defaults.set(config.untilHour, forKey: Keys.untilHour)
        defaults.set(config.tag, forKey: Keys.tag)
        defaults.set(config.keepInHistory, forKey: Keys.keepInHistory)
        defaults.set(tag, forKey: Keys.effectiveTag)
    }

    func disable() {
        defaults.set(false, forKey: Keys.enabled)
    }

    private enum Keys {
        static let enabled = "background.enabled"
        static let testsPerDay = "background.testsPerDay"
        static let fromHour = "background.fromHour"
        static let untilHour = "background.untilHour"
        static let tag = "background.tag"
        static let effectiveTag = "background.effectiveTag"
        static let keepInHistory = "background.keepInHistory"
        static let seed = "background.seed"
        static let doneUpTo = "background.doneUpTo"
        static let lastRequest = "background.lastRequest"
        static let lastRequestId = "background.lastRequestId"
    }
}
