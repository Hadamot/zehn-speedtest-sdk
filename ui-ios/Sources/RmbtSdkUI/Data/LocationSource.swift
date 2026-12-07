import CoreLocation
import Foundation

/// Where the device is, asked once per test. Never blocks the test: without the permission or a fix it
/// answers nil, and a cancelled request answers nil at once.
@MainActor
final class LocationSource: NSObject {

    private let manager = CLLocationManager()
    private var authorizationWaiters: [CheckedContinuation<Void, Never>] = []
    private var locationWaiters: [CheckedContinuation<CLLocation?, Never>] = []

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
    }

    /// Asks for the permission when the host app allows it (`RmbtUiConfig.requestLocationPermission`) and
    /// describes the use in its Info.plist, and the user hasn't decided yet. Called on "Start".
    func requestPermissionIfNeeded() {
        guard RmbtUI.config.requestLocationPermission,
              manager.authorizationStatus == .notDetermined,
              Bundle.main.object(forInfoDictionaryKey: "NSLocationWhenInUseUsageDescription") != nil else { return }
        manager.requestWhenInUseAuthorization()
    }

    /// Whether a test without a screen (a background test) may ask: iOS gives a background app a location only
    /// with "Always" access, which the SDK never asks for; the host app may hold it.
    static var allowedInBackground: Bool {
        CLLocationManager().authorizationStatus == .authorizedAlways
    }

    func current() async -> LocationFix? {
        await withTaskCancellationHandler {
            if manager.authorizationStatus == .notDetermined {
                await withCheckedContinuation { authorizationWaiters.append($0) }
            }
            guard !Task.isCancelled, isAuthorized else { return nil }
            let location = await withCheckedContinuation { continuation in
                locationWaiters.append(continuation)
                if locationWaiters.count == 1 { manager.requestLocation() }
            }
            return location.map(LocationFix.init)
        } onCancel: {
            Task { @MainActor in self.resumeAll(location: nil) }
        }
    }

    private var isAuthorized: Bool {
        [.authorizedWhenInUse, .authorizedAlways].contains(manager.authorizationStatus)
    }

    private func resumeAuthorizationWaiters() {
        let waiters = authorizationWaiters
        authorizationWaiters = []
        waiters.forEach { $0.resume() }
    }

    private func resumeAll(location: CLLocation?) {
        resumeAuthorizationWaiters()
        let waiters = locationWaiters
        locationWaiters = []
        waiters.forEach { $0.resume(returning: location) }
    }
}

extension LocationSource: CLLocationManagerDelegate {
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor in
            if status != .notDetermined { self.resumeAuthorizationWaiters() }
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        let location = locations.last
        Task { @MainActor in self.resumeAll(location: location) }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { @MainActor in self.resumeAll(location: nil) }
    }
}

/// A location fix of a test: what the core sends to the Control Server (the fields of NetCheck) and the history's
/// point.
struct LocationFix: Equatable, Sendable {
    var lat: Double
    var lon: Double
    var time: Date
    /// Meters; nil when unknown.
    var accuracy: Double?
    var altitude: Double?
    /// Direction of travel, degrees.
    var bearing: Double?
    /// Meters per second.
    var speed: Double?
    /// "gps" or "network", as NetCheck tells them apart.
    var provider: String?

    init(
        lat: Double, lon: Double, time: Date, accuracy: Double? = nil, altitude: Double? = nil, bearing: Double? = nil,
        speed: Double? = nil, provider: String? = nil
    ) {
        self.lat = lat
        self.lon = lon
        self.time = time
        self.accuracy = accuracy
        self.altitude = altitude
        self.bearing = bearing
        self.speed = speed
        self.provider = provider
    }

    init(_ location: CLLocation) {
        self.init(
            lat: location.coordinate.latitude,
            lon: location.coordinate.longitude,
            time: location.timestamp,
            accuracy: location.horizontalAccuracy >= 0 ? location.horizontalAccuracy : nil,
            altitude: location.verticalAccuracy >= 0 ? location.altitude : nil,
            bearing: location.course >= 0 ? location.course : nil,
            speed: location.speed >= 0 ? location.speed : nil,
            provider: Self.provider(verticalAccuracy: location.verticalAccuracy)
        )
    }

    var point: GeoPoint { GeoPoint(lat: lat, lon: lon, accuracy: accuracy) }

    /// iOS doesn't tell the source of a fix; as NetCheck does, a small vertical accuracy means satellites, Wi-Fi
    /// and cell fixes report hundreds of meters or none.
    static func provider(verticalAccuracy: CLLocationAccuracy) -> String {
        verticalAccuracy > 0 && verticalAccuracy <= maxGpsVerticalAccuracy ? "gps" : "network"
    }

    static let maxGpsVerticalAccuracy: CLLocationAccuracy = 40
}

/// The latest fix of a running test: set on the main actor when the lookup ends, read by the core from its own
/// thread before it requests the test and before it sends the result.
final class LocationFeed: @unchecked Sendable, Equatable {
    private let lock = NSLock()
    private var fix: LocationFix?

    var latest: LocationFix? {
        lock.lock()
        defer { lock.unlock() }
        return fix
    }

    func update(_ fix: LocationFix?) {
        lock.lock()
        defer { lock.unlock() }
        self.fix = fix
    }

    static func == (lhs: LocationFeed, rhs: LocationFeed) -> Bool { lhs === rhs }
}
