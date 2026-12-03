import Foundation

/// A pairing link from the desktop app (protocol section 2):
/// - LAN: `http://192.168.1.5:17880/?code=ABCD2345&lan=10.0.0.8:17880`
/// - Relay: `https://relay.example.com/relay/h/<hostId>/#k=<key>&code=ABCD2345&lan=…&relays=…`
struct PairingLink: Equatable {
    var baseUrl: String
    var code: String
    var relayHostId: String?
    var relayKey: String?
    /// LAN candidates as `http://address:port`. For a LAN link the first one is the link itself
    var lan: [String] = []
    /// Other relay origins (without [baseUrl])
    var relays: [String] = []

    /// Finds the first pairing link in a piece of text
    static func find(_ text: String) -> PairingLink? {
        guard let regex = try? NSRegularExpression(pattern: #"https?://\S+"#) else { return nil }
        let range = NSRange(text.startIndex..., in: text)
        for match in regex.matches(in: text, range: range) {
            guard let r = Range(match.range, in: text) else { continue }
            if let link = parse(String(text[r])) { return link }
        }
        return nil
    }

    static func parse(_ raw: String) -> PairingLink? {
        guard let parts = URLComponents(string: raw.trimmingCharacters(in: .whitespacesAndNewlines)),
              let scheme = parts.scheme?.lowercased(), scheme == "http" || scheme == "https",
              let host = parts.host, !host.isEmpty
        else { return nil }
        var origin = "\(scheme)://\(host)"
        if let port = parts.port { origin += ":\(port)" }

        if let hostId = firstGroup(#"^/relay/h/([A-Za-z0-9_-]{22,64})/?$"#, parts.percentEncodedPath) {
            let params = query(parts.percentEncodedFragment)
            guard let key = params["k"], !key.trimmingCharacters(in: .whitespaces).isEmpty,
                  let code = params["code"], matches(#"^[A-Za-z0-9]{4,16}$"#, code)
            else { return nil }
            return PairingLink(
                baseUrl: origin,
                code: code.uppercased(),
                relayHostId: hostId,
                relayKey: key,
                lan: lanList(params["lan"]),
                relays: relayList(params["relays"]).filter { $0 != origin }
            )
        }
        let params = query(parts.percentEncodedQuery)
        guard let code = params["code"], matches(#"^[A-Za-z0-9]{4,16}$"#, code) else { return nil }
        return PairingLink(baseUrl: origin, code: code.uppercased(), lan: ([origin] + lanList(params["lan"])).uniqued())
    }

    private static func lanList(_ raw: String?) -> [String] {
        (raw ?? "").split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { matches(#"^[A-Za-z0-9.\-]+:\d{1,5}$"#, $0) }
            .map { "http://\($0)" }
            .uniqued()
    }

    private static func relayList(_ raw: String?) -> [String] {
        (raw ?? "").split(separator: ",")
            .map { String($0.trimmingCharacters(in: .whitespaces).trimmingTrailing("/")) }
            .filter { matches(#"^https?://[A-Za-z0-9.\-]+(:\d{1,5})?$"#, $0) }
            .uniqued()
    }

    private static func query(_ raw: String?) -> [String: String] {
        var out: [String: String] = [:]
        for part in (raw ?? "").split(separator: "&") {
            guard let at = part.firstIndex(of: "="), at != part.startIndex else { continue }
            let key = String(part[..<at])
            let value = String(part[part.index(after: at)...]).replacingOccurrences(of: "+", with: " ")
            if out[key] == nil { out[key] = value.removingPercentEncoding ?? value }
        }
        return out
    }

    static func matches(_ pattern: String, _ text: String) -> Bool {
        text.range(of: pattern, options: .regularExpression) != nil
    }

    private static func firstGroup(_ pattern: String, _ text: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let match = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              let r = Range(match.range(at: 1), in: text)
        else { return nil }
        return String(text[r])
    }
}

extension String {
    func trimmingTrailing(_ char: Character) -> Substring {
        var s = Substring(self)
        while s.last == char { s = s.dropLast() }
        return s
    }
}
