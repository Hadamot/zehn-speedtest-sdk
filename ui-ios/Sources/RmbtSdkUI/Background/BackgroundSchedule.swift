import Foundation

/// One of the day's `testsPerDay` equal parts of the hours from `fromHour` to `untilHour`, local time: one test in
/// each. `key` is `yyyyMMdd * 100 + index`, growing with time, so "done up to" is one number (as on Android).
struct Slot: Equatable {
    let key: Int64
    let start: Date
    let end: Date
}

/// When the background tests run: one in each ``Slot`` of the day, not before a moment of its own on every device
/// (from the seed), so devices don't test together. iOS runs a background task when it chooses, after the moment
/// asked for; a wake-up push tests at once.
enum BackgroundSchedule {

    /// The moment leaves this much of its slot, for iOS to start the task late.
    static let lateness: TimeInterval = 60 * 60

    /// What a check decides, see ``check(now:config:calendar:seed:doneUpTo:wake:)``.
    enum Decision: Equatable {
        case outsideHours
        case alreadyTested(Slot)
        case waiting(Slot, until: Date)
        case due(Slot)
    }

    /// The slot `date` is in, or nil outside the hours of the tests.
    static func slot(at date: Date, config: RmbtBackgroundConfig, calendar: Calendar) -> Slot? {
        let time = calendar.dateComponents([.hour, .minute], from: date)
        let minute = (time.hour ?? 0) * 60 + (time.minute ?? 0)
        let from = config.fromHour * 60
        let until = config.untilHour * 60
        guard minute >= from, minute < until else { return nil }
        let length = (until - from) / config.testsPerDay
        let index = min((minute - from) / length, config.testsPerDay - 1)
        let midnight = calendar.startOfDay(for: date)
        let start = midnight.addingTimeInterval(TimeInterval((from + index * length) * 60))
        // The last slot takes the minutes the division left over.
        let end = index == config.testsPerDay - 1
            ? midnight.addingTimeInterval(TimeInterval(until * 60))
            : start.addingTimeInterval(TimeInterval(length * 60))
        let day = calendar.dateComponents([.year, .month, .day], from: date)
        // Typed parts: in one expression the literals and `??` overload resolution exceed the type checker's
        // time limit on Xcode 26 (archive build of the host app).
        let year: Int = day.year ?? 0
        let month: Int = day.month ?? 0
        let dayOfMonth: Int = day.day ?? 0
        let dayKey = Int64(year * 10_000 + month * 100 + dayOfMonth)
        return Slot(key: dayKey * 100 + Int64(index), start: start, end: end)
    }

    /// This device's moment in `slot`: early enough to leave iOS ``lateness`` to start the task.
    static func plannedTime(_ slot: Slot, seed: UInt64) -> Date {
        let room = max(slot.end.timeIntervalSince(slot.start) - lateness, 1)
        var generator = SplitMix64(seed: seed ^ (UInt64(bitPattern: slot.key) &* 0x9E37_79B9_7F4A_7C15))
        let offset = Double(generator.next() % UInt64(room * 1000)) / 1000
        return slot.start.addingTimeInterval(offset)
    }

    /// Whether to test now: outside the hours no, the slot already tested (`doneUpTo` is the key of the last one)
    /// no, its moment not yet come wait, otherwise test. A `wake`-up tests the slot at once.
    static func check(
        now: Date,
        config: RmbtBackgroundConfig,
        calendar: Calendar,
        seed: UInt64,
        doneUpTo: Int64,
        wake: Bool
    ) -> Decision {
        guard let slot = slot(at: now, config: config, calendar: calendar) else { return .outsideHours }
        if slot.key <= doneUpTo { return .alreadyTested(slot) }
        let planned = plannedTime(slot, seed: seed)
        if !wake, now < planned { return .waiting(slot, until: planned) }
        return .due(slot)
    }

    /// When to ask iOS for the next background task: this device's moment in the current slot when it is still to
    /// be tested, else in the next slot (today or tomorrow).
    static func nextCheck(
        after now: Date,
        config: RmbtBackgroundConfig,
        calendar: Calendar,
        seed: UInt64,
        doneUpTo: Int64
    ) -> Date {
        if let current = slot(at: now, config: config, calendar: calendar), current.key > doneUpTo {
            return max(now, plannedTime(current, seed: seed))
        }
        let length = (config.untilHour - config.fromHour) * 60 / config.testsPerDay
        let today = calendar.startOfDay(for: now)
        for day in 0...2 {
            guard let midnight = calendar.date(byAdding: .day, value: day, to: today) else { continue }
            for index in 0..<config.testsPerDay {
                let start = midnight.addingTimeInterval(TimeInterval((config.fromHour * 60 + index * length) * 60))
                guard start > now, let next = slot(at: start, config: config, calendar: calendar) else { continue }
                return plannedTime(next, seed: seed)
            }
        }
        return now.addingTimeInterval(lateness)
    }

    /// "13:00–18:00", local time.
    static func describe(_ slot: Slot, calendar: Calendar) -> String {
        "\(clock(slot.start, calendar: calendar))–\(clock(slot.end, calendar: calendar))"
    }

    /// "12-08 11:37", local time.
    static func moment(_ date: Date, calendar: Calendar) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = calendar.timeZone
        formatter.dateFormat = "MM-dd HH:mm"
        return formatter.string(from: date)
    }

    /// "15:42", local time.
    static func clock(_ date: Date, calendar: Calendar) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = calendar.timeZone
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: date)
    }
}

/// A small seeded generator: the same moments on every launch of a device, different between devices.
struct SplitMix64: RandomNumberGenerator {
    private var state: UInt64

    init(seed: UInt64) {
        state = seed
    }

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}
