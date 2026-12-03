import Combine
import Foundation
import OSLog
import UIKit

/// The connection to the current computer. When it can't connect it says whose side the problem is on:
/// no network on the phone, the computer is offline, relay data used up, or too many phones. All of them retry.
enum LinkState {
    case idle, connecting, online, offline, noNetwork, hostOffline, quota, full, unauthorized
}

/// One chat as the phone sees it: the messages on disk plus the turn that is running
struct ChatState: Equatable {
    var loaded = false
    var messages: [ChatMessage] = []
    var pending: [RunEvent] = []
    var liveTools: [String] = []
    var running = false
    var error: String?
    var settings: ChatSettings?
    /// The running turn in order: text, tools, steers
    var liveParts: [TimelineItem] = []
    /// Last sequence number received in this turn
    var liveSeq: Int64 = 0
    /// `/goal`'s objective; nil when there is none
    var goal: GoalState?
    /// Team mode; nil when the chat never ran a team
    var team: RemoteTeam?
    /// Steps team members just took, newest last (at most 40)
    var teamFeed: [TeamLine] = []

    /// Applies a text or tool event; one whose sequence number isn't newer was already received
    func applyLive(_ event: RunEvent) -> ChatState {
        var next = self
        if let seq = event.seq {
            if seq <= liveSeq { return self }
            next.liveSeq = seq
        }
        switch event.type {
        case "text":
            next.running = true
            next.liveParts = liveParts.appendingText(event.text ?? "")
        case "tool":
            let name = event.toolName ?? ""
            next.running = true
            next.liveTools.append(name)
            next.liveParts.append(TimelineItem(kind: "tool", name: name))
        default:
            break
        }
        return next
    }

    /// The turn ended: keep what's on screen as a temporary reply so it doesn't vanish and come back.
    /// The message read from disk replaces it.
    func settled() -> ChatState {
        if !running && liveParts.isEmpty { return self }
        var next = self
        let text = liveParts.filter { $0.kind == "text" }.map { $0.text ?? "" }.joined()
        if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !liveTools.isEmpty {
            next.messages.append(ChatMessage(
                id: livePrefix + UUID().uuidString,
                role: "assistant",
                text: text,
                tools: liveTools,
                timeline: liveParts.contains { $0.kind == "steer" } ? liveParts : []
            ))
        }
        next.running = false
        next.liveTools = []
        next.liveParts = []
        return next
    }

    func clearingLive() -> ChatState {
        var next = self
        next.liveTools = []
        next.liveParts = []
        return next
    }
}

extension Array where Element == TimelineItem {
    func appendingText(_ text: String) -> [TimelineItem] {
        guard !text.isEmpty else { return self }
        var out = self
        if let last = out.last, last.kind == "text" {
            out[out.count - 1].text = (last.text ?? "") + text
        } else {
            out.append(TimelineItem(kind: "text", text: text))
        }
        return out
    }
}

/// Id prefix of a finished reply that hasn't been read back from the host yet
let livePrefix = "live-"

/// The protocol version this app speaks (docs/PROTOCOL.md)
let supportedProtocol = 1

private let log = Logger(subsystem: "ai.uebox.rebox", category: "remote")

@MainActor
final class ChatModel: ObservableObject {
    @Published var state = ChatState()

    init(loaded: Bool = false) {
        state.loaded = loaded
    }
}

/// The connection to the current computer, the chat cache and live progress.
@MainActor
final class Remote: ObservableObject {
    @Published private(set) var host: Host?
    @Published private(set) var link: LinkState = .idle
    /// Models, approval levels and projects; stays nil on hosts without the `settings` feature
    @Published private(set) var options: RemoteOptions?
    @Published private(set) var features: Set<String> = []
    @Published private(set) var chats: [ChatSummary] = []
    @Published private(set) var chatsLoading = false
    @Published private(set) var route: Route?

