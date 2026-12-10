package ai.uebox.rebox.data

import kotlinx.serialization.Serializable

/** 配对过的一台桌面端 */
@Serializable
data class Host(
    val id: String,
    val name: String,
    /** 局域网：`http://192.168.1.5:17880`；中转：`https://relay.example.com` */
    val baseUrl: String,
    /** 经中转时的主机 id；局域网直连为 null */
    val relayHostId: String? = null,
    val scope: String = "read",
    /** 电脑上跑的产品，如 GDBox、UEBox；老版本电脑不报就是 null */
    val product: String? = null,
    /** 配对链接里带来的局域网地址（`http://地址:端口`）。用户可能手改过（域名、VPN 地址），一直留着 */
    val lan: List<String> = emptyList(),
    /** 电脑同时连着的其余中转；和 [baseUrl] 一起比，挑通得快的 */
    val relays: List<String> = emptyList(),
    val pairedAt: Long = System.currentTimeMillis(),
    /** 电脑报的标识，重启不变；试局域网地址时对一下是不是这一台。老版本电脑不报就是 null */
    val instance: String? = null,
    /** 电脑连上后自己报的局域网地址；每报一次整份换掉，电脑换了地址就跟着换 */
    val lanReported: List<String> = emptyList(),
) {
    val viaRelay: Boolean get() = relayHostId != null

    /** 能试的中转：[baseUrl] 在前 */
    val relayOrigins: List<String> get() = if (viaRelay) (listOf(baseUrl) + relays).distinct() else emptyList()

    /** 局域网能试的地址：电脑现在报的在前，配对时带来的在后。老数据只有 baseUrl */
    val lanUrls: List<String>
        get() = (lanReported + lan.ifEmpty { if (viaRelay) emptyList() else listOf(baseUrl) }).distinct()
    val canOperate: Boolean get() = scope == "operate"

    /**
     * 是不是同一台电脑上的同一个应用：走中转的按中转主机 id 认，只有局域网的按产品和电脑名认。
     * 重新扫码时据此换掉旧的那条，不再多出一台。
     */
    fun sameComputer(other: Host): Boolean = when {
        relayHostId != null && other.relayHostId != null -> relayHostId == other.relayHostId
        else -> product == other.product && name.equals(other.name, ignoreCase = true)
    }
}

/** 令牌和中转密钥单独加密存放，不进 [Host] */
data class HostSecrets(val token: String, val relayKey: String?)

@Serializable
data class ChatSummary(
    val id: String,
    val title: String,
    val updatedAt: Long = 0,
    val preview: String? = null,
    val project: String? = null,
    val running: Boolean = false,
    val pinned: Boolean = false,
)

/** 消息里工具产出的一张图。只有编号，按编号去要 */
@Serializable
data class MediaRef(val id: String, val kind: String = "image")

/** 工具产出的音频、视频、模型：`kind` 是 `audio`、`video`、`model`。按 [id] 分片下载 */
@Serializable
data class OutputRef(val id: String, val kind: String, val name: String, val size: Long = 0)

/** 用户消息带的文件：`kind` 是 `excel`、`document`、`video`、`audio` */
@Serializable
data class FileRef(val name: String, val kind: String = "document")

@Serializable
data class ChatMessage(
    val id: String,
    val role: String,
    val text: String = "",
    val tools: List<String> = emptyList(),
    val media: List<MediaRef> = emptyList(),
    val files: List<FileRef> = emptyList(),
    val outputs: List<OutputRef> = emptyList(),
    /** 这条回复改了的文件 */
    val changes: List<FileChangeRef> = emptyList(),
    /** 刚发出去、电脑还没回来的那条：本机照片的 uri，先拿它画缩略图 */
    val localImages: List<String> = emptyList(),
    /** 有插话的回复才有：正文、工具、插话按发生顺序 */
    val timeline: List<TimelineItem> = emptyList(),
    val status: String? = null,
    val outcome: String? = null,
) {
    val isUser: Boolean get() = role == "user"
}

/**
 * 回复时间线上的一项：`text`（正文）、`tool`（工具名在 [name]，对什么做的在 [target]）、
 * `steer`（用户插进来的话）、`answer`（一次提问的结果在 [answers]，[auto] 是电脑到点自动选的）
 */
