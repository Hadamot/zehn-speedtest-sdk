import Foundation

/// Asks the Control Server for the operator/ISP of this device's IP.
protocol OperatorLookup {
    /// The operator ("Tcell"), or nil when the server doesn't know it. Throws when the server can't be reached.
    func provider(_ settings: SpeedTestSettings) async throws -> String?
}

/// The operator/ISP the Control Server resolved from this device's IP, with the kind of network it was resolved
/// on. iOS gives apps no carrier name (since iOS 16.4) and the SDK no Wi-Fi name, so it is the network's name on
/// the start screen and on the test screen until the test's own answer (open-rmbt-ios
/// `ConnectivityService.lastKnownProvider`).
@MainActor
final class OperatorSource: ObservableObject {

    static let shared = OperatorSource(lookup: KmpSpeedTestEngine())

    struct Known: Equatable {
        let kind: NetworkKind
        let name: String
    }

    @Published private(set) var known: Known?

    private let lookup: OperatorLookup

    init(lookup: OperatorLookup) {
        self.lookup = lookup
    }

    /// The operator of `network`, if one was resolved on a network of its kind; none for Ethernet or offline.
    func name(for network: NetworkState) -> String? {
        guard network.isConnected, let kind = network.kind, kind != .ethernet, let known, known.kind == kind else {
            return nil
        }
        return known.name
    }

    /// Asks the server for the operator of `network`, the one the device is on now. For `.task(id: network)`:
    /// it runs again on each change of network. Another kind of network drops the previous operator at once; a
    /// failed lookup drops it too, as it may belong to the network before.
    func refresh(for network: NetworkState, clientUuid: String?) async {
        guard network.isConnected, let kind = network.kind, kind != .ethernet else { return }
        if known?.kind != kind { known = nil }
        let name: String?
        do {
            name = try await lookup.provider(.current(clientUuid: clientUuid, network: network))
        } catch {
            name = nil
        }
        // A newer network's lookup has taken over (the Kotlin call isn't cancelled with the task).
        guard !Task.isCancelled else { return }
        known = name.map { Known(kind: kind, name: $0) }
    }

    /// The operator a finished test resolved on `network`, so the start screen shows it without asking again.
    func remember(_ name: String?, on network: NetworkState) {
        guard let name, network.isConnected, let kind = network.kind, kind != .ethernet else { return }
        known = Known(kind: kind, name: name)
    }
}
