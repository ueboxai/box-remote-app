package ai.uebox.rebox.net

import ai.uebox.rebox.data.ChatDetailResponse
import ai.uebox.rebox.data.ChatSettings
import ai.uebox.rebox.data.FileDiff
import ai.uebox.rebox.data.GoalState
import ai.uebox.rebox.data.RemoteTeam
import ai.uebox.rebox.data.TeamReport
import ai.uebox.rebox.data.CompactResult
import ai.uebox.rebox.data.HostInfo
import ai.uebox.rebox.data.ModelRef
import ai.uebox.rebox.data.ProjectRef
import ai.uebox.rebox.data.RemoteOptions
import ai.uebox.rebox.data.SendResult
import ai.uebox.rebox.data.ChatsResponse
import ai.uebox.rebox.data.ErrorBody
import ai.uebox.rebox.data.NewChatResponse
import ai.uebox.rebox.data.PairResponse
import ai.uebox.rebox.data.UploadResponse
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

/** 桌面端回的错误。`code` 是它给的错误码（`busy`、`readOnly`…）或 HTTP 状态 */
class RemoteError(val status: Int, val code: String) : Exception("$status $code") {
    val unauthorized: Boolean get() = status == 401
}

/** 主机接口（docs/PROTOCOL.md 第 3 节）*/
class RemoteApi(private val transport: Transport, private val token: () -> String?) {

    private suspend fun call(method: String, path: String, body: String? = null): String {
        val result = transport.request(method, path, body, token())
        if (result.status !in 200..299) {
            val code = runCatching { json.decodeFromString<ErrorBody>(result.body).error }.getOrNull()
            throw RemoteError(result.status, code ?: result.status.toString())
        }
        return result.body
    }

    private fun enc(id: String) = URLEncoder.encode(id, "UTF-8").replace("+", "%20")

    suspend fun pair(code: String, deviceName: String): PairResponse {
        val body = buildJsonObject {
            put("code", code)
            put("name", deviceName)
        }.toString()
        return json.decodeFromString(call("POST", "/rc/pair", body))
    }

    suspend fun chats() = json.decodeFromString<ChatsResponse>(call("GET", "/rc/chats")).chats

    suspend fun chat(id: String) = json.decodeFromString<ChatDetailResponse>(call("GET", "/rc/chats/${enc(id)}"))

    suspend fun info() = json.decodeFromString<HostInfo>(call("GET", "/rc/info"))

    suspend fun options() = json.decodeFromString<RemoteOptions>(call("GET", "/rc/options"))

    suspend fun settings(chatId: String) =
        json.decodeFromString<ChatSettings>(call("GET", "/rc/chats/${enc(chatId)}/settings"))

    suspend fun setSettings(
        chatId: String,
        model: ModelRef? = null,
        approvalMode: String? = null,
        thinkingLevel: String? = null,
    ) {
        call("POST", "/rc/chats/${enc(chatId)}/settings", settingsJson(model, approvalMode, thinkingLevel).toString())
    }

    private fun settingsJson(model: ModelRef?, approvalMode: String?, thinkingLevel: String?) = buildJsonObject {
        if (model != null) {
            put(
                "model",
                buildJsonObject {
                    put("providerId", model.providerId)
                    put("modelId", model.modelId)
                },
            )
        }
        if (approvalMode != null) put("approvalMode", approvalMode)
        if (thinkingLevel != null) put("thinkingLevel", thinkingLevel)
    }

    suspend fun newChat(
        text: String,
        model: ModelRef? = null,
        approvalMode: String? = null,
        project: ProjectRef? = null,
        files: List<String> = emptyList(),
    ): String? {
        val body = buildJsonObject {
            put("text", text)
            if (files.isNotEmpty()) put("files", JsonArray(files.map { JsonPrimitive(it) }))
            if (model != null || approvalMode != null) put("settings", settingsJson(model, approvalMode, null))
            if (project != null) {
                put(
                    "project",
                    buildJsonObject {
                        put("name", project.name)
                        project.path?.let { put("path", it) }
                    },
                )
            }
        }
        return json.decodeFromString<NewChatResponse>(call("POST", "/rc/chats", body.toString())).chatId
    }

    suspend fun rename(chatId: String, title: String) {
        call("POST", "/rc/chats/${enc(chatId)}/rename", buildJsonObject { put("title", title) }.toString())
    }

    suspend fun pin(chatId: String, pinned: Boolean) {
        call("POST", "/rc/chats/${enc(chatId)}/pin", buildJsonObject { put("pinned", pinned) }.toString())
    }

    suspend fun archive(chatId: String, archived: Boolean = true) {
        call("POST", "/rc/chats/${enc(chatId)}/archive", buildJsonObject { put("archived", archived) }.toString())
    }

    suspend fun delete(chatId: String) {
        call("POST", "/rc/chats/${enc(chatId)}/delete", "{}")
    }

    /** 工具产出的图。`full` 为 false 时是缩略图 */
    suspend fun image(chatId: String, mediaId: String, full: Boolean): ByteArray? {
        val result = transport.request(
            "GET",
            "/rc/chats/${enc(chatId)}/media/${enc(mediaId)}" + if (full) "?size=full" else "",
            null,
            token(),
        )
        return result.bytes?.takeIf { result.status in 200..299 }
    }