@Serializable
data class TimelineItem(
    val kind: String,
    val text: String? = null,
    val name: String? = null,
    val target: String? = null,
    val answers: List<AnswerLine> = emptyList(),
    val auto: Boolean = false,
)

/** 一次提问里一问的结果。[text] 为空：这一问交给 Agent 定了 */
@Serializable
data class AnswerLine(val header: String = "", val text: String = "")

/** Agent 列的一步。`status`：pending / in_progress / completed */
@Serializable
data class PlanItem(val content: String, val status: String = "pending")

@Serializable
data class SendResult(val ok: Boolean = true, val data: SendData? = null)

@Serializable
data class SendData(val steered: Boolean = false)

@Serializable
data class ModelRef(val providerId: String, val modelId: String)

@Serializable
data class ModelOption(
    val providerId: String,
    val providerName: String = "",
    val modelId: String,
    val name: String = modelId,
    val badge: String? = null,
) {
    val ref: ModelRef get() = ModelRef(providerId, modelId)
}

@Serializable
data class ProjectRef(val name: String, val path: String? = null)

@Serializable
data class ProjectOption(val name: String, val path: String? = null, val connected: Boolean = false) {
    val ref: ProjectRef get() = ProjectRef(name, path)
}

/** `GET /rc/options` */
@Serializable
data class RemoteOptions(
    val models: List<ModelOption> = emptyList(),
    val defaultModel: ModelRef? = null,
    val approvalModes: List<String> = APPROVAL_MODES,
    val defaultApprovalMode: String = "auto-edit",
    val projects: List<ProjectOption> = emptyList(),
    val skills: List<SkillRef> = emptyList(),
)

/** 电脑上开着的技能：消息里写 `$名字` 就用上它 */
@Serializable
data class SkillRef(val name: String, val label: String? = null, val description: String = "")

/** 上下文用量（token） */
@Serializable
data class ContextUsage(val tokens: Long, val contextWindow: Long) {
    val fraction: Float get() = if (contextWindow > 0) (tokens.toFloat() / contextWindow).coerceIn(0f, 1f) else 0f
}

@Serializable
data class CompactResult(val tokensAfter: Long = 0, val contextWindow: Long = 0)

/** `GET /rc/chats/:id/settings` */
@Serializable
data class ChatSettings(
    val model: ModelRef? = null,
    val approvalMode: String = "auto-edit",
    val thinkingLevel: String = "auto",
    val thinkingLevels: List<String> = listOf("auto"),
    val project: ProjectRef? = null,
    val contextUsage: ContextUsage? = null,
)

val APPROVAL_MODES = listOf("read-only", "ask", "auto-edit", "yolo")

/** `GET /rc/info` */
@Serializable
data class HostInfo(
    val protocol: Int = 1,
    val product: Product? = null,
    val host: String? = null,
    val features: List<String> = emptyList(),
    /** 电脑的标识，见 [Host.instance] */
    val instance: String? = null,
    /** 电脑现在能直连的局域网地址（`地址:端口`）；没开局域网是空的，老版本电脑不报是 null */
    val lan: List<String>? = null,
)

@Serializable
data class QuestionOption(val label: String, val description: String = "")

@Serializable
data class AgentQuestion(
    val header: String = "",
    val question: String,
    val multiSelect: Boolean = false,
    val options: List<QuestionOption> = emptyList(),
)

/** 推送过来的一条运行信号（桌面端 runObserver 的信号加上对话 id） */
@Serializable
data class RunEvent(
    val type: String,
    val chatId: String? = null,
    val sessionId: String? = null,
    val text: String? = null,
    val toolName: String? = null,
    val toolCallId: String? = null,
    val risk: String? = null,
    val allowAlways: Boolean = false,
    val questions: List<AgentQuestion> = emptyList(),
    val message: String? = null,
    val status: String? = null,
    val scope: String? = null,
    /** `team-activity`：哪个队员、什么时候 */
    val member: String? = null,
    val at: Long? = null,
    /** `tool`：对什么做的 */
    val target: String? = null,
    /** `tool-done`：`update_plan` 跑完时的整张清单 */
    val plan: List<PlanItem>? = null,
    /** `question`：到这个时刻（毫秒）没人答，电脑就按第一个选项继续 */
    val autoAnswerAt: Long? = null,
    /** 电脑发出这条时它自己的时间；和 [autoAnswerAt] 一起算还剩多久 */
    val now: Long? = null,
    /** `question-settled`：每一问的结果；[auto] 是到点自动选的 */
    val answered: List<AnswerLine> = emptyList(),
    val auto: Boolean = false,
    /** 这一轮里的序号；和读对话时给的 [LiveTurn.seq] 对上，重连后不重复、不漏 */
    val seq: Long? = null,
)

