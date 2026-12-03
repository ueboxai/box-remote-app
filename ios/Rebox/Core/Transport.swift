import Foundation

/// One response. Binary bodies (images, audio, video) come in [bytes] with an empty [body]
struct HttpResult {
    var status: Int
    var body: String
    var bytes: Data? = nil
}

/// The connection closed, with the peer's close code: `4404` host offline, `4402` relay data used up,
/// `4029` too many phones; anything else is `1006`.
struct RouteClosed: Error {
    var code: Int
}

struct TimeoutError: Error {}

/// Errors that mean the route itself is broken (as opposed to the host answering with an error)
func isNetworkError(_ error: Error) -> Bool {
    if let url = error as? URLError { return url.code != .cancelled }
    return error is RouteClosed || error is TimeoutError
}

struct EventsCallbacks {
    var onOpen: () -> Void
    var onMessage: (String) -> Void
    var onClosed: (Int) -> Void
}

@MainActor
protocol EventsHandle: AnyObject {
    func send(_ text: String)
    func close()
}

/// A connection to one desktop app. After [close], pending requests fail and open event streams get `onClosed`.
@MainActor
protocol Transport: AnyObject {
    func request(_ method: String, _ path: String, body: String?, token: String?) async throws -> HttpResult
    func openEvents(_ callbacks: EventsCallbacks) -> EventsHandle
    func close()
}

/// Continuations keyed by id, each with its own timeout. Everything runs on the main actor.
@MainActor
final class Waiters<T> {
    private var waiting: [Int: CheckedContinuation<T, Error>] = [:]
    private var counter = 0

    func nextId() -> Int {
        counter += 1
        return counter
    }

    func wait(_ id: Int, timeout: TimeInterval) async throws -> T {
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (cont: CheckedContinuation<T, Error>) in
                if Task.isCancelled {
                    cont.resume(throwing: CancellationError())
                    return
                }
                waiting[id] = cont
                Task { @MainActor [weak self] in
                    try? await Task.sleep(for: .seconds(timeout))
                    self?.resume(id, .failure(TimeoutError()))
                }
            }
        } onCancel: {
            Task { @MainActor [weak self] in self?.resume(id, .failure(CancellationError())) }
        }
    }

    func resume(_ id: Int, _ result: Result<T, Error>) {
        waiting.removeValue(forKey: id)?.resume(with: result)
    }

    func resumeAll(_ result: Result<T, Error>) {
        let all = waiting
        waiting = [:]
        all.values.forEach { $0.resume(with: result) }
    }
}

/// Resumes a continuation once; later calls are ignored
@MainActor
final class Once<T> {
    private var cont: CheckedContinuation<T, Never>?

    init(_ cont: CheckedContinuation<T, Never>) {
        self.cont = cont
    }

    func resume(_ value: T) {
        cont?.resume(returning: value)
        cont = nil
    }
}

@MainActor
final class Ref<T> {
    var value: T
    init(_ value: T) { self.value = value }
}

/// A WebSocket that reports its end exactly once, with the close code. Pings every 20 seconds and
/// treats a missed pong as a dead connection, like OkHttp's ping interval on Android.
@MainActor
final class WebSocketConn: NSObject, URLSessionWebSocketDelegate {
    var onOpen: (() -> Void)?
    var onMessage: ((String) -> Void)?
    var onClose: ((Int) -> Void)?

    private var session: URLSession!
    private var task: URLSessionWebSocketTask!
    private var finished = false
    private var pinger: Task<Void, Never>?
    private var awaitingPong = false

    init(url: URL) {
        super.init()
        let config = URLSessionConfiguration.default
        // Liveness comes from the pings; the handshake has its own timeouts upstream
        config.timeoutIntervalForRequest = 86_400
        config.waitsForConnectivity = false
        session = URLSession(configuration: config, delegate: self, delegateQueue: .main)
        task = session.webSocketTask(with: url)
        task.maximumMessageSize = 8 * 1024 * 1024
    }

    func start() {
        task.resume()
        receive()
    }

    func send(_ text: String) {
        guard !finished else { return }
        task.send(.string(text)) { _ in }
    }

    /// Our side is done with it: no more callbacks
    func cancel() {
        finished = true
        teardown()
    }

    /// Ends it and reports [code] (used when the owner drops the whole route)
    func fail(_ code: Int) {
        teardown()
        finish(code)
    }

    private func teardown() {
        pinger?.cancel()
        task.cancel(with: .normalClosure, reason: nil)
        session.invalidateAndCancel()
    }

    private func finish(_ code: Int) {
        guard !finished else { return }
        finished = true
        teardown()
        onClose?(code)
    }