    /** 开始一个上传，回编号 */
    suspend fun uploadBegin(name: String, size: Long, mime: String): String {
        val body = buildJsonObject {
            put("name", name)
            put("size", size)
            put("mime", mime)
        }.toString()
        return json.decodeFromString<UploadResponse>(call("POST", "/rc/uploads", body)).id
    }

    suspend fun uploadChunk(id: String, index: Int, data: String) {
        val body = buildJsonObject {
            put("index", index)
            put("data", data)
        }.toString()
        call("POST", "/rc/uploads/${enc(id)}/chunk", body)
    }

    suspend fun uploadFinish(id: String) {
        call("POST", "/rc/uploads/${enc(id)}/finish", "{}")
    }

    /** 工具产出的第 [part] 片（每片 512KB），没有了回 null */
    suspend fun outputPart(chatId: String, outputId: String, part: Int): ByteArray? {
        val result = transport.request("GET", "/rc/chats/${enc(chatId)}/outputs/${enc(outputId)}?part=$part", null, token())
        if (result.status == 404) return null
        if (result.status !in 200..299) throw RemoteError(result.status, result.status.toString())
        return result.bytes
    }

    /** 原图的第 [part] 片（每片 512KB）；没有了回 null。经中转没订阅时抛 402 */
    suspend fun mediaOriginalPart(chatId: String, mediaId: String, part: Int): ByteArray? {
        val result = transport.request("GET", "/rc/chats/${enc(chatId)}/media/${enc(mediaId)}/original?part=$part", null, token())
        if (result.status == 404) return null
        if (result.status !in 200..299) {
            val code = runCatching { json.decodeFromString<ErrorBody>(result.body).error }.getOrNull()
            throw RemoteError(result.status, code ?: result.status.toString())
        }
        return result.bytes
    }

    /** 这条对话的团队；没开过团队回 null */
    suspend fun team(chatId: String): RemoteTeam? {
        val result = transport.request("GET", "/rc/chats/${enc(chatId)}/team", null, token())
        if (result.status == 404) return null
        if (result.status !in 200..299) throw RemoteError(result.status, result.status.toString())
        return json.decodeFromString(result.body)
    }

    /** 队员交回的报告原文 */
    suspend fun teamReport(chatId: String, jobId: String): String =
        json.decodeFromString<TeamReport>(call("GET", "/rc/chats/${enc(chatId)}/team/jobs/${enc(jobId)}")).report

    /** 这条对话在追的目标；没有回 null */
    suspend fun goal(chatId: String): GoalState? {
        val result = transport.request("GET", "/rc/chats/${enc(chatId)}/goal", null, token())
        if (result.status == 404) return null
        if (result.status !in 200..299) throw RemoteError(result.status, result.status.toString())
        return json.decodeFromString(result.body)
    }

    /** 一处文件改动的差异 */
    suspend fun diff(chatId: String, changeId: String): FileDiff =
        json.decodeFromString(call("GET", "/rc/chats/${enc(chatId)}/changes/${enc(changeId)}"))

    /** 回 true 表示电脑把它插进了正在跑的那一轮 */
    suspend fun send(chatId: String, text: String, files: List<String> = emptyList()): Boolean {
        val payload = buildJsonObject {
            put("text", text)
            if (files.isNotEmpty()) put("files", JsonArray(files.map { JsonPrimitive(it) }))
        }
        val body = call("POST", "/rc/chats/${enc(chatId)}/send", payload.toString())
        return runCatching { json.decodeFromString<SendResult>(body).data?.steered == true }.getOrDefault(false)
    }

    /** 压缩上下文，回压完的用量 */
    suspend fun compact(chatId: String): CompactResult =
        json.decodeFromString(call("POST", "/rc/chats/${enc(chatId)}/compact", "{}"))

    suspend fun regenerate(chatId: String, messageId: String) {
        call("POST", "/rc/chats/${enc(chatId)}/regenerate", buildJsonObject { put("messageId", messageId) }.toString())
    }

    suspend fun edit(chatId: String, messageId: String, text: String) {
        val body = buildJsonObject {
            put("messageId", messageId)
            put("text", text)
        }.toString()
        call("POST", "/rc/chats/${enc(chatId)}/edit", body)
    }

    suspend fun stop(chatId: String) {
        call("POST", "/rc/chats/${enc(chatId)}/stop", "{}")
    }

    suspend fun approve(chatId: String, toolCallId: String, verdict: String) {
        val body = buildJsonObject {
            put("toolCallId", toolCallId)
            put("verdict", verdict)
        }.toString()
        call("POST", "/rc/chats/${enc(chatId)}/approval", body)
    }

    suspend fun answer(chatId: String, toolCallId: String, action: String, answers: List<String>?) {
        val body = buildJsonObject {
            put("toolCallId", toolCallId)
            put("action", action)
            if (answers != null) put("answers", JsonArray(answers.map(::JsonPrimitive)))
        }.toString()
        call("POST", "/rc/chats/${enc(chatId)}/question", body)
    }
}