@Serializable
data class ChatsResponse(val chats: List<ChatSummary> = emptyList())

@Serializable
data class ChatDetailResponse(
    val messages: List<ChatMessage> = emptyList(),
    val pending: List<RunEvent> = emptyList(),
    /** 正在跑的这一轮到目前为止的内容；没在跑就没有 */
    val live: LiveTurn? = null,
)

@Serializable
data class LiveTurn(
    val seq: Long = 0,
    val parts: List<TimelineItem> = emptyList(),
    /** 还没跑完的工具个数；老版本电脑不报是 null */
    val toolsRunning: Int? = null,
    val plan: List<PlanItem> = emptyList(),
)

@Serializable
data class PairResponse(
    val token: String,
    val scope: String,
    val host: String? = null,
    val protocol: Int = 1,
    val product: Product? = null,
    val instance: String? = null,
)

@Serializable
data class Product(val id: String, val name: String, val version: String? = null)

@Serializable
data class NewChatResponse(val chatId: String? = null)

@Serializable
data class ErrorBody(val error: String? = null)

/** 经中转加密通道里的一帧（两个方向共用） */
@Serializable
data class RelayFrame(
    val kind: String,
    val nonce: String? = null,
    val seq: Long = 0,
    val id: String? = null,
    val method: String? = null,
    val path: String? = null,
    val headers: Map<String, String>? = null,
    val body: String? = null,
    val status: Int = 0,
    val data: String? = null,
    val code: Int = 0,
    /** 回包是二进制（图）时为 `base64` */
    val encoding: String? = null,
    val contentType: String? = null,
)

@Serializable
data class UploadResponse(val id: String)

/** 团队模式（`GET /rc/chats/:id/team`）：谁在干什么、交了什么、卡在哪 */
@Serializable
data class RemoteTeam(
    val objective: String = "",
    /** 制作人：`working` 在安排、`waiting` 在等队员交活、`idle` 没在跑 */
    val producer: String = "idle",
    val awaiting: List<String> = emptyList(),
    val verdict: String? = null,
    val verdictStale: Boolean = false,
    val deliveries: Int = 0,
    val ended: Boolean = false,
    val members: List<TeamMemberView> = emptyList(),
    val board: List<TeamTask> = emptyList(),
    val jobs: List<TeamJobView> = emptyList(),
)

/** `status`：working / waiting / assigned / delivered / stopped / idle */
@Serializable
data class TeamMemberView(
    val name: String,
    val role: String = "",
    val model: String? = null,
    val status: String = "idle",
    val activity: String? = null,
    val assignment: String? = null,
    val reason: String? = null,
)

/** `status`：todo / doing / done / blocked */
@Serializable
data class TeamTask(val id: String, val title: String, val owner: String? = null, val status: String = "todo")

@Serializable
data class TeamJobView(
    val id: String,
    val member: String,
    val title: String,
    val outcome: String? = null,
    val reason: String? = null,
    val startedAt: Long = 0,
    val endedAt: Long? = null,
    val hasReport: Boolean = false,
)

@Serializable
data class TeamReport(val report: String = "")

/** 团队里某人刚做的一步 */
data class TeamLine(val member: String, val text: String, val at: Long)

/** 回复改了的一个文件。`added`、`removed` 算不了时是 -1 */
@Serializable
data class FileChangeRef(val id: String, val path: String, val created: Boolean = false, val added: Int = 0, val removed: Int = 0)

/** 差异的一行：`same`、`add`、`remove`，或者折起来的 `gap`（[count] 行没动） */
@Serializable
data class DiffLine(val kind: String, val text: String? = null, val oldLine: Int? = null, val newLine: Int? = null, val count: Int = 0)

@Serializable
data class FileDiff(val path: String = "", val created: Boolean = false, val lines: List<DiffLine> = emptyList(), val truncated: Boolean = false)

/** `/goal` 定下的目标 */
@Serializable
data class GoalState(val objective: String = "", val settled: Boolean = false)
