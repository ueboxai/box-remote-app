import Foundation

enum Route {
    case lan, relay
}

/// A computer may have several routes: a few LAN addresses and one or more relays. When a connection is
/// needed, both are tried at once: LAN addresses in parallel with `GET /rc/info`, each relay with a channel
/// that asks the host. LAN wins when it answers; otherwise the first relay to answer.
///
/// Probes are short. If nothing answered in time and nobody said no outright, the route isn't treated as
/// dead: an unprobed one is used and the real request waits with its usual timeout.
///
/// A failed request is never resent (a message may already have arrived); the route is just dropped, and
/// the next request or event reconnect picks again.
@MainActor
final class RouteTransport: Transport {
    private var lanUrls: [String]
    private let relays: [() -> Transport]
    private let instance: () -> String?
    private var current: Transport?
    private var choosing: Task<Chosen, Error>?
    private var stale = false
    private var doubtful = false
    private var shutDown = false
    private var busy = 0
    private var answers = 0

    var onRoute: ((Route?) -> Void)?

    private static let probeTimeout: TimeInterval = 2.5
    private static let relayProbeTimeout: TimeInterval = 8
    /// After a relay answers first, how long the LAN still gets
    private static let lanGrace: TimeInterval = 0.4
    /// The host answered, with an error
    private static let hostError = 1011

