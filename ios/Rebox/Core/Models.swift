import Foundation

// Wire types for docs/PROTOCOL.md. Decoding is lenient: a missing or mistyped field falls back to its
// default, so a newer or older host never breaks the app (protocol section 1).

extension KeyedDecodingContainer {
    func value<T: Decodable>(_ key: Key, _ fallback: T) -> T {
        ((try? decodeIfPresent(T.self, forKey: key)) ?? nil) ?? fallback
    }

    func optional<T: Decodable>(_ key: Key) -> T? {
        (try? decodeIfPresent(T.self, forKey: key)) ?? nil
    }
}

/// A paired computer.
struct Host: Codable, Identifiable, Equatable {
    var id: String
    var name: String
    /// LAN: `http://192.168.1.5:17880`; relay: `https://relay.example.com`
    var baseUrl: String
    /// Host id on the relay; nil for LAN-only hosts
    var relayHostId: String?
    var scope: String = "read"
    /// Product on that computer, e.g. GDBox. Old hosts don't report it
    var product: String?
    /// LAN addresses from the pairing link (`http://address:port`). Kept as-is: the user may have edited them
    var lan: [String] = []
    /// Other relays the host is connected to
    var relays: [String] = []
    /// Unix milliseconds
    var pairedAt: Double = Date().timeIntervalSince1970 * 1000
    /// The host's stable instance id, used to tell whether a LAN address still belongs to it
    var instance: String?
    /// LAN addresses the host reported itself; replaced on every report
    var lanReported: [String] = []

    init(id: String, name: String, baseUrl: String, relayHostId: String?, scope: String, product: String?,
         lan: [String], relays: [String], instance: String?) {
        self.id = id
        self.name = name
        self.baseUrl = baseUrl
        self.relayHostId = relayHostId
        self.scope = scope
        self.product = product
        self.lan = lan
        self.relays = relays
        self.instance = instance
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = c.value(.name, "")
        baseUrl = c.value(.baseUrl, "")
        relayHostId = c.optional(.relayHostId)
        scope = c.value(.scope, "read")
        product = c.optional(.product)
        lan = c.value(.lan, [])
        relays = c.value(.relays, [])
        pairedAt = c.value(.pairedAt, 0)
        instance = c.optional(.instance)
        lanReported = c.value(.lanReported, [])
    }

    var viaRelay: Bool { relayHostId != nil }
    var canOperate: Bool { scope == "operate" }

    /// Relays to try, [baseUrl] first
    var relayOrigins: [String] { viaRelay ? ([baseUrl] + relays).uniqued() : [] }

    /// LAN addresses to try: what the host reports now, then what the link carried
    var lanUrls: [String] {
        let paired = lan.isEmpty ? (viaRelay ? [] : [baseUrl]) : lan
        return (lanReported + paired).uniqued()
    }

    /// Same app on the same computer: by relay host id, or by product and computer name for LAN-only hosts.
    func sameComputer(_ other: Host) -> Bool {
        if let a = relayHostId, let b = other.relayHostId { return a == b }
        return product == other.product && name.lowercased() == other.name.lowercased()
    }
}

struct HostSecrets {
    var token: String
    var relayKey: String?
}

struct ChatSummary: Codable, Identifiable, Equatable {
    var id: String
    var title: String
    var updatedAt: Double = 0
    var preview: String?
    var project: String?
    var running = false
    var pinned = false

    init(id: String, title: String, updatedAt: Double, running: Bool) {
        self.id = id
        self.title = title
        self.updatedAt = updatedAt
        self.running = running
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = c.value(.title, "")
        updatedAt = c.value(.updatedAt, 0)
        preview = c.optional(.preview)
        project = c.optional(.project)
        running = c.value(.running, false)
        pinned = c.value(.pinned, false)
    }
}

struct MediaRef: Codable, Equatable, Hashable {
    var id: String
    var kind: String = "image"

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        kind = c.value(.kind, "image")
    }
}

struct OutputRef: Codable, Equatable {
    var id: String
    var kind: String
    var name: String
    var size: Int64 = 0

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        kind = c.value(.kind, "")
        name = c.value(.name, "")
        size = c.value(.size, 0)
    }
}

struct FileRef: Codable, Equatable {
    var name: String
    var kind: String = "document"

    init(name: String, kind: String) {
        self.name = name
        self.kind = kind
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = c.value(.name, "")
        kind = c.value(.kind, "document")
    }
}

