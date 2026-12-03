import Foundation
import OSLog
import Security

/// Paired computers. The list lives in UserDefaults; tokens and relay keys live in the Keychain,
/// readable only on this device after the first unlock.
@MainActor
final class HostStore: ObservableObject {
    @Published private(set) var hosts: [Host] = []
    @Published private(set) var activeId: String?

    private let defaults: UserDefaults
    private let keychain: Keychain

    init(defaults: UserDefaults = .standard, keychain: Keychain = Keychain(service: "ai.uebox.rebox")) {
        self.defaults = defaults
        self.keychain = keychain
        if let data = defaults.data(forKey: "hosts"), let list = try? JSONDecoder().decode([Host].self, from: data) {
            hosts = list
        }
        activeId = defaults.string(forKey: "active")
    }

    var active: Host? {
        hosts.first { $0.id == activeId } ?? hosts.first
    }

    private func persist() {
        if let data = try? JSONEncoder().encode(hosts) { defaults.set(data, forKey: "hosts") }
        defaults.set(activeId, forKey: "active")
    }

    /// Saves a paired computer and makes it active. Pairing the same computer again replaces its entry
    /// (keeping its id and place) instead of adding another.
    /// Throws when the token can't be stored; nothing is saved then.
    func save(_ host: Host, secrets: HostSecrets) throws {
        let previous = hosts.first { $0.id == host.id || $0.sameComputer(host) }
        var saved = host
        if let previous { saved.id = previous.id }
        var list: [Host] = []
        for item in hosts {
            if item.id == saved.id {
                list.append(saved)
            } else if item.sameComputer(saved) {
                dropSecrets(item.id)
            } else {
                list.append(item)
            }
        }
        if previous == nil { list.append(saved) }
        guard keychain.set(secrets.token, for: "token:\(saved.id)") else { throw KeychainError() }
        if let relay = secrets.relayKey {
            guard keychain.set(relay, for: "relay:\(saved.id)") else { throw KeychainError() }
        } else {
            keychain.remove("relay:\(saved.id)")
        }
        hosts = list
        activeId = saved.id
        persist()
    }

    func secrets(_ hostId: String) -> HostSecrets? {
        guard let token = keychain.get("token:\(hostId)") else { return nil }
        return HostSecrets(token: token, relayKey: keychain.get("relay:\(hostId)"))
    }

    /// Changes what the host reported (addresses and the like) on the stored entry; token and selection stay
    func update(_ hostId: String, _ change: (Host) -> Host) {
        let next = hosts.map { $0.id == hostId ? change($0) : $0 }
        guard next != hosts else { return }
        hosts = next
        persist()
    }

    func setActive(_ hostId: String) {
        activeId = hostId
        persist()
    }

    func remove(_ hostId: String) {
        hosts.removeAll { $0.id == hostId }
        dropSecrets(hostId)
        if activeId == hostId { activeId = hosts.first?.id }
        persist()
    }

    private func dropSecrets(_ hostId: String) {
        keychain.remove("token:\(hostId)")
        keychain.remove("relay:\(hostId)")
    }
}

struct KeychainError: Error {}

struct Keychain {
    let service: String

    private func query(_ account: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    @discardableResult
    func set(_ value: String, for account: String) -> Bool {
        let data = Data(value.utf8)
        let status = SecItemUpdate(query(account) as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if status == errSecItemNotFound {
            var item = query(account)
            item[kSecValueData as String] = data
            item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            let added = SecItemAdd(item as CFDictionary, nil)
            if added != errSecSuccess { Logger(subsystem: "ai.uebox.rebox", category: "keychain").error("add failed: \(added)") }
            return added == errSecSuccess
        }
        if status != errSecSuccess { Logger(subsystem: "ai.uebox.rebox", category: "keychain").error("update failed: \(status)") }
        return status == errSecSuccess
    }

    func get(_ account: String) -> String? {
        var q = query(account)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: AnyObject?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func remove(_ account: String) {
        SecItemDelete(query(account) as CFDictionary)
    }
}
