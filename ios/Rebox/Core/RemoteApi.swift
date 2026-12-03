import Foundation

/// An error answer from the host. [code] is its error code (`busy`, `readOnly`…) or the HTTP status
struct RemoteError: Error {
    var status: Int
    var code: String

    var unauthorized: Bool { status == 401 }
}

/// Host API (protocol section 3)
@MainActor
final class RemoteApi {
    private let transport: Transport
    private let token: String?

    init(_ transport: Transport, token: String?) {
        self.transport = transport
        self.token = token
    }

    private func call(_ method: String, _ path: String, _ body: [String: Any]? = nil) async throws -> Data {
        let json = try body.map { String(decoding: try JSONSerialization.data(withJSONObject: $0), as: UTF8.self) }
        let result = try await transport.request(method, path, body: json ?? (method == "POST" ? "{}" : nil), token: token)
        guard (200..<300).contains(result.status) else {
            let code = (try? JSONDecoder().decode(ErrorBody.self, from: Data(result.body.utf8)))?.error
            throw RemoteError(status: result.status, code: code ?? String(result.status))
        }
        return Data(result.body.utf8)
    }

    private func decode<T: Decodable>(_ type: T.Type, _ data: Data) throws -> T {
        try JSONDecoder().decode(type, from: data)
    }

