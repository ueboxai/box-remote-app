import Foundation

/// Through a relay: requests and live events multiplexed over one encrypted WebSocket (protocol 6).
///
/// The host opens each channel with `hello` and a nonce; every frame we send carries that nonce and an
/// increasing sequence number. Frames from the host must have increasing numbers too, or they're dropped.
@MainActor
final class RelayTransport: Transport {
    private let url: URL?
    private let crypto: RelayCrypto?
    private var channel: Channel?
    private var closed = false
    private let requests = Waiters<HttpResult>()
    private var events: EventsBox?

    /// Close codes from the relay that the UI explains
    private static let relayCodes: Set<Int> = [4404, 4402, 4029]
    private static let helloTimeout: TimeInterval = 15
    private static let requestTimeout: TimeInterval = 30

    @MainActor
    private final class Channel {
        let conn: WebSocketConn
        let hello = Waiters<Void>()
        var ready = false
        var nonce = ""
        var outSeq: Int64 = 0
        var inSeq: Int64 = 0

        init(conn: WebSocketConn) {
            self.conn = conn
        }
    }

    private final class EventsBox {
        let callbacks: EventsCallbacks
        init(_ callbacks: EventsCallbacks) { self.callbacks = callbacks }
    }

    init(baseUrl: String, hostId: String, relayKey: String) {
        url = wsURL(baseUrl, "/relay/c/\(hostId)")
        crypto = RelayCrypto(key: relayKey, hostId: hostId)
    }

    private func openChannel() throws -> Channel {
        guard let url, crypto != nil else { throw RouteClosed(code: 1006) }
        let conn = WebSocketConn(url: url)
        let fresh = Channel(conn: conn)
        conn.onMessage = { [weak self, weak fresh] text in
            guard let self, let fresh else { return }
            self.receive(text, on: fresh)
        }
        // The relay closes first when the host is offline (4404), data is used up (4402) or there are too many phones (4029)
        conn.onClose = { [weak self, weak fresh] code in
            guard let self, let fresh else { return }
            self.drop(fresh, code)
        }
        channel = fresh
        conn.start()
        return fresh
    }

    private func receive(_ text: String, on target: Channel) {
        guard channel === target,
              let plain = crypto?.open(text),
              let frame = try? JSONDecoder().decode(RelayFrameIn.self, from: Data(plain.utf8)),
              frame.seq > target.inSeq
        else { return }
        target.inSeq = frame.seq
        switch frame.kind {
        case "hello":
            target.nonce = frame.nonce ?? ""
            target.ready = true
            target.hello.resumeAll(.success(()))
        case "res":
            guard let id = frame.id.flatMap(Int.init) else { return }
            let result: HttpResult
            if frame.encoding == "base64" {
                result = HttpResult(status: frame.status, body: "", bytes: Data(base64Encoded: frame.body ?? "") ?? Data())
            } else {
                result = HttpResult(status: frame.status, body: frame.body ?? "")
            }
            requests.resume(id, .success(result))
        case "ws-msg":
            if let data = frame.data { events?.callbacks.onMessage(data) }
        case "ws-close":
            // The host closed the event stream (token revoked and the like); the channel itself still works
            let box = events
            events = nil
            box?.callbacks.onClosed(frame.code)
        default:
            break
        }
    }

    /// This channel is gone: pending requests fail and the event stream gets the close code.
    private func drop(_ target: Channel, _ code: Int) {
        guard channel === target else { return }
        channel = nil
        target.conn.cancel()
        let error = RouteClosed(code: Self.relayCodes.contains(code) ? code : 1006)
        target.hello.resumeAll(.failure(error))
        requests.resumeAll(.failure(error))
        let box = events
        events = nil
        box?.callbacks.onClosed(error.code)
    }

    private func ensureOpen() async throws -> Channel {
        if closed { throw RouteClosed(code: 1006) }
        let current = try channel ?? openChannel()
        if current.ready { return current }
        do {
            try await current.hello.wait(current.hello.nextId(), timeout: Self.helloTimeout)
        } catch is TimeoutError {
            drop(current, 1006)
            throw TimeoutError()
        }
        return current
    }

    private func send(_ frame: RelayFrameOut) throws {
        guard let current = channel, current.ready, let crypto else { throw RouteClosed(code: 1006) }
        current.outSeq += 1
        var framed = frame
        framed.nonce = current.nonce
        framed.seq = current.outSeq
        guard let json = try? JSONEncoder().encode(framed), let sealed = crypto.seal(String(decoding: json, as: UTF8.self))
        else { throw RouteClosed(code: 1006) }
        current.conn.send(sealed)
    }

    func request(_ method: String, _ path: String, body: String?, token: String?) async throws -> HttpResult {
        _ = try await ensureOpen()
        let id = requests.nextId()
        try send(RelayFrameOut(
            kind: "req",
            id: String(id),
            method: method,
            path: path,
            headers: token.map { ["authorization": "Bearer \($0)"] } ?? [:],
            body: body
        ))
        return try await requests.wait(id, timeout: Self.requestTimeout)
    }

    func openEvents(_ callbacks: EventsCallbacks) -> EventsHandle {
        let box = EventsBox(callbacks)
        events = box
        let handle = RelayEventsHandle()
        handle.sendText = { [weak self] text in try? self?.send(RelayFrameOut(kind: "ws-send", data: text)) }
        handle.onClose = { [weak self] in
            if self?.events === box { self?.events = nil }
        }
        Task { @MainActor in
            do {
                _ = try await ensureOpen()
                // Closed before we got here
                guard events === box else { return }
                try send(RelayFrameOut(kind: "ws-open"))
                callbacks.onOpen()
            } catch {
                // drop() already reported it if the box is gone
                if events === box {
                    events = nil
                    callbacks.onClosed((error as? RouteClosed)?.code ?? 1006)
                }
            }
        }
        return handle
    }

    func close() {
        closed = true
        if let channel { drop(channel, 1006) }
    }
}

@MainActor
private final class RelayEventsHandle: EventsHandle {
    var sendText: ((String) -> Void)?
    var onClose: (() -> Void)?

    func send(_ text: String) {
        sendText?(text)
    }

    func close() {
        onClose?()
        sendText = nil
    }
}