/// One file a reply changed. `added` and `removed` are -1 when the host couldn't count them
struct FileChangeRef: Codable, Equatable {
    var id: String
    var path: String
    var created = false
    var added = 0
    var removed = 0

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        path = c.value(.path, "")
        created = c.value(.created, false)
        added = c.value(.added, 0)
        removed = c.value(.removed, 0)
    }
}

/// One step of a reply in order: `text`, `tool` (name in [name]) or `steer` (text the user added mid-run)
struct TimelineItem: Codable, Equatable {
    var kind: String
    var text: String?
    var name: String?

    init(kind: String, text: String? = nil, name: String? = nil) {
        self.kind = kind
        self.text = text
        self.name = name
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = c.value(.kind, "text")
        text = c.optional(.text)
        name = c.optional(.name)
    }
}

struct ChatMessage: Codable, Identifiable, Equatable {
    var id: String
    var role: String
    var text: String = ""
    var tools: [String] = []
    var media: [MediaRef] = []
    var files: [FileRef] = []
    var outputs: [OutputRef] = []
    var changes: [FileChangeRef] = []
    /// Only on replies the user steered: text, tools and steers in order
    var timeline: [TimelineItem] = []
    var status: String?
    var outcome: String?
    /// The message just sent, before the host has it: photos from this phone, drawn from local data
    var localImages: [Data] = []

    var isUser: Bool { role == "user" }

    init(id: String, role: String, text: String, tools: [String] = [], files: [FileRef] = [], timeline: [TimelineItem] = [],
         localImages: [Data] = []) {
        self.id = id
        self.role = role
        self.text = text
        self.tools = tools
        self.files = files
        self.timeline = timeline
        self.localImages = localImages
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        role = c.value(.role, "assistant")
        text = c.value(.text, "")
        tools = c.value(.tools, [])
        media = c.value(.media, [])
        files = c.value(.files, [])
        outputs = c.value(.outputs, [])
        changes = c.value(.changes, [])
        timeline = c.value(.timeline, [])
        status = c.optional(.status)
        outcome = c.optional(.outcome)
    }
}

struct ModelRef: Codable, Equatable, Hashable {
    var providerId: String
    var modelId: String
}

struct ModelOption: Codable, Equatable, Identifiable {
    var providerId: String
    var providerName: String
    var modelId: String
    var name: String
    var badge: String?

    var id: String { providerId + "/" + modelId }
    var ref: ModelRef { ModelRef(providerId: providerId, modelId: modelId) }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        providerId = c.value(.providerId, "")
        providerName = c.value(.providerName, "")
        modelId = c.value(.modelId, "")
        name = c.value(.name, modelId)
        badge = c.optional(.badge)
    }
}

struct ProjectRef: Codable, Equatable, Hashable {
    var name: String
    var path: String?
}

struct ProjectOption: Codable, Equatable, Identifiable {
    var name: String
    var path: String?
    var connected = false

    var id: String { (path ?? "") + "|" + name }
    var ref: ProjectRef { ProjectRef(name: name, path: path) }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = c.value(.name, "")
        path = c.optional(.path)
        connected = c.value(.connected, false)
    }
}

/// A skill enabled on the host; writing `$name` in a message uses it
struct SkillRef: Codable, Equatable, Identifiable {
    var name: String
    var label: String?
    var description: String = ""

    var id: String { name }
    var title: String { (label?.isEmpty == false ? label : nil) ?? name }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = c.value(.name, "")
        label = c.optional(.label)
        description = c.value(.description, "")
    }
}

let allApprovalModes = ["read-only", "ask", "auto-edit", "yolo"]

/// `GET /rc/options`
struct RemoteOptions: Codable, Equatable {
    var models: [ModelOption] = []
    var defaultModel: ModelRef?
    var approvalModes: [String] = allApprovalModes
    var defaultApprovalMode = "auto-edit"
    var projects: [ProjectOption] = []
    var skills: [SkillRef] = []

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        models = c.value(.models, [])
        defaultModel = c.optional(.defaultModel)
        approvalModes = c.value(.approvalModes, allApprovalModes)
        defaultApprovalMode = c.value(.defaultApprovalMode, "auto-edit")
        projects = c.value(.projects, [])
        skills = c.value(.skills, [])
    }
}

struct ContextUsage: Codable, Equatable {
    var tokens: Int64
    var contextWindow: Int64

    var fraction: Double { contextWindow > 0 ? min(1, max(0, Double(tokens) / Double(contextWindow))) : 0 }
}

struct CompactResult: Codable {
    var tokensAfter: Int64 = 0
    var contextWindow: Int64 = 0

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        tokensAfter = c.value(.tokensAfter, 0)
        contextWindow = c.value(.contextWindow, 0)
    }
}