    let store: HostStore
    private let network = NetworkWatch()
    private var models: [String: ChatModel] = [:]
    private var transport: RouteTransport?
    private var api: RemoteApi?
    private var secrets: HostSecrets?
    private var readies = 0
    private var events: EventsHandle?
    private var reconnectTask: Task<Void, Never>?
    private var watchdog: Task<Void, Never>?
    private var networkTask: Task<Void, Never>?
    private var retry = 0
    private var reloadTasks: [String: Task<Void, Never>] = [:]
    private var teamTasks: [String: Task<Void, Never>] = [:]
    private var archiving: [String: Task<Void, Never>] = [:]
    private var foreground = false
    /// Recent text and tool events per chat: ones that arrive while the chat is being read are applied after
    private var recent: [String: [RunEvent]] = [:]
    private let images = NSCache<NSString, UIImage>()
    private var subscriptions = Set<AnyCancellable>()
    private var lastNetwork: String?

    private static let connectTimeout: Duration = .seconds(25)
    private static let verifyTimeout: TimeInterval = 5
    /// With requests in flight, how long without any answer before the route counts as broken
    private static let stallTimeout: TimeInterval = 15
    private static let lanEndpoint = #"^\d{1,3}(\.\d{1,3}){3}:\d{1,5}$"#

    init(store: HostStore) {
        self.store = store
        images.totalCostLimit = 48 * 1024 * 1024
        lastNetwork = network.current
        store.$hosts.combineLatest(store.$activeId)
            .map { hosts, active in hosts.first { $0.id == active } ?? hosts.first }
            .removeDuplicates()
            .sink { [weak self] next in self?.hostChanged(next) }
            .store(in: &subscriptions)
        network.onChange = { [weak self] _ in self?.networkChanged() }
    }

    private var wantEvents: Bool { foreground }

    private func hostChanged(_ next: Host?) {
        if let next, let current = host, next.id == current.id, next.pairedAt == current.pairedAt {
            // Same pairing, only what the host reported changed: keep the connection, use the new addresses next time
            host = next
            transport?.updateLan(next.lanUrls)
        } else {
            switchTo(next)
        }
    }

    private func switchTo(_ next: Host?) {
        disconnectEvents()
        api = nil
        secrets = nil
        transport?.close()
        transport = nil
        route = nil
        options = nil
        features = []
        models = [:]
        recent = [:]
        chats = []
        host = next
        guard let next else {
            link = .idle
            return
        }
        guard let stored = store.secrets(next.id) else {
            link = .unauthorized
            return
        }
        secrets = stored
        let routes = routesFor(lan: next.lanUrls, relayOrigins: next.relayOrigins, relayHostId: next.relayHostId,
                               relayKey: stored.relayKey) { [weak self] in self?.host?.instance }
        routes.onRoute = { [weak self] in self?.route = $0 }
        transport = routes
        api = RemoteApi(routes, token: stored.token)
        refreshChats()
        refreshCapabilities()
        if wantEvents { connectEvents() }
    }

    private func routesFor(lan: [String], relayOrigins: [String], relayHostId: String?, relayKey: String?,
                           instance: @escaping () -> String? = { nil }) -> RouteTransport {
        var relays: [() -> Transport] = []
        if let relayHostId, let relayKey {
            relays = relayOrigins.map { origin in { RelayTransport(baseUrl: origin, hostId: relayHostId, relayKey: relayKey) } }
        }
        return RouteTransport(lanUrls: lan, relays: relays, instance: instance)
    }

    // MARK: Lifecycle

    func setForeground(_ value: Bool) {
        let cameForward = value && !foreground
        foreground = value
        if !wantEvents {
            disconnectEvents()
            return
        }
        guard host != nil else { return }
        if events == nil {
            // Not connected (dropped in the background, or waiting for a retry): connect now, no backoff
            reconnectNow(hard: false)
            verifyLink()
        } else if cameForward && link == .online {
            refreshChats()
            verifyLink()
        }
    }

    private func networkChanged() {
        networkTask?.cancel()
        networkTask = Task { @MainActor in
            // The system reports a change several times in a row; wait for it to settle
            try? await Task.sleep(for: .milliseconds(400))
            if Task.isCancelled { return }
            let now = network.current
            guard now != lastNetwork else { return }
            lastNetwork = now
            guard host != nil else { return }
            if now == nil {
                disconnectEvents()
                transport?.reset()
                if link != .unauthorized { link = .noNetwork }
                scheduleReconnect()
            } else {
                reconnectNow(hard: true)
            }
        }
    }