    private static let probeSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 2
        config.waitsForConnectivity = false
        return URLSession(configuration: config)
    }()

    init(lanUrls: [String], relays: [() -> Transport], instance: @escaping () -> String? = { nil }) {
        self.lanUrls = lanUrls
        self.relays = relays
        self.instance = instance
    }

    /// Requests answered so far. Unchanged after a while means nothing came back on the route
    var answered: Int { answers }
    var inFlight: Int { busy }

    func updateLan(_ urls: [String]) {
        lanUrls = urls
    }

    /// The route is certainly broken (network changed): drop it before the next use
    func reset() {
        stale = true
    }

    /// The route may be broken (app was in the background): drop it before the next use if nothing is in flight
    func refresh() {
        if current != nil { doubtful = true }
    }

    private struct Chosen {
        let transport: Transport
        let kind: Route
    }

    private func pick(lease: Bool = false) async throws -> Transport {
        if shutDown { throw RouteClosed(code: 1006) }
        if stale || (doubtful && busy == 0) {
            stale = false
            doubtful = false
            current?.close()
            current = nil
        }
        if let current {
            if lease { busy += 1 }
            return current
        }
        let task = choosing ?? Task { @MainActor in try await self.choose() }
        choosing = task
        let chosen: Chosen
        do {
            chosen = try await task.value
        } catch {
            if choosing == task { choosing = nil }
            throw error
        }
        if choosing == task {
            choosing = nil
            if shutDown {
                chosen.transport.close()
                throw RouteClosed(code: 1006)
            }
            current = chosen.transport
            onRoute?(chosen.kind)
        }
        if lease { busy += 1 }
        return current ?? chosen.transport
    }

    private struct LanPick {
        var url: String?
        /// Addresses that hadn't answered in time (not refused)
        var unsure: [String]
    }

    private struct RelayPick {
        var transport: Transport?
        var code: Int
        var unsure = false
    }

    private enum First {
        case lan(LanPick), relay(RelayPick)
    }

    private func choose() async throws -> Chosen {
        let urls = lanUrls
        let lan = Task { @MainActor in await self.fastestLan(urls) }
        let relay = Task { @MainActor in await self.fastestRelay() }
        var keepRelay = false
        defer {
            if !keepRelay {
                Task { @MainActor in await relay.value.transport?.close() }
            }
        }

        let first: First = await withCheckedContinuation { cont in
            let once = Once(cont)
            Task { @MainActor in once.resume(.lan(await lan.value)) }
            Task { @MainActor in once.resume(.relay(await relay.value)) }
        }
        var lanPick: LanPick?
        switch first {
        case .lan(let pick):
            lanPick = pick
        case .relay(let pick):
            // At home the LAN answers in tens of milliseconds; don't take the long way just because the relay was first
            lanPick = pick.transport == nil ? await lan.value : await withTimeout(Self.lanGrace) { await lan.value }
        }
        if let url = lanPick?.url {
            return Chosen(transport: LanTransport(url), kind: .lan)
        }
        let picked = await relay.value
        if let transport = picked.transport {
            keepRelay = true
            return Chosen(transport: transport, kind: .relay)
        }
        // The relay said why (host offline, data used up, too many phones)
        if picked.code != 1006 { throw RouteClosed(code: picked.code) }
        // Nothing answered. Use one that only timed out; when both sides only timed out, the relay
        if picked.unsure, let make = relays.first { return Chosen(transport: make(), kind: .relay) }
        let finalLan: LanPick
        if let lanPick { finalLan = lanPick } else { finalLan = await lan.value }
        guard let unsure = finalLan.unsure.first else { throw RouteClosed(code: 1006) }
        return Chosen(transport: LanTransport(unsure), kind: .lan)
    }

    private func withTimeout<T>(_ seconds: TimeInterval, _ body: @escaping @MainActor () async -> T) async -> T? {
        await withCheckedContinuation { (cont: CheckedContinuation<T?, Never>) in
            let once = Once(cont)
            Task { @MainActor in once.resume(await body()) }
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(seconds))
                once.resume(nil)
            }
        }
    }

    /// All LAN addresses in parallel; the first that answers
    private func fastestLan(_ urls: [String]) async -> LanPick {
        if urls.isEmpty { return LanPick(url: nil, unsure: []) }
        let refused = Ref(Set<String>())
        let done = Ref(0)
        let found: String? = await withCheckedContinuation { (cont: CheckedContinuation<String?, Never>) in
            let once = Once(cont)
            for url in urls {
                Task { @MainActor in
                    let answer = await self.reachable(url)
                    if answer == false { refused.value.insert(url) }
                    if answer == true { once.resume(url) }
                    done.value += 1
                    if done.value == urls.count { once.resume(nil) }
                }
            }
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(Self.probeTimeout))
                once.resume(nil)
            }
        }
        return LanPick(url: found, unsure: urls.filter { !refused.value.contains($0) })
    }

    /// One channel per relay, each asks the host `/rc/info`; the first to answer wins, the rest are closed
    private func fastestRelay() async -> RelayPick {
        if relays.isEmpty { return RelayPick(transport: nil, code: 1006) }
        let candidates = relays.map { $0() }
        let code = Ref(1006)
        let done = Ref(0)
        let (winner, finished): (Transport?, Bool) = await withCheckedContinuation { cont in
            let once = Once(cont)
            for transport in candidates {
                Task { @MainActor in
                    let failure = await self.probeRelay(transport)
                    if let failure, failure != 1006 { code.value = failure }
                    if failure == nil {
                        once.resume((transport, true))
                    } else if failure == Self.hostError {
                        // The host answered with an error: every relay reaches the same host, no point waiting
                        once.resume((nil, true))
                    }
                    done.value += 1
                    if done.value == candidates.count { once.resume((nil, true)) }
                }
            }
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(Self.relayProbeTimeout))
                once.resume((nil, false))
            }
        }
        candidates.filter { $0 !== winner }.forEach { $0.close() }
        return RelayPick(transport: winner, code: code.value, unsure: !finished)
    }

    /// Nil when it works, otherwise a close code
    private func probeRelay(_ transport: Transport) async -> Int? {
        do {
            let result = try await transport.request("GET", "/rc/info", body: nil, token: nil)
            return (200..<300).contains(result.status) ? nil : Self.hostError
        } catch {
            return (error as? RouteClosed)?.code ?? 1006
        }
    }

    /// True when it answers as this host, false when refused or another computer, nil when it timed out
    private func reachable(_ url: String) async -> Bool? {
        guard let target = URL(string: String(url.trimmingTrailing("/")) + "/rc/info") else { return false }
        do {
            let (data, response) = try await Self.probeSession.data(from: target)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return false }
            guard let expected = instance() else { return true }
            let actual = (try? JSONDecoder().decode(HostInfo.self, from: data))?.instance
            // Old hosts don't report an instance: only check that it answers
            return actual == nil || actual == expected
        } catch let error as URLError where error.code == .timedOut {
            return nil
        } catch {
            return false
        }
    }

    private func invalidate(_ target: Transport) {
        guard current === target else { return }
        current = nil
        target.close()
    }

    func request(_ method: String, _ path: String, body: String?, token: String?) async throws -> HttpResult {
        let transport = try await pick(lease: true)
        defer { busy -= 1 }
        do {
            let result = try await transport.request(method, path, body: body, token: token)
            answers += 1
            if current === transport { doubtful = false }
            return result
        } catch {
            if isNetworkError(error) { invalidate(transport) }
            throw error
        }
    }

    /// Every event reconnect goes through route picking: the current route if it's still good, a new one otherwise
    func openEvents(_ callbacks: EventsCallbacks) -> EventsHandle {
        let handle = RouteEventsHandle()
        handle.task = Task { @MainActor [weak self] in
            guard let self else { return }
            let transport: Transport
            do {
                transport = try await pick()
            } catch {
                if !handle.closed { callbacks.onClosed((error as? RouteClosed)?.code ?? 1006) }
                return
            }
            if handle.closed { return }
            let inner = transport.openEvents(EventsCallbacks(
                onOpen: callbacks.onOpen,
                onMessage: callbacks.onMessage,
                onClosed: { [weak self] code in
                    // 4003 is the host rejecting the token; the route itself is fine
                    if code != 4003 { self?.invalidate(transport) }
                    callbacks.onClosed(code)
                }
            ))
            handle.attach(inner)
        }
        return handle
    }

    func close() {
        shutDown = true
        choosing = nil
        current?.close()
        current = nil
    }
}

@MainActor
private final class RouteEventsHandle: EventsHandle {
    var task: Task<Void, Never>?
    private(set) var closed = false
    private var inner: EventsHandle?
    /// Sent before the route was picked (the auth message): replayed once it is
    private var early: [String] = []

    func attach(_ handle: EventsHandle) {
        inner = handle
        early.forEach(handle.send)
        early = []
    }

    func send(_ text: String) {
        if let inner { inner.send(text) } else if !closed { early.append(text) }
    }

    func close() {
        closed = true
        early = []
        inner?.close()
        task?.cancel()
    }
}