/// `GET /rc/chats/:id/settings`
struct ChatSettings: Codable, Equatable {
    var model: ModelRef?
    var approvalMode = "auto-edit"
    var thinkingLevel = "auto"
    var thinkingLevels: [String] = ["auto"]
    var project: ProjectRef?
    var contextUsage: ContextUsage?

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        model = c.optional(.model)
        approvalMode = c.value(.approvalMode, "auto-edit")
        thinkingLevel = c.value(.thinkingLevel, "auto")
        thinkingLevels = c.value(.thinkingLevels, ["auto"])
        project = c.optional(.project)
        contextUsage = c.optional(.contextUsage)
    }
}

struct Product: Codable, Equatable {
    var id: String
    var name: String
    var version: String?
}

/// `GET /rc/info`
struct HostInfo: Codable {
    var proto = 1
    var product: Product?
    var host: String?
    var features: [String] = []
    var instance: String?
    /// LAN addresses (`address:port`) the host can be reached on now; nil from hosts that don't report it
    var lan: [String]?

    enum CodingKeys: String, CodingKey {
        case proto = "protocol", product, host, features, instance, lan
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        proto = c.value(.proto, 1)
        product = c.optional(.product)
        host = c.optional(.host)
        features = c.value(.features, [])
        instance = c.optional(.instance)
        lan = c.optional(.lan)
    }
}

struct QuestionOption: Codable, Equatable, Hashable {
    var label: String
    var description: String = ""

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        label = c.value(.label, "")
        description = c.value(.description, "")
    }
}

struct AgentQuestion: Codable, Equatable {
    var header: String = ""
    var question: String
    var multiSelect = false
    var options: [QuestionOption] = []

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        header = c.value(.header, "")
        question = c.value(.question, "")
        multiSelect = c.value(.multiSelect, false)
        options = c.value(.options, [])
    }
}

/// One live event from `/rc/events` (protocol section 4)
struct RunEvent: Codable, Equatable {
    var type: String
    var chatId: String?
    var sessionId: String?
    var text: String?
    var toolName: String?
    var toolCallId: String?
    var risk: String?
    var allowAlways = false
    var questions: [AgentQuestion] = []
    var message: String?
    var status: String?
    var scope: String?
    var member: String?
    var at: Double?
    /// Sequence number within the turn; matches [LiveTurn.seq] so a reconnect neither repeats nor drops text
    var seq: Int64?

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        type = c.value(.type, "")
        chatId = c.optional(.chatId)
        sessionId = c.optional(.sessionId)
        text = c.optional(.text)
        toolName = c.optional(.toolName)
        toolCallId = c.optional(.toolCallId)
        risk = c.optional(.risk)
        allowAlways = c.value(.allowAlways, false)
        questions = c.value(.questions, [])
        message = c.optional(.message)
        status = c.optional(.status)
        scope = c.optional(.scope)
        member = c.optional(.member)
        at = c.optional(.at)
        seq = c.optional(.seq)
    }
}

struct ChatsResponse: Codable {
    var chats: [ChatSummary] = []

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        chats = c.value(.chats, [])
    }
}

struct LiveTurn: Codable {
    var seq: Int64 = 0
    var parts: [TimelineItem] = []

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        seq = c.value(.seq, 0)
        parts = c.value(.parts, [])
    }
}

struct ChatDetailResponse: Codable {
    var messages: [ChatMessage] = []
    var pending: [RunEvent] = []
    var live: LiveTurn?

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        messages = c.value(.messages, [])
        pending = c.value(.pending, [])
        live = c.optional(.live)
    }
}

struct PairResponse: Codable {
    var token: String
    var scope: String
    var host: String?
    var proto = 1
    var product: Product?
    var instance: String?

    enum CodingKeys: String, CodingKey {
        case token, scope, host, proto = "protocol", product, instance
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        token = try c.decode(String.self, forKey: .token)
        scope = c.value(.scope, "read")
        host = c.optional(.host)
        proto = c.value(.proto, 1)
        product = c.optional(.product)
        instance = c.optional(.instance)
    }
}

struct NewChatResponse: Codable {
    var chatId: String?
}

struct ErrorBody: Codable {
    var error: String?
}

struct SendResult: Codable {
    struct Payload: Codable { var steered: Bool? }
    var data: Payload?
}