    /// Asks the host what it supports; with `settings`, also loads the options
    func refreshCapabilities() {
        guard let api, let hostId = host?.id else { return }
        Task {
            guard let info = try? await api.info(), self.api === api else { return }
            features = Set(info.features)
            rememberRoutes(hostId, info)
            if info.features.contains("settings") {
                do {
                    let opts = try await api.options()
                    if self.api === api { options = opts }
                } catch {
                    log.error("options: \(String(describing: error), privacy: .public)")
                }
            }
        }
    }

    /// The host reported its instance id and current LAN addresses: remember them so a new address is found next time
    private func rememberRoutes(_ hostId: String, _ info: HostInfo) {
        let reported = info.lan?.filter { PairingLink.matches(Self.lanEndpoint, $0) }.map { "http://\($0)" }
        store.update(hostId) { host in
            var next = host
            next.instance = info.instance ?? host.instance
            next.lanReported = reported ?? host.lanReported
            return next
        }
    }

    // MARK: Pairing

    /// Exchanges a pairing link for a token, saves it and switches to it. Throws [RemoteError] or a network error
    func pair(_ link: PairingLink) async throws {
        let relayOrigins = link.relayHostId != nil ? [link.baseUrl] + link.relays : []
        let routes = routesFor(lan: link.lan, relayOrigins: relayOrigins, relayHostId: link.relayHostId, relayKey: link.relayKey)
        defer { routes.close() }
        let result = try await RemoteApi(routes, token: nil).pair(code: link.code, deviceName: UIDevice.current.name)
        if result.proto > supportedProtocol { throw RemoteError(status: 426, code: "protocolTooNew") }
        let name = result.host.flatMap { $0.isEmpty ? nil : $0 }
            ?? (link.relayHostId != nil ? "Rebox" : URL(string: link.baseUrl)?.host ?? link.baseUrl)
        let host = Host(
            id: UUID().uuidString,
            name: name,
            baseUrl: link.baseUrl,
            relayHostId: link.relayHostId,
            scope: result.scope,
            product: result.product?.name,
            lan: link.lan,
            relays: link.relays,
            instance: result.instance
        )
        try store.save(host, secrets: HostSecrets(token: result.token, relayKey: link.relayKey))
    }

    func switchHost(_ hostId: String) {
        store.setActive(hostId)
    }

    func forget(_ hostId: String) {
        store.remove(hostId)
    }

    // MARK: Chats

    func refreshChats() {
        refreshChats(announce: false)
    }

    private func refreshChats(announce: Bool) {
        guard let api else { return }
        Task {
            chatsLoading = true
            defer { if self.api === api { chatsLoading = false } }
            do {
                let list = try await api.chats()
                guard self.api === api else { return }
                chats = list
                if events == nil {
                    // Reading worked without live events: connect them if wanted (pull to refresh doubles as a retry)
                    if wantEvents {
                        retry = 0
                        connectEvents()
                    } else {
                        link = .online
                    }
                }
            } catch {
                if self.api === api { onFailure(error) }
            }
        }
    }

    func model(_ chatId: String) -> ChatModel {
        if let existing = models[chatId] { return existing }
        let fresh = ChatModel()
        models[chatId] = fresh
        return fresh
    }

    private func update(_ chatId: String, _ change: (inout ChatState) -> Void) {
        let target = model(chatId)
        var state = target.state
        change(&state)
        if state != target.state { target.state = state }
    }

