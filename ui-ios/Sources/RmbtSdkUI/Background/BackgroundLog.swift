import Foundation
import os

/// What the background tests did, for checking them on a device without a debugger: each event goes to the unified
/// log (subsystem `tj.zehn.rmbt`, category `background`) and to a small file in the host app's Application Support
/// (not backed up), about the last ``maxLines`` lines, oldest first. Read by ``RmbtBackground/log()``. Never holds
/// the API key.
final class BackgroundLog {

    static let shared = BackgroundLog(file: defaultFile)

    static let maxLines = 500
    private static let trimEvery = 50

    private let file: URL
    private let now: () -> Date
    private let mirror: (_ warning: Bool, _ message: String) -> Void
    private let lock = NSLock()
    private let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter
    }()

    /// - Parameter mirror: where the lines also go, the unified log by default; tests pass none.
    init(
        file: URL,
        now: @escaping () -> Date = Date.init,
        mirror: @escaping (_ warning: Bool, _ message: String) -> Void = BackgroundLog.toUnifiedLog
    ) {
        self.file = file
        self.now = now
        self.mirror = mirror
    }

    func info(_ message: String) {
        add(warning: false, message)
    }

    func warn(_ message: String, error: Error? = nil) {
        add(warning: true, error.map { "\(message): \($0)" } ?? message)
    }

    /// The lines, oldest first.
    func lines() -> [String] {
        lock.lock()
        defer { lock.unlock() }
        return readLines()
    }

    func clear() {
        lock.lock()
        defer { lock.unlock() }
        try? FileManager.default.removeItem(at: file)
    }

    private func add(warning: Bool, _ message: String) {
        mirror(warning, message)
        let text = message.replacingOccurrences(of: "\n", with: " ")
        let line = "\(formatter.string(from: now())) \(warning ? "W" : "I") \(text)\n"
        lock.lock()
        defer { lock.unlock() }
        // A full disk must not stop a test: the line is then only in the unified log.
        do {
            try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            if let handle = try? FileHandle(forWritingTo: file) {
                defer { try? handle.close() }
                try handle.seekToEnd()
                try handle.write(contentsOf: Data(line.utf8))
            } else {
                try Data(line.utf8).write(to: file)
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                var url = file
                try? url.setResourceValues(values)
            }
            // Trimmed in batches, not on every line.
            let lines = readLines()
            if lines.count > Self.maxLines + Self.trimEvery {
                try Data((lines.suffix(Self.maxLines).joined(separator: "\n") + "\n").utf8).write(to: file)
            }
        } catch {
            mirror(true, "Background log not written: \(error)")
        }
    }

    private func readLines() -> [String] {
        guard let text = try? String(contentsOf: file, encoding: .utf8) else { return [] }
        return text.split(separator: "\n", omittingEmptySubsequences: true).map(String.init)
    }

    private static let defaultFile: URL = {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return support.appendingPathComponent("tj.zehn.rmbt", isDirectory: true).appendingPathComponent("background.log")
    }()

    private static let logger = Logger(subsystem: "tj.zehn.rmbt", category: "background")

    static func toUnifiedLog(warning: Bool, message: String) {
        if warning {
            logger.warning("\(message, privacy: .public)")
        } else {
            logger.info("\(message, privacy: .public)")
        }
    }
}
