import CryptoKit
import Foundation

/// Relay frame encryption (protocol 6.3): AES-GCM with a random 12-byte IV, the host id as additional
/// data, and frame = base64url(IV ‖ ciphertext ‖ tag), which is exactly `SealedBox.combined`.
struct RelayCrypto {
    private let key: SymmetricKey
    private let aad: Data

    init?(key keyBase64Url: String, hostId: String) {
        guard let raw = Base64URL.decode(keyBase64Url), [16, 24, 32].contains(raw.count) else { return nil }
        key = SymmetricKey(data: raw)
        aad = Data(hostId.utf8)
    }

    func seal(_ plain: String) -> String? {
        guard let box = try? AES.GCM.seal(Data(plain.utf8), using: key, authenticating: aad),
              let combined = box.combined
        else { return nil }
        return Base64URL.encode(combined)
    }

    /// Nil when the frame doesn't decrypt
    func open(_ frame: String) -> String? {
        guard let raw = Base64URL.decode(frame), raw.count > 12 + 16,
              let box = try? AES.GCM.SealedBox(combined: raw),
              let plain = try? AES.GCM.open(box, using: key, authenticating: aad)
        else { return nil }
        return String(data: plain, encoding: .utf8)
    }
}

enum Base64URL {
    static func encode(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    static func decode(_ text: String) -> Data? {
        var s = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        s = s.trimmingCharacters(in: CharacterSet(charactersIn: "="))
        let rest = s.count % 4
        if rest == 1 { return nil }
        if rest > 0 { s += String(repeating: "=", count: 4 - rest) }
        return Data(base64Encoded: s)
    }
}