    private func enc(_ id: String) -> String {
        id.addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(CharacterSet(charactersIn: "-._~"))) ?? id
    }

    func pair(code: String, deviceName: String) async throws -> PairResponse {
        try decode(PairResponse.self, try await call("POST", "/rc/pair", ["code": code, "name": deviceName]))
    }

    func info() async throws -> HostInfo {
        try decode(HostInfo.self, try await call("GET", "/rc/info"))
    }

    func chats() async throws -> [ChatSummary] {
        try decode(ChatsResponse.self, try await call("GET", "/rc/chats")).chats
    }

    func chat(_ id: String) async throws -> ChatDetailResponse {
        try decode(ChatDetailResponse.self, try await call("GET", "/rc/chats/\(enc(id))"))
    }

    func options() async throws -> RemoteOptions {
        try decode(RemoteOptions.self, try await call("GET", "/rc/options"))
    }

    func settings(_ chatId: String) async throws -> ChatSettings {
        try decode(ChatSettings.self, try await call("GET", "/rc/chats/\(enc(chatId))/settings"))
    }

    private func settingsBody(model: ModelRef?, approvalMode: String?, thinkingLevel: String?) -> [String: Any] {
        var body: [String: Any] = [:]
        if let model { body["model"] = ["providerId": model.providerId, "modelId": model.modelId] }
        if let approvalMode { body["approvalMode"] = approvalMode }
        if let thinkingLevel { body["thinkingLevel"] = thinkingLevel }
        return body
    }

    func setSettings(_ chatId: String, model: ModelRef? = nil, approvalMode: String? = nil, thinkingLevel: String? = nil) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/settings",
                           settingsBody(model: model, approvalMode: approvalMode, thinkingLevel: thinkingLevel))
    }

    func newChat(text: String, model: ModelRef?, approvalMode: String?, project: ProjectRef?, files: [String] = []) async throws -> String? {
        var body: [String: Any] = ["text": text]
        if !files.isEmpty { body["files"] = files }
        if model != nil || approvalMode != nil {
            body["settings"] = settingsBody(model: model, approvalMode: approvalMode, thinkingLevel: nil)
        }
        if let project {
            var p: [String: Any] = ["name": project.name]
            if let path = project.path { p["path"] = path }
            body["project"] = p
        }
        return try decode(NewChatResponse.self, try await call("POST", "/rc/chats", body)).chatId
    }

    /// True when the host added the text to the run in progress
    func send(_ chatId: String, text: String, files: [String] = []) async throws -> Bool {
        var body: [String: Any] = ["text": text]
        if !files.isEmpty { body["files"] = files }
        let data = try await call("POST", "/rc/chats/\(enc(chatId))/send", body)
        return (try? decode(SendResult.self, data))?.data?.steered == true
    }

    func stop(_ chatId: String) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/stop")
    }

    func approve(_ chatId: String, toolCallId: String, verdict: String) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/approval", ["toolCallId": toolCallId, "verdict": verdict])
    }

    func answer(_ chatId: String, toolCallId: String, action: String, answers: [String]?) async throws {
        var body: [String: Any] = ["toolCallId": toolCallId, "action": action]
        if let answers { body["answers"] = answers }
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/question", body)
    }

    func compact(_ chatId: String) async throws -> CompactResult {
        try decode(CompactResult.self, try await call("POST", "/rc/chats/\(enc(chatId))/compact"))
    }

    func regenerate(_ chatId: String, messageId: String) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/regenerate", ["messageId": messageId])
    }

    func edit(_ chatId: String, messageId: String, text: String) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/edit", ["messageId": messageId, "text": text])
    }

    func rename(_ chatId: String, title: String) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/rename", ["title": title])
    }

    func pin(_ chatId: String, pinned: Bool) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/pin", ["pinned": pinned])
    }

    func archive(_ chatId: String, archived: Bool = true) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/archive", ["archived": archived])
    }

    func delete(_ chatId: String) async throws {
        _ = try await call("POST", "/rc/chats/\(enc(chatId))/delete")
    }

    /// A tool-produced image; a thumbnail unless [full]
    func image(_ chatId: String, mediaId: String, full: Bool) async throws -> Data? {
        let path = "/rc/chats/\(enc(chatId))/media/\(enc(mediaId))" + (full ? "?size=full" : "")
        let result = try await transport.request("GET", path, body: nil, token: token)
        guard (200..<300).contains(result.status) else { return nil }
        return result.bytes
    }

    // MARK: Uploads (feature `upload`)

    func uploadBegin(name: String, size: Int, mime: String) async throws -> String {
        try decode(UploadResponse.self, try await call("POST", "/rc/uploads", ["name": name, "size": size, "mime": mime])).id
    }

    func uploadChunk(_ id: String, index: Int, data: String) async throws {
        _ = try await call("POST", "/rc/uploads/\(enc(id))/chunk", ["index": index, "data": data])
    }

    func uploadFinish(_ id: String) async throws {
        _ = try await call("POST", "/rc/uploads/\(enc(id))/finish")
    }

    // MARK: Parts (outputs and original images come in 512 KB parts)

    /// Part [part] of a tool output; nil past the end
    func outputPart(_ chatId: String, outputId: String, part: Int) async throws -> Data? {
        try await binaryPart("/rc/chats/\(enc(chatId))/outputs/\(enc(outputId))?part=\(part)")
    }

    /// Part [part] of an image as stored on the host; nil past the end. 402 over the relay without a plan
    func mediaOriginalPart(_ chatId: String, mediaId: String, part: Int) async throws -> Data? {
        try await binaryPart("/rc/chats/\(enc(chatId))/media/\(enc(mediaId))/original?part=\(part)")
    }

    private func binaryPart(_ path: String) async throws -> Data? {
        let result = try await transport.request("GET", path, body: nil, token: token)
        if result.status == 404 { return nil }
        guard (200..<300).contains(result.status) else {
            let code = (try? JSONDecoder().decode(ErrorBody.self, from: Data(result.body.utf8)))?.error
            throw RemoteError(status: result.status, code: code ?? String(result.status))
        }
        return result.bytes ?? Data(result.body.utf8)
    }

    // MARK: Goal, changes, team

    /// Nil when the chat has no goal
    func goal(_ chatId: String) async throws -> GoalState? {
        try await optionalJSON(GoalState.self, "/rc/chats/\(enc(chatId))/goal")
    }

    func diff(_ chatId: String, changeId: String) async throws -> FileDiff {
        try decode(FileDiff.self, try await call("GET", "/rc/chats/\(enc(chatId))/changes/\(enc(changeId))"))
    }

    /// Nil when the chat never ran a team
    func team(_ chatId: String) async throws -> RemoteTeam? {
        try await optionalJSON(RemoteTeam.self, "/rc/chats/\(enc(chatId))/team")
    }

    func teamReport(_ chatId: String, jobId: String) async throws -> String {
        try decode(TeamReport.self, try await call("GET", "/rc/chats/\(enc(chatId))/team/jobs/\(enc(jobId))")).report ?? ""
    }

    private func optionalJSON<T: Decodable>(_ type: T.Type, _ path: String) async throws -> T? {
        let result = try await transport.request("GET", path, body: nil, token: token)
        if result.status == 404 { return nil }
        guard (200..<300).contains(result.status) else { throw RemoteError(status: result.status, code: String(result.status)) }
        return try decode(type, Data(result.body.utf8))
    }
}