    func loadChat(_ chatId: String, attempt: Int = 0) {
        guard let api else { return }
        Task {
            do {
                let detail = try await api.chat(chatId)
                guard self.api === api else { return }
                let last = detail.messages.last
                let typing = last?.status == "typing"
                let current = model(chatId).state
                // The turn ended and a temporary reply is on screen, but the host hasn't written the final one yet
                // (it saves every 2 seconds): wait and read again rather than shrink what was just shown
                if current.messages.last?.id.hasPrefix(livePrefix) == true, !current.running,
                   typing || last?.role != "assistant", attempt < 4 {
                    try? await Task.sleep(for: .seconds(1.5))
                    loadChat(chatId, attempt: attempt + 1)
                    return
                }
                let buffered = recent[chatId] ?? []
                update(chatId) { state in
                    state.loaded = true
                    state.messages = detail.messages
                    state.pending = detail.pending
                    state.error = nil
                    if let live = detail.live {
                        // The host gave the turn so far: continue from it, then apply what arrived meanwhile
                        state.running = true
                        state.liveParts = live.parts
                        state.liveTools = live.parts.filter { $0.kind == "tool" }.compactMap(\.name)
                        state.liveSeq = live.seq
                        state = buffered.filter { ($0.seq ?? 0) > live.seq }.reduce(state) { $0.applyLive($1) }
                    } else {
                        state.running = typing
                        if !typing { state = state.clearingLive() }
                    }
                }
            } catch {
                guard self.api === api else { return }
                update(chatId) { state in
                    state.loaded = true
                    state.error = "\(error)"
                }
                onFailure(error)
            }
        }
    }

    // MARK: Actions

    /// Nil on success, otherwise the error code
    func send(_ chatId: String, text: String, attachments: [Attachment] = []) async -> String? {
        await act { api in
            let steered = try await api.send(chatId, text: text, files: attachments.compactMap(\.uploadId))
            self.update(chatId) { state in
                if steered {
                    // The host added it to the run in progress: draw it where the run is now
                    state.running = true
                    state.liveParts.append(TimelineItem(kind: "steer", text: text))
                } else {
                    state.messages.append(self.localUserMessage(text, attachments))
                    state.running = true
                    state = state.clearingLive()
                }
            }
        }
    }

    private func localUserMessage(_ text: String, _ attachments: [Attachment]) -> ChatMessage {
        ChatMessage(
            id: "local-\(UUID().uuidString)",
            role: "user",
            text: text,
            files: attachments.filter { !$0.isImage }.map { FileRef(name: $0.name, kind: fileKind($0.name)) },
            localImages: attachments.filter(\.isImage).map(\.data)
        )
    }

    /// Sends one attachment to the host in chunks and returns its upload id. [progress] gets 0…1
    func upload(_ item: Attachment, progress: @escaping (Double) -> Void) async throws -> String {
        guard let api else { throw RemoteError(status: 0, code: "offline") }
        if item.data.count > maxUploadBytes { throw RemoteError(status: 413, code: "tooLarge") }
        if item.data.isEmpty { throw RemoteError(status: 400, code: "empty") }
        let id = try await api.uploadBegin(name: item.name, size: item.data.count, mime: item.mime)
        var offset = 0
        var index = 0
        while offset < item.data.count {
            let end = min(offset + uploadChunkBytes, item.data.count)
            try await api.uploadChunk(id, index: index, data: item.data[offset..<end].base64EncodedString())
            offset = end
            index += 1
            progress(Double(offset) / Double(item.data.count))
        }
        try await api.uploadFinish(id)
        return id
    }

    func newChat(text: String, model: ModelRef?, approvalMode: String?, project: ProjectRef?,
                 attachments: [Attachment] = []) async -> Result<String, Error> {
        guard let api else { return .failure(RemoteError(status: 0, code: "offline")) }
        do {
            guard let chatId = try await api.newChat(text: text, model: model, approvalMode: approvalMode, project: project,
                                                     files: attachments.compactMap(\.uploadId)) else {
                return .failure(RemoteError(status: 0, code: "offline"))
            }
            var state = ChatState()
            state.loaded = true
            state.messages = [localUserMessage(text, attachments)]
            state.running = true
            self.model(chatId).state = state
            let title = text.isEmpty ? attachments.first?.name ?? "" : text
            chats.insert(ChatSummary(id: chatId, title: String(title.prefix(20)), updatedAt: Date().timeIntervalSince1970 * 1000, running: true), at: 0)
            return .success(chatId)
        } catch {
            onFailure(error)
            return .failure(error)
        }
    }

    func stop(_ chatId: String) async -> String? {
        await act { try await $0.stop(chatId) }
    }