/// A frame from the host inside the relay channel (protocol 6.3)
struct RelayFrameIn: Codable {
    var kind: String
    var nonce: String?
    var seq: Int64 = 0
    var id: String?
    var status = 0
    var body: String?
    var data: String?
    var code = 0
    var encoding: String?
    var contentType: String?

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = c.value(.kind, "")
        nonce = c.optional(.nonce)
        seq = c.value(.seq, 0)
        id = c.optional(.id)
        status = c.value(.status, 0)
        body = c.optional(.body)
        data = c.optional(.data)
        code = c.value(.code, 0)
        encoding = c.optional(.encoding)
        contentType = c.optional(.contentType)
    }
}

/// A frame to the host. Nil fields are left out
struct RelayFrameOut: Encodable {
    var kind: String
    var nonce: String?
    var seq: Int64?
    var id: String?
    var method: String?
    var path: String?
    var headers: [String: String]?
    var body: String?
    var data: String?
}

extension Array where Element: Hashable {
    func uniqued() -> [Element] {
        var seen = Set<Element>()
        return filter { seen.insert($0).inserted }
    }
}

struct UploadResponse: Codable {
    var id: String
}

/// `/goal`'s objective and whether it's met
struct GoalState: Codable, Equatable {
    var objective = ""
    var settled = false

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        objective = c.value(.objective, "")
        settled = c.value(.settled, false)
    }
}

/// One diff line: `same`, `add`, `remove`, or a collapsed `gap` of [count] unchanged lines
struct DiffLine: Codable, Equatable {
    var kind: String
    var text: String?
    var oldLine: Int?
    var newLine: Int?
    var count = 0

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = c.value(.kind, "same")
        text = c.optional(.text)
        oldLine = c.optional(.oldLine)
        newLine = c.optional(.newLine)
        count = c.value(.count, 0)
    }
}

struct FileDiff: Codable, Equatable {
    var path = ""
    var created = false
    var lines: [DiffLine] = []
    var truncated = false

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        path = c.value(.path, "")
        created = c.value(.created, false)
        lines = c.value(.lines, [])
        truncated = c.value(.truncated, false)
    }
}

/// Team mode (`GET /rc/chats/:id/team`)
struct RemoteTeam: Codable, Equatable {
    var objective = ""
    /// `working` planning, `waiting` for members in [awaiting], `idle`
    var producer = "idle"
    var awaiting: [String] = []
    var verdict: String?
    var verdictStale = false
    var deliveries = 0
    var ended = false
    var members: [TeamMember] = []
    var board: [TeamTask] = []
    var jobs: [TeamJob] = []

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        objective = c.value(.objective, "")
        producer = c.value(.producer, "idle")
        awaiting = c.value(.awaiting, [])
        verdict = c.optional(.verdict)
        verdictStale = c.value(.verdictStale, false)
        deliveries = c.value(.deliveries, 0)
        ended = c.value(.ended, false)
        members = c.value(.members, [])
        board = c.value(.board, [])
        jobs = c.value(.jobs, [])
    }

    var busy: Bool { producer != "idle" || members.contains { $0.status == "working" } }
}

/// `status`: working / waiting / assigned / delivered / stopped / idle
struct TeamMember: Codable, Equatable {
    var name: String
    var role = ""
    var model: String?
    var status = "idle"
    var activity: String?
    var assignment: String?
    var reason: String?

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = c.value(.name, "")
        role = c.value(.role, "")
        model = c.optional(.model)
        status = c.value(.status, "idle")
        activity = c.optional(.activity)
        assignment = c.optional(.assignment)
        reason = c.optional(.reason)
    }
}

/// `status`: todo / doing / done / blocked
struct TeamTask: Codable, Equatable {
    var id: String
    var title: String
    var owner: String?
    var status = "todo"

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = c.value(.id, "")
        title = c.value(.title, "")
        owner = c.optional(.owner)
        status = c.value(.status, "todo")
    }
}

struct TeamJob: Codable, Equatable, Identifiable {
    var id: String
    var member: String
    var title: String
    var outcome: String?
    var reason: String?
    var startedAt: Double = 0
    var endedAt: Double?
    var hasReport = false

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = c.value(.id, "")
        member = c.value(.member, "")
        title = c.value(.title, "")
        outcome = c.optional(.outcome)
        reason = c.optional(.reason)
        startedAt = c.value(.startedAt, 0)
        endedAt = c.optional(.endedAt)
        hasReport = c.value(.hasReport, false)
    }
}

struct TeamReport: Codable {
    var report: String?
}

/// One step a team member just took
struct TeamLine: Equatable {
    var member: String
    var text: String
    var at: Double
}
