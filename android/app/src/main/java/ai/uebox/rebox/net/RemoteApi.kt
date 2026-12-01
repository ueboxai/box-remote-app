package ai.uebox.rebox.net

import ai.uebox.rebox.data.ChatDetailResponse
import ai.uebox.rebox.data.ChatsResponse
import ai.uebox.rebox.data.ErrorBody
import ai.uebox.rebox.data.NewChatResponse
import ai.uebox.rebox.data.PairResponse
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

    suspend fun newChat(text: String): String? =
        json.decodeFromString<NewChatResponse>(
            call("POST", "/rc/chats", buildJsonObject { put("text", text) }.toString()),
        ).chatId

    suspend fun send(chatId: String, text: String) {
        call("POST", "/rc/chats/${enc(chatId)}/send", buildJsonObject { put("text", text) }.toString())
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