    func approve(_ chatId: String, toolCallId: String, verdict: String) async -> String? {
        await act { api in
            try await api.approve(chatId, toolCallId: toolCallId, verdict: verdict)
            self.dropPending(chatId, toolCallId)
        }
    }

    func answer(_ chatId: String, toolCallId: String, action: String, answers: [String]?) async -> String? {
        await act { api in
            try await api.answer(chatId, toolCallId: toolCallId, action: action, answers: answers)
            self.dropPending(chatId, toolCallId)
        }
    }

    func compact(_ chatId: String) async -> String? {
        await act { api in
            let result = try await api.compact(chatId)
            self.update(chatId) { state in
                state.settings?.contextUsage = ContextUsage(tokens: result.tokensAfter, contextWindow: result.contextWindow)
            }
        }
    }

    /// Regenerates this reply: drop it and everything after on the phone, then wait for the new turn
    func regenerate(_ chatId: String, messageId: String) async -> String? {
        await act { api in
            try await api.regenerate(chatId, messageId: messageId)
            self.update(chatId) { state in
                if let index = state.messages.firstIndex(where: { $0.id == messageId }) {
                    state.messages = Array(state.messages.prefix(index))
                }
                state.running = true
                state = state.clearingLive()
            }
        }
    }

    func edit(_ chatId: String, messageId: String, text: String) async -> String? {
        await act { api in
            try await api.edit(chatId, messageId: messageId, text: text)
            self.update(chatId) { state in
                if let index = state.messages.firstIndex(where: { $0.id == messageId }) {
                    state.messages = Array(state.messages.prefix(index))
                }
                state.messages.append(ChatMessage(id: "local-\(UUID().uuidString)", role: "user", text: text))
                state.running = true
                state = state.clearingLive()
            }
        }
    }

    // MARK: Goal, team, changes

    /// Rereads the chat's goal: on open, and when a turn starts and ends
    func loadGoal(_ chatId: String) {
        guard let api, features.contains("goal") else { return }
        Task {
            guard let goal = try? await api.goal(chatId), self.api === api else { return }
            update(chatId) { $0.goal = goal }
        }
    }

    func loadTeam(_ chatId: String) {
        guard let api, features.contains("team") else { return }
        Task {
            guard let team = try? await api.team(chatId), self.api === api else { return }
            update(chatId) { $0.team = team }
        }
    }