    private func receive() {
        task.receive { [weak self] result in
            Task { @MainActor in
                guard let self, !self.finished else { return }
                switch result {
                case .success(let message):
                    switch message {
                    case .string(let text): self.onMessage?(text)
                    case .data(let data): self.onMessage?(String(decoding: data, as: UTF8.self))
                    @unknown default: break
                    }
                    self.receive()
                case .failure:
                    // The close frame's code may land in didCloseWith just after this
                    try? await Task.sleep(for: .milliseconds(150))
                    self.finish(self.closeCode())
                }
            }
        }
    }

    private func closeCode() -> Int {
        let raw = task.closeCode.rawValue
        return raw == 0 ? 1006 : raw
    }

    private func startPings() {
        pinger = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(20))
                guard let self, !self.finished else { return }
                if self.awaitingPong {
                    self.finish(1006)
                    return
                }
                self.awaitingPong = true
                self.task.sendPing { [weak self] error in
                    Task { @MainActor in
                        guard let self else { return }
                        if error == nil { self.awaitingPong = false }
                    }
                }
            }
        }
    }

    nonisolated func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didOpenWithProtocol protocol: String?) {
        MainActor.assumeIsolated {
            guard !finished else { return }
            startPings()
            onOpen?()
        }
    }

    nonisolated func urlSession(
        _ session: URLSession,
        webSocketTask: URLSessionWebSocketTask,
        didCloseWith closeCode: URLSessionWebSocketTask.CloseCode,
        reason: Data?
    ) {
        let code = closeCode.rawValue
        MainActor.assumeIsolated { finish(code == 0 ? 1006 : code) }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        MainActor.assumeIsolated {
            guard !finished else { return }
            finish(closeCode())
        }
    }
}

func wsURL(_ base: String, _ path: String) -> URL? {
    var s = String(base.trimmingTrailing("/"))
    if s.hasPrefix("https") {
        s = "wss" + s.dropFirst(5)
    } else if s.hasPrefix("http") {
        s = "ws" + s.dropFirst(4)
    }
    return URL(string: s + path)
}

let sharedSession: URLSession = {
    let config = URLSessionConfiguration.default
    config.timeoutIntervalForRequest = 30
    config.waitsForConnectivity = false
    config.requestCachePolicy = .reloadIgnoringLocalCacheData
    config.urlCache = nil
    return URLSession(configuration: config)
}()

/// Direct LAN connection: plain HTTP and a WebSocket
@MainActor
final class LanTransport: Transport {
    private let baseUrl: String
    private var streams: [ObjectIdentifier: WebSocketConn] = [:]

    init(_ baseUrl: String) {
        self.baseUrl = baseUrl
    }

    func request(_ method: String, _ path: String, body: String?, token: String?) async throws -> HttpResult {
        guard let url = URL(string: String(baseUrl.trimmingTrailing("/")) + path) else { throw URLError(.badURL) }
        var request = URLRequest(url: url)
        request.httpMethod = method
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if method == "POST" {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = Data((body ?? "{}").utf8)
        }
        let (data, response) = try await sharedSession.data(for: request)
        let http = response as? HTTPURLResponse
        let type = http?.value(forHTTPHeaderField: "Content-Type") ?? ""
        let status = http?.statusCode ?? 0
        // Same rule as the relay: anything that isn't JSON or text is binary
        if !type.isEmpty, type.range(of: "json|text", options: .regularExpression) == nil {
            return HttpResult(status: status, body: "", bytes: data)
        }
        return HttpResult(status: status, body: String(decoding: data, as: UTF8.self))
    }

    func openEvents(_ callbacks: EventsCallbacks) -> EventsHandle {
        let handle = LanEventsHandle()
        guard let url = wsURL(baseUrl, "/rc/events") else {
            Task { @MainActor in callbacks.onClosed(1006) }
            return handle
        }
        let conn = WebSocketConn(url: url)
        let key = ObjectIdentifier(conn)
        streams[key] = conn
        conn.onOpen = callbacks.onOpen
        conn.onMessage = callbacks.onMessage
        conn.onClose = { [weak self] code in
            self?.streams.removeValue(forKey: key)
            callbacks.onClosed(code)
        }
        handle.conn = conn
        handle.onClose = { [weak self] in self?.streams.removeValue(forKey: key) }
        conn.start()
        return handle
    }

    func close() {
        let all = streams.values
        streams = [:]
        all.forEach { $0.fail(1006) }
    }
}

@MainActor
private final class LanEventsHandle: EventsHandle {
    var conn: WebSocketConn?
    var onClose: (() -> Void)?

    func send(_ text: String) {
        conn?.send(text)
    }

    func close() {
        conn?.cancel()
        onClose?()
    }
}
