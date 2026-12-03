import Foundation
import Network

/// The network the phone is on, as a value that changes when it moves to another network; nil when offline.
@MainActor
final class NetworkWatch {
    private(set) var current: String?
    var onChange: ((String?) -> Void)?
    private let monitor = NWPathMonitor()

    init() {
        monitor.pathUpdateHandler = { [weak self] path in
            let id = NetworkWatch.identity(path)
            Task { @MainActor in
                guard let self, self.current != id else { return }
                self.current = id
                self.onChange?(id)
            }
        }
        monitor.start(queue: .main)
        current = NetworkWatch.identity(monitor.currentPath)
    }

    private nonisolated static func identity(_ path: NWPath) -> String? {
        guard path.status == .satisfied else { return nil }
        let interfaces = path.availableInterfaces.map { "\($0.type)-\($0.name)" }
        let gateways = path.gateways.map { "\($0)" }
        return (interfaces + gateways).joined(separator: ",")
    }
}