    /// The host announces every board change; several members starting at once come in a burst
    private func scheduleTeamReload(_ chatId: String) {
        teamTasks[chatId]?.cancel()
        teamTasks[chatId] = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(400))
            if !Task.isCancelled { loadTeam(chatId) }
        }
    }

    func teamReport(_ chatId: String, jobId: String) async -> String? {
        try? await api?.teamReport(chatId, jobId: jobId)
    }

    func diff(_ chatId: String, changeId: String) async throws -> FileDiff {
        guard let api else { throw RemoteError(status: 0, code: "offline") }
        return try await api.diff(chatId, changeId: changeId)
    }

    // MARK: Downloads

    /// Downloads a tool output (audio, video, model) to the cache and returns the file. A finished download
    /// of the same size is reused. [progress] gets 0…1
    func download(_ chatId: String, output: OutputRef, progress: @escaping (Double) -> Void) async throws -> URL {
        guard let api else { throw RemoteError(status: 0, code: "offline") }
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("outputs", isDirectory: true)
            .appendingPathComponent(safeFileName("\(host?.id ?? "")-\(chatId)-\(output.id)"), isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let target = folder.appendingPathComponent(safeFileName(output.name))
        if let size = try? target.resourceValues(forKeys: [.fileSizeKey]).fileSize, output.size > 0, Int64(size) == output.size {
            return target
        }
        var data = Data()
        var part = 0
        while let bytes = try await api.outputPart(chatId, outputId: output.id, part: part), !bytes.isEmpty {
            data.append(bytes)
            part += 1
            if output.size > 0 {
                progress(min(1, Double(data.count) / Double(output.size)))
                if Int64(data.count) >= output.size { break }
            }
        }
        if data.isEmpty { throw RemoteError(status: 404, code: "notFound") }
        try data.write(to: target, options: .atomic)
        return target
    }

    /// The image as stored on the host, for sharing; falls back to the 1280 px version on hosts without originals.
    /// Over the relay without a plan this throws 402
    func originalImage(_ chatId: String, mediaId: String) async throws -> URL {
        guard let api else { throw RemoteError(status: 0, code: "offline") }
        var data = Data()
        if features.contains("mediaOriginal") {
            var part = 0
            while let bytes = try await api.mediaOriginalPart(chatId, mediaId: mediaId, part: part), !bytes.isEmpty {
                data.append(bytes)
                part += 1
                if bytes.count < 512 * 1024 { break }
            }
        }
        if data.isEmpty, let full = try await api.image(chatId, mediaId: mediaId, full: true) { data = full }
        if data.isEmpty { throw RemoteError(status: 404, code: "notFound") }
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent("rebox-\(safeFileName(mediaId)).\(imageExtension(data))")
        try data.write(to: file, options: .atomic)
        return file
    }

    // MARK: Settings

    func loadSettings(_ chatId: String) {
        guard let api, features.contains("settings") else { return }
        Task {
            do {
                let settings = try await api.settings(chatId)
                if self.api === api { update(chatId) { $0.settings = settings } }
            } catch {
                log.error("settings: \(String(describing: error), privacy: .public)")
            }
        }
    }

    /// Changes the model, thinking level or approval level: on the phone first, then pulled back if the host refused
    func setSettings(_ chatId: String, model: ModelRef? = nil, approvalMode: String? = nil, thinkingLevel: String? = nil) async -> String? {
        update(chatId) { state in
            if let model { state.settings?.model = model }
            if let approvalMode { state.settings?.approvalMode = approvalMode }
            if let thinkingLevel { state.settings?.thinkingLevel = thinkingLevel }
        }
        let error = await act { try await $0.setSettings(chatId, model: model, approvalMode: approvalMode, thinkingLevel: thinkingLevel) }
        loadSettings(chatId)
        return error
    }

    func reloadOptions() {
        guard let api, features.contains("settings") else { return }
        Task {
            if let opts = try? await api.options(), self.api === api { options = opts }
        }
    }

    // MARK: Managing chats

    func rename(_ chatId: String, title: String) async -> String? {
        chats = chats.map { chat in
            var c = chat
            if c.id == chatId { c.title = title }
            return c
        }
        defer { refreshChats() }
        return await act { try await $0.rename(chatId, title: title) }
    }

    func pin(_ chatId: String, pinned: Bool) async -> String? {
        chats = sortChats(chats.map { chat in
            var c = chat
            if c.id == chatId { c.pinned = pinned }
            return c
        })
        defer { refreshChats() }
        return await act { try await $0.pin(chatId, pinned: pinned) }
    }

    /// Runs on its own so leaving the list doesn't cut it off, and undo can wait for it to reach the host
    func archive(_ chatId: String) {
        let chat = chats.first { $0.id == chatId }
        chats.removeAll { $0.id == chatId }
        archiving[chatId] = Task {
            if await act({ try await $0.archive(chatId) }) != nil, let chat, !chats.contains(where: { $0.id == chatId }) {
                chats = sortChats(chats + [chat])
            }
            archiving[chatId] = nil
        }
    }

    /// Undo archive: put it back. Archiving also unpinned it on the host, so pin it again
    func unarchive(_ chat: ChatSummary) async -> String? {
        chats = sortChats(chats.filter { $0.id != chat.id } + [chat])
        // Undo sent before the archive reached the host could overtake it
        await archiving[chat.id]?.value
        defer { refreshChats() }
        return await act { api in
            try await api.archive(chat.id, archived: false)
            if chat.pinned { try await api.pin(chat.id, pinned: true) }
        }
    }

    func delete(_ chatId: String) async -> String? {
        let before = chats
        chats.removeAll { $0.id == chatId }
        let error = await act { try await $0.delete(chatId) }
        if error != nil { chats = before }
        return error
    }

    private func sortChats(_ list: [ChatSummary]) -> [ChatSummary] {
        list.sorted { a, b in a.pinned != b.pinned ? a.pinned : a.updatedAt > b.updatedAt }
    }

    func title(of chatId: String) -> String? {
        chats.first { $0.id == chatId }?.title
    }

    // MARK: Images

    func image(_ chatId: String, mediaId: String, full: Bool) async -> UIImage? {
        let key = "\(host?.id ?? "")|\(chatId)|\(mediaId)|\(full)" as NSString
        if let cached = images.object(forKey: key) { return cached }
        guard let api, let data = try? await api.image(chatId, mediaId: mediaId, full: full),
              let image = UIImage(data: data)
        else { return nil }
        images.setObject(image, forKey: key, cost: data.count * 4)
        return image
    }

    // MARK: Helpers

    private func act(_ block: (RemoteApi) async throws -> Void) async -> String? {
        guard let api else { return "offline" }
        do {
            try await block(api)
            return nil
        } catch let error as RemoteError {
            onFailure(error)
            return error.code
        } catch {
            onFailure(error)
            return "offline"
        }
    }

    private func dropPending(_ chatId: String, _ toolCallId: String) {
        update(chatId) { $0.pending.removeAll { $0.toolCallId == toolCallId } }
    }

    private func onFailure(_ error: Error) {
        if let remote = error as? RemoteError, remote.unauthorized {
            link = .unauthorized
        } else if isNetworkError(error), events == nil, link == .online {
            // Without live events (in the background), request results are how we know
            link = offlineState((error as? RouteClosed)?.code ?? 1006)
        }
    }

    private func offlineState(_ code: Int) -> LinkState {
        if network.current == nil { return .noNetwork }
        switch code {
        case 4404: return .hostOffline
        case 4402: return .quota
        case 4029: return .full
        default: return .offline
        }
    }

    // MARK: Live events

    private func connectEvents() {
        guard events == nil, let transport, let token = secrets?.token else { return }
        link = .connecting
        let answeredBefore = transport.answered
        let holder = Ref<EventsHandle?>(nil)
        let handle = transport.openEvents(EventsCallbacks(
            onOpen: { [weak self] in
                guard let self, let mine = holder.value, self.events === mine else { return }
                let auth = (try? JSONSerialization.data(withJSONObject: ["type": "auth", "token": token]))
                    .map { String(decoding: $0, as: UTF8.self) } ?? ""
                mine.send(auth)
            },
            onMessage: { [weak self] text in
                guard let self, let mine = holder.value, self.events === mine,
                      let event = try? JSONDecoder().decode(RunEvent.self, from: Data(text.utf8))
                else { return }
                self.onEvent(event)
            },
            onClosed: { [weak self] code in
                guard let self, let mine = holder.value, self.events === mine else { return }
                self.events = nil
                self.watchdog?.cancel()
                if code == 4003 {
                    self.link = .unauthorized
                    return
                }
                self.link = self.offlineState(code)
                self.scheduleReconnect()
            }
        ))
        holder.value = handle
        events = handle
        watchdog?.cancel()
        watchdog = Task { @MainActor in
            try? await Task.sleep(for: Self.connectTimeout)
            // Never got `ready` (frames lost, host stuck): don't hang on "connecting", try another route
            guard !Task.isCancelled, events === handle, link == .connecting else { return }
            events = nil
            handle.close()
            // Nothing at all came back meanwhile: the route is dead. Otherwise only events failed; don't cut transfers
            if transport.answered == answeredBefore { transport.reset() } else { transport.refresh() }
            link = offlineState(1006)
            scheduleReconnect()
        }
    }

    private func disconnectEvents() {
        reconnectTask?.cancel()
        watchdog?.cancel()
        let handle = events
        events = nil
        handle?.close()
    }

    private func scheduleReconnect() {
        guard wantEvents else { return }
        reconnectTask?.cancel()
        let delay = min(30.0, pow(2.0, Double(min(retry, 5))))
        retry += 1
        reconnectTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(delay))
            if !Task.isCancelled, wantEvents, events == nil { connectEvents() }
        }
    }

    /// Reconnects now without backoff. [hard]: the network changed, so the old route is certainly dead.
    private func reconnectNow(hard: Bool) {
        guard let transport else { return }
        if hard { transport.reset() } else { transport.refresh() }
        if link == .unauthorized {
            // The host rejected the token; don't keep hitting it. One read with the token tells whether it's really bad
            refreshChats()
            return
        }
        retry = 0
        disconnectEvents()
        if wantEvents { connectEvents() }
    }

    /// Back in the foreground the connection may look alive but be dead (process frozen, network dropped).
    /// Ask the lightest question; with no answer for a few seconds, drop the route and start over.
    private func verifyLink() {
        guard let api, let transport else { return }
        let answeredBefore = transport.answered
        let readiesBefore = readies
        Task { @MainActor in
            let answered: Bool? = await withCheckedContinuation { cont in
                let once = Once(cont)
                Task { @MainActor in
                    do {
                        _ = try await api.info()
                        once.resume(true)
                    } catch {
                        once.resume(false)
                    }
                }
                Task { @MainActor in
                    try? await Task.sleep(for: .seconds(Self.verifyTimeout))
                    once.resume(nil)
                }
            }
            if answered != nil { return }
            let quiet = { transport.answered == answeredBefore && self.readies == readiesBefore }
            var waited = Self.verifyTimeout
            while waited < Self.stallTimeout, transport.inFlight > 0, quiet() {
                try? await Task.sleep(for: .seconds(1))
                waited += 1
            }
            if self.api === api, quiet(), link != .unauthorized { reconnectNow(hard: true) }
        }
    }

    private func onEvent(_ event: RunEvent) {
        if event.type == "ready" {
            retry = 0
            readies += 1
            watchdog?.cancel()
            link = .online
            // Events sent while disconnected were missed: reread open chats; running ones continue from the host's state
            for (chatId, chat) in models where chat.state.loaded { loadChat(chatId) }
            refreshChats(announce: true)
            refreshCapabilities()
            return
        }
        guard let chatId = event.chatId else { return }
        switch event.type {
        case "started":
            recent[chatId] = []
            update(chatId) { state in
                state.running = true
                state = state.clearingLive()
                state.liveSeq = event.seq ?? 0
            }
            markRunning(chatId, true)
            loadGoal(chatId)
        case "text", "tool":
            var list = recent[chatId] ?? []
            list.append(event)
            if list.count > 200 { list.removeFirst(list.count - 200) }
            recent[chatId] = list
            update(chatId) { $0 = $0.applyLive(event) }
        case "team":
            scheduleTeamReload(chatId)
        case "team-activity":
            guard let member = event.member, let text = event.text else { return }
            let line = TeamLine(member: member, text: text, at: event.at ?? Date().timeIntervalSince1970 * 1000)
            update(chatId) { state in
                state.teamFeed = Array((state.teamFeed + [line]).suffix(40))
                // Show this member as working right away; the reread team replaces it
                if var team = state.team {
                    team.members = team.members.map { m in
                        var m = m
                        if m.name.lowercased() == member.lowercased() {
                            m.status = "working"
                            m.activity = text
                        }
                        return m
                    }
                    state.team = team
                }
            }
        case "approval", "question":
            update(chatId) { state in
                state.pending.removeAll { $0.toolCallId == event.toolCallId }
                state.pending.append(event)
            }
        case "approval-settled", "question-settled":
            guard let id = event.toolCallId else { return }
            update(chatId) { $0.pending.removeAll { $0.toolCallId == id } }
        case "done", "stopped", "error":
            update(chatId) { state in
                state = state.settled()
                state.pending = []
            }
            scheduleReload(chatId)
        case "released":
            update(chatId) { $0 = $0.settled() }
            markRunning(chatId, false)
            loadGoal(chatId)
            scheduleReload(chatId)
        default:
            break
        }
    }

    private func markRunning(_ chatId: String, _ running: Bool) {
        chats = chats.map { chat in
            var c = chat
            if c.id == chatId { c.running = running }
            return c
        }
    }

    /// The host saves every 2 seconds; read after it has written the final message
    private func scheduleReload(_ chatId: String) {
        reloadTasks[chatId]?.cancel()
        scheduleTeamReload(chatId)
        reloadTasks[chatId] = Task { @MainActor in
            try? await Task.sleep(for: .seconds(2.5))
            if Task.isCancelled { return }
            loadChat(chatId)
            refreshChats()
        }
    }
}
