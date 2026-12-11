import Foundation

/// Tests the server asks for with a push (``RmbtBackground/messageTest``), apart from the schedule: at once, in any
/// hour, without using up the current part of the hours. A request delivered twice (same id) tests once, and requests
/// test at most once every ``minInterval``, so a server sending too many doesn't drain the battery or the data plan.
enum RequestedTests {

    /// The least time between two requested tests.
    static let minInterval: TimeInterval = 15 * 60

    /// What a request decides, see ``check(now:id:last:lastId:)``.
    enum Decision: Equatable {
        case accepted
        case duplicate
        case tooSoon(last: Date)
    }

    /// Whether a request with `id` (nil without one) tests, given the last accepted request: at `last` (nil before the
    /// first) with `lastId`.
    static func check(now: Date, id: String?, last: Date?, lastId: String?) -> Decision {
        if let id, id == lastId { return .duplicate }
        // A clock set back accepts: a request is never held back for longer than the interval.
        if let last, now >= last, now.timeIntervalSince(last) < minInterval { return .tooSoon(last: last) }
        return .accepted
    }

    /// A request's id, nil when blank.
    static func id(of raw: Any?) -> String? {
        guard let text = (raw as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else { return nil }
        return String(text.prefix(maxIdLength))
    }

    private static let maxIdLength = 64
}
