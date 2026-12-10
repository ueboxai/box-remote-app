package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.ui.play.Playtest

import ai.uebox.rebox.data.OutputRef
import ai.uebox.rebox.core.SaveTarget
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableIntStateOf
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.animation.animateContentSize
import ai.uebox.rebox.core.Attachment
import ai.uebox.rebox.core.MAX_UPLOAD_BYTES
import ai.uebox.rebox.core.describeAttachment
import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.R
import ai.uebox.rebox.core.ChatState
import ai.uebox.rebox.core.LinkState
import ai.uebox.rebox.data.ChatMessage
import ai.uebox.rebox.data.ModelRef
import ai.uebox.rebox.data.TimelineItem
import ai.uebox.rebox.data.ProjectRef
import ai.uebox.rebox.data.RunEvent
import ai.uebox.rebox.ui.components.BrandMark
import ai.uebox.rebox.ui.components.ButtonKind
import ai.uebox.rebox.ui.components.RbButton
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.Hairline
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.components.LinkBadge
import ai.uebox.rebox.ui.components.settledLink
import ai.uebox.rebox.ui.components.Markdown
import ai.uebox.rebox.ui.components.Pill
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.theme.Rb
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * 一条对话。`chatId` 为 null 时是新对话：发出第一句后换成真正的 id。
 */
@Composable
fun ChatScreen(chatId: String?, onBack: () -> Unit, onCreated: (String) -> Unit) {
    val remote = ReboxApp.instance.remote
    val colors = Rb.colors
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val host by remote.host.collectAsStateWithLifecycle()
    val link = settledLink(remote.link.collectAsStateWithLifecycle().value)
    val empty = remember { MutableStateFlow(ChatState(loaded = true)) }
    val state by (chatId?.let { remote.chat(it) } ?: empty).collectAsState()
    val chats by remote.chats.collectAsStateWithLifecycle()
    val title = chats.firstOrNull { it.id == chatId }?.title ?: stringResource(R.string.chat_new)
    val canOperate = host?.canOperate == true
    val options by remote.options.collectAsStateWithLifecycle()
    var draft by remember(chatId) { mutableStateOf("") }
    // 选好的 /goal、/team、$技能，显示成输入框上方的标签，发的时候拼到正文前面
    val modes = remember(chatId) { mutableStateListOf<String>() }
    var focusComposer by remember { mutableStateOf(0) }
    // 新对话发第一句之前，设置先记在手机上，发的时候一起带过去
    var draftModel by remember { mutableStateOf<ModelRef?>(null) }
    var draftApproval by remember { mutableStateOf<String?>(null) }
    var draftProject by remember { mutableStateOf<ProjectRef?>(null) }
    var sending by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val copiedText = stringResource(R.string.msg_copied)
    // 手机没有语音识别服务时是 null，不显示麦克风
    val voice = rememberVoiceInput(draft, onText = { draft = it }, onError = { toast = it })

    // 附件：选好就开始传，传完才能发
    val attachments = remember(chatId) { mutableStateListOf<Attachment>() }
    var attachOpen by remember { mutableStateOf(false) }
    val tooLarge = stringResource(R.string.upload_too_large)
    fun startUpload(item: Attachment) {
        scope.launch {
            fun patch(change: (Attachment) -> Attachment) {
                val index = attachments.indexOfFirst { it.key == item.key }
                if (index >= 0) attachments[index] = change(attachments[index])
            }
            patch { it.copy(failed = false, progress = 0f) }
            runCatching { remote.upload(context.contentResolver, item) { p -> patch { it.copy(progress = p) } } }
                .onSuccess { id -> patch { it.copy(uploadId = id, progress = 1f) } }
                .onFailure { error ->
                    if ((error as? ai.uebox.rebox.net.RemoteError)?.code == "tooLarge") {
                        attachments.removeAll { it.key == item.key }
                        toast = tooLarge
                    } else {
                        patch { it.copy(failed = true) }
                    }
                }
        }
    }
    fun attach(uris: List<Uri>) {
        for (uri in uris) {
            val item = describeAttachment(context.contentResolver, uri) ?: continue
            if (item.size > MAX_UPLOAD_BYTES) {
                toast = tooLarge
                continue
            }
            attachments += item
            startUpload(item)
        }
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9)) { attach(it) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { attach(it) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        if (saved) cameraUri?.let { attach(listOf(it)) }
    }
    fun openCamera() {
        val dir = java.io.File(context.cacheDir, "camera").apply { mkdirs() }
        val file = java.io.File(dir, "photo-${System.currentTimeMillis()}.jpg")
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        cameraUri = uri
        takePhoto.launch(uri)
    }
    // 应用声明了相机权限（扫码要用），系统相机也就要先拿到授权
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera()
    }

    val errBusy = stringResource(R.string.err_busy)
    val errOffline = stringResource(R.string.err_offline)
    val errGeneric = stringResource(R.string.err_generic)
    val errSettingsBusy = stringResource(R.string.settings_busy)
    fun describe(code: String?): String? = when (code) {
        null -> null
        "busy" -> errBusy
        "offline", "noWindow", "timeout" -> errOffline
        else -> errGeneric
    }

    val features by remote.features.collectAsStateWithLifecycle()
    // 能回退：电脑支持、可操作、这条对话没在跑
    val canRewind = canOperate && chatId != null && "rewind" in features && !state.running
    var confirmRegenerate by remember { mutableStateOf<ChatMessage?>(null) }
    var editing by remember { mutableStateOf<ChatMessage?>(null) }
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val outputs = rememberOutputs(remote, chatId) { res -> toast = context.getString(res) }
    val storageGate = rememberStorageGate()
    val actions = MessageActions(
        outputs = outputs,
        saveOutput = { output ->
            storageGate {
                outputs?.save(output) { target ->
                    toast = context.getString(
                        when (target) {
                            SaveTarget.Photo -> R.string.saved_photo
                            SaveTarget.Audio -> R.string.saved_audio
                            SaveTarget.Video -> R.string.saved_video
                            SaveTarget.Download -> R.string.saved_download
                        },
                    )
                }
            }
        },
        // 试玩链接由 PlaytestLinks 接到 Rebox 里打开
        openWeb = { url -> runCatching { uriHandler.openUri(url) } },
        copy = { text ->
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("message", text))
            toast = copiedText
        },
        regenerate = if (canRewind) {
            { message ->
                // 不是最后一条回复：之后的都会被删，先问一句
                if (state.messages.lastOrNull()?.id == message.id) {
                    scope.launch { describe(remote.regenerate(chatId!!, message.id))?.let { toast = it } }
                } else {
                    confirmRegenerate = message
                }
            }
        } else {
            null
        },
        edit = if (canRewind) {
            { message -> editing = message }
        } else {
            null
        },
    )

    LaunchedEffect(chatId) {
        chatId?.let(remote::loadChat)
        chatId?.let(remote::loadSettings)
        chatId?.let(remote::loadTeam)
        chatId?.let(remote::loadGoal)
    }
    // 团队在跑时隔一会儿重读一次：推送丢了也不至于一直停在旧的样子
    val teamBusy = state.team?.let { team -> team.producer != "idle" || team.members.any { it.status == "working" } } == true
    LaunchedEffect(chatId, teamBusy) {
        while (teamBusy && chatId != null) {
            kotlinx.coroutines.delay(15_000)
            remote.loadTeam(chatId)
        }
    }
    var teamOpen by remember(chatId) { mutableStateOf(false) }
    // 开新对话时刷一下选项：电脑上刚加的模型、刚建的项目要能选到
    LaunchedEffect(chatId == null) { if (chatId == null) remote.reloadOptions() }
    // 一轮跑完，设置可能在桌面上被改过
    LaunchedEffect(state.running) { if (!state.running) chatId?.let(remote::loadSettings) }
    // 新对话刚建好时电脑上可能还读不到设置，读不到就隔一会儿再读，不然这一轮跑完之前顶栏都没有设置按钮
    val settingsMissing = chatId != null && state.settings == null
    LaunchedEffect(chatId, settingsMissing) {
        if (!settingsMissing) return@LaunchedEffect
        repeat(20) {
            kotlinx.coroutines.delay(1_500)
            if (state.settings != null) return@LaunchedEffect
            chatId?.let(remote::loadSettings)
        }
    }

    // 有新内容就滚到底（列表是倒序的，0 就是最底下）
    val itemCount = state.messages.size + state.pending.size + if (state.running) 1 else 0
    LaunchedEffect(itemCount) {
        if (listState.firstVisibleItemIndex <= 2) listState.animateScrollToItem(0)
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            kotlinx.coroutines.delay(2600)
            toast = null
        }
    }

    val uploadWait = stringResource(R.string.upload_wait)
    var compacting by remember(chatId) { mutableStateOf(false) }
    val compactedText = stringResource(R.string.compacted)
    val compactTooShort = stringResource(R.string.compact_too_short)
    val compactAlready = stringResource(R.string.compact_already)
    fun send() {
        val body = draft.trim()
        if ((body.isEmpty() && attachments.isEmpty()) || sending) return
        val text = (modes + body).filter { it.isNotEmpty() }.joinToString(" ")
        if (attachments.any { !it.ready }) {
            toast = uploadWait
            return
        }
        val files = attachments.toList()
        voice?.cancel?.invoke()
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        sending = true
        scope.launch {
            if (chatId == null) {
                remote.newChat(text, draftModel, draftApproval, draftProject, files)
                    .onSuccess {
                        draft = ""
                        modes.clear()
                        attachments.clear()
                        onCreated(it)
                    }
                    .onFailure { toast = errOffline }
            } else {
                val error = remote.send(chatId, text, files)
                if (error == null) {
                    draft = ""
                    modes.clear()
                    attachments.clear()
                } else {
                    toast = describe(error)
                }
            }
            sending = false
        }
    }

    // 对话设置（模型、思考、审批，新对话还有项目）放在顶栏右边
        val opts = options
        val settings = state.settings
        val settingsButton: (@Composable () -> Unit)? = if (canOperate && opts != null && (chatId == null || settings != null)) {
            {
            ChatSettingsButton(
                options = opts,
                model = if (chatId == null) draftModel ?: opts.defaultModel else settings?.model,
                approvalMode = if (chatId == null) draftApproval ?: opts.defaultApprovalMode else settings!!.approvalMode,
                thinking = settings?.thinkingLevel,
                thinkingLevels = settings?.thinkingLevels ?: emptyList(),
                showProject = chatId == null,
                project = draftProject,
                onModel = { model ->
                    if (chatId == null) {
                        draftModel = model
                    } else {
                        scope.launch {
                            val error = remote.setSettings(chatId, model = model)
                            if (error == "busy") toast = errSettingsBusy else describe(error)?.let { toast = it }
                        }
                    }
                },
                onThinking = { level ->
                    chatId?.let { id -> scope.launch { describe(remote.setSettings(id, thinkingLevel = level))?.let { toast = it } } }
                },
                onApproval = { mode ->
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    if (chatId == null) {
                        draftApproval = mode
                    } else {
                        scope.launch { describe(remote.setSettings(chatId, approvalMode = mode))?.let { toast = it } }
                    }
                },
                onProject = { draftProject = it },
                context = settings?.contextUsage,
                compacting = compacting,
                onCompact = if (chatId != null && "compact" in features && !state.running) {
                    {
                        compacting = true
                        scope.launch {
                            toast = when (val error = remote.compact(chatId)) {
                                null -> compactedText
                                "too-short", "empty" -> compactTooShort
                                "already-compact" -> compactAlready
                                else -> describe(error)
                            }
                            compacting = false
                        }
                    }
                } else {
                    null
                },
            )
            }
        } else {
            null
        }
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.page)
            .imePadding(),
    ) {
        // 顶栏
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(RbIcons.Back, stringResource(R.string.back), onBack)
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 连得好好的就不占地方，只在断开、重连、失效时出来
                AnimatedVisibility(
                    visible = link != LinkState.Online && link != LinkState.Idle,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) { LinkBadge(link) }
            }
            val lastRelease = remember(chatId, state.messages) {
                state.messages.asReversed().firstNotNullOfOrNull { PlaytestReceipt.from(chatId, it) }
            }
            lastRelease?.let { release ->
                TextButton(onClick = { release.open(context) }) {
                    Icon(RbIcons.Play, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.workstation_play_recent))
                }
            }
            settingsButton?.invoke()
        }
        // 内容滚到顶栏底下时出一条细线
        val scrolledUnder by remember { derivedStateOf { listState.canScrollForward } }
        val lineAlpha by animateFloatAsState(if (scrolledUnder) 1f else 0f, label = "topLine")
        Hairline(
            Modifier
                .fillMaxWidth()
                .alpha(lineAlpha),
        )
        val teamShown = state.team?.takeIf { it.members.isNotEmpty() || it.objective.isNotBlank() }
        teamShown?.let { team -> TeamStrip(team, onOpen = { teamOpen = true }) }
        // 团队那一条里已经有目标了，不再单放一条
        if (teamShown == null) state.goal?.takeIf { it.objective.isNotBlank() }?.let { GoalStrip(it) }

        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Bottom),
                modifier = Modifier.fillMaxSize(),
            ) {
                // 倒序：先放最底下的
                items(state.pending.reversed(), key = { "p-" + it.toolCallId }) { pending ->
                    Box(Modifier.animateItem()) {
                        if (pending.type == "approval") {
                            ApprovalCard(pending, canOperate) { verdict ->
                                scope.launch {
                                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                    describe(remote.approve(chatId ?: return@launch, pending.toolCallId.orEmpty(), verdict))
                                        ?.let { toast = it }
                                }
                            }
                        } else {
                            QuestionCard(
                                pending,
                                canOperate,
                                onHold = { chatId?.let { remote.holdQuestion(it, pending.toolCallId.orEmpty()) } },
                            ) { action, answers ->
                                scope.launch {
                                    describe(remote.answer(chatId ?: return@launch, pending.toolCallId.orEmpty(), action, answers))
                                        ?.let { toast = it }
                                }
                            }
                        }
                    }
                }
                if (state.running) {
                    item(key = "live") {
                        LiveBlock(
                            state.liveParts,
                            Modifier.animateItem(),
                            team = state.team,
                            teamFeed = state.teamFeed,
                            note = state.liveNote,
                            asking = state.pending.any { it.type == "question" },
                            plan = state.plan,
                            idle = state.toolsRunning == 0,
                        )
                    }
                }
                items(state.messages.reversed(), key = { it.id }) { message ->
                    MessageItem(message, chatId, Modifier.animateItem(), actions)
                }
                if (chatId == null && state.messages.isEmpty()) {
                    item(key = "blank") {
                        Box(Modifier.fillParentMaxSize(), Alignment.Center) {
                            BrandMark(44.dp, Modifier.alpha(0.12f))
                        }
                    }
                }
                if (!state.loaded) {
                    item { Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { BrandMark(28.dp, breathe = true) } }
                }
            }

            // 往上翻了就给一个回到最新的按钮
            val awayFromLatest by remember {
                derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 600 }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = awayFromLatest,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .shadow(8.dp, CircleShape, ambientColor = colors.text.copy(alpha = 0.15f))
                        .clip(CircleShape)
                        .background(colors.surface)
                        .border(1.dp, colors.border, CircleShape)
                        .pressable { scope.launch { listState.animateScrollToItem(0) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(RbIcons.ArrowDown, stringResource(R.string.scroll_latest), Modifier.size(18.dp), tint = colors.text)
                }
            }

            // 轻提示
            androidx.compose.animation.AnimatedVisibility(
                visible = toast != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
            ) {
                Text(
                    toast.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onInverse,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.inverse)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        if (canOperate) {
            if (chatId?.startsWith("workstation-") == true && canOperate) {
                Row {
                    listOf(
                        R.string.workstation_check to "/检查",
                        R.string.workstation_publish to "/发布试玩",
                        R.string.workstation_history to "/源码历史",
                    ).forEach { (label, command) ->
                        TextButton(enabled = !sending && !state.running, onClick = {
                            sending = true
                            scope.launch {
                                try {
                                    remote.send(chatId, command, emptyList())?.let { toast = describe(it) }
                                } finally {
                                    sending = false
                                }
                            }
                        }) { Text(stringResource(label)) }
                    }
                }
            }
            Composer(
                leading = {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .pressable { attachOpen = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(RbIcons.Plus, stringResource(R.string.attach), Modifier.size(22.dp), tint = colors.textSecondary)
                    }
                },
                top = if (attachments.isNotEmpty() || modes.isNotEmpty()) {
                    {
                        if (modes.isNotEmpty()) {
                            ModeTray(modes, onRemove = { modes.remove(it) }, modifier = Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp))
                        }
                        if (attachments.isNotEmpty()) {
                            AttachmentTray(
                                attachments,
                                onRemove = { item -> attachments.removeAll { it.key == item.key } },
                                onRetry = ::startUpload,
                                modifier = Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                canSend = attachments.isNotEmpty(),
                onVoice = voice?.toggle,
                listening = voice?.listening == true,
                value = draft,
                onValueChange = { draft = it },
                running = state.running && chatId != null,
                sending = sending,
                onSend = ::send,
                autoFocus = chatId == null,
                focusSignal = focusComposer,
                onStop = {
                    scope.launch {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        describe(remote.stop(chatId ?: return@launch))?.let { toast = it }
                    }
                },
            )
        } else {
            Text(
                stringResource(R.string.read_only),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(16.dp),
            )
        }
    }

    if (attachOpen) {
        AttachSheet(
            onDismiss = { attachOpen = false },
            canAttach = "upload" in features,
            skills = options?.skills.orEmpty(),
            onInsert = { token ->
                attachOpen = false
                if (token !in modes) modes.add(token)
                focusComposer++
            },
            onCamera = {
                attachOpen = false
                if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    openCamera()
                } else {
                    cameraPermission.launch(android.Manifest.permission.CAMERA)
                }
            },
            onPhotos = {
                attachOpen = false
                pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onFiles = {
                attachOpen = false
                pickFiles.launch(arrayOf("*/*"))
            },
        )
    }

    if (teamOpen && chatId != null) {
        state.team?.let { team -> TeamSheet(chatId, team) { teamOpen = false } }
    }

    confirmRegenerate?.let { message ->
        AlertDialog(
            onDismissRequest = { confirmRegenerate = null },
            containerColor = colors.surface,
            title = { Text(stringResource(R.string.regenerate_title), color = colors.text) },
            text = { Text(stringResource(R.string.regenerate_text), color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRegenerate = null
                    scope.launch { describe(remote.regenerate(chatId!!, message.id))?.let { toast = it } }
                }) { Text(stringResource(R.string.msg_regenerate), color = colors.text) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRegenerate = null }) { Text(stringResource(R.string.cancel), color = colors.textSecondary) }
            },
        )
    }

    editing?.let { message ->
        EditDialog(
            initial = message.text,
            onDismiss = { editing = null },
        ) { text ->
            editing = null
            scope.launch { describe(remote.edit(chatId!!, message.id, text))?.let { toast = it } }
        }
    }
}

@Composable
private fun MessageItem(
    message: ChatMessage,
    chatId: String?,
    modifier: Modifier = Modifier,
    actions: MessageActions = MessageActions(),
) {
    val colors = Rb.colors
    if (message.isUser) {
        var menu by remember { mutableStateOf(false) }
        val haptic = LocalHapticFeedback.current
        Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            UserAttachments(message, chatId)
            if (message.text.isNotBlank()) Text(
                message.text,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.text,
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                    .background(colors.raised)
                    .combinedClickable(onClick = {}, onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    })
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            )
        }
        if (menu) {
            UserMessageMenu(
                onDismiss = { menu = false },
                onCopy = {
                    menu = false
                    actions.copy(message.text)
                },
                onEdit = actions.edit?.let { edit ->
                    {
                        menu = false
                        edit(message)
                    }
                },
            )
        }
    } else {
        Column(modifier.fillMaxWidth()) {
            val release = remember(chatId, message.text, message.role) { PlaytestReceipt.from(chatId, message) }
            if (release != null) {
                val context = LocalContext.current
                Text(stringResource(R.string.workstation_build_ready), style = MaterialTheme.typography.titleMedium, color = colors.text)
                release.revision?.let {
                    Text(stringResource(R.string.workstation_source_revision, it), color = colors.textMuted,
                        style = MaterialTheme.typography.bodySmall)
                }
                RbButton(stringResource(R.string.workstation_play), { release.open(context) },
                    modifier = Modifier.padding(top = 8.dp), icon = RbIcons.Play)
            } else if (message.timeline.isNotEmpty()) {
                Timeline(message.timeline, onLink = actions.linkHandler(message))
                // 老版本电脑给的时间线里可能没有正文
                if (message.text.isNotBlank() && message.timeline.none { it.kind == "text" }) {
                    Markdown(message.text, onLink = actions.linkHandler(message))
                }
            } else {
                ToolRow(remember(message.tools) { message.tools.map { TimelineItem("tool", name = it) } })
                if (message.text.isNotBlank()) {
                    Markdown(message.text, onLink = actions.linkHandler(message))
                }
            }
            val playtest = remember(message.text) { if (release == null) Playtest.linkIn(message.text) else null }
            if (playtest != null) {
                val context = LocalContext.current
                RbButton(stringResource(R.string.workstation_play), { Playtest.open(context, playtest) },
                    modifier = Modifier.padding(top = 8.dp), icon = RbIcons.Play)
            }
            if (chatId != null && message.media.isNotEmpty()) {
                MediaStrip(chatId, message.media, Modifier.padding(top = 12.dp))
            }
            if (chatId != null && message.changes.isNotEmpty()) {
                var open by remember(message.id) { mutableStateOf(false) }
                ChangesRow(message.changes, onOpen = { open = true }, modifier = Modifier.padding(top = 12.dp))
                if (open) ChangesSheet(chatId, message.changes) { open = false }
            }
            val outputs = actions.outputs
            if (outputs != null && message.outputs.isNotEmpty()) {
                OutputList(message.outputs, outputs, actions.saveOutput, Modifier.padding(top = 12.dp))
            }
            when (message.outcome) {
                "stopped" -> Pill(stringResource(R.string.outcome_stopped))
                "error" -> Pill(stringResource(R.string.outcome_error), tint = colors.danger, background = colors.dangerTint)
            }
            if (message.text.isNotBlank()) {
                Row(Modifier.padding(top = 4.dp)) {
                    SmallAction(RbIcons.Copy, stringResource(R.string.msg_copy)) { actions.copy(message.text) }
                    actions.regenerate?.takeUnless { message.id.startsWith(ai.uebox.rebox.core.LIVE_PREFIX) }?.let { regenerate ->
                        SmallAction(RbIcons.Retry, stringResource(R.string.msg_regenerate)) { regenerate(message) }
                    }
                }
            }
        }
    }
}

/** 一条消息上能做的事。为 null 的不显示（电脑不支持、或者正在跑） */
class MessageActions(
    val copy: (String) -> Unit = {},
    val regenerate: ((ChatMessage) -> Unit)? = null,
    val edit: ((ChatMessage) -> Unit)? = null,
    val outputs: OutputsController? = null,
    val openWeb: (String) -> Unit = {},
    val saveOutput: (OutputRef) -> Unit = {},
)

/** 回复里的链接：网址交给浏览器，电脑上的路径按文件名认回这条回复的产出 */
private fun MessageActions.linkHandler(message: ChatMessage): (String) -> Unit = { url ->
    val controller = outputs
    if (controller != null) controller.openLink(url, message.outputs, openWeb) else if (url.startsWith("http")) openWeb(url)
}

@Composable
private fun SmallAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(17.dp), tint = Rb.colors.textMuted)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun UserMessageMenu(onDismiss: () -> Unit, onCopy: () -> Unit, onEdit: (() -> Unit)?) {
    val colors = Rb.colors
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.borderStrong),
            )
        },
    ) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            MenuRow(RbIcons.Copy, stringResource(R.string.msg_copy), onCopy)
            if (onEdit != null) MenuRow(RbIcons.Pencil, stringResource(R.string.msg_edit), onEdit)
        }
    }
}

@Composable
private fun EditDialog(initial: String, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    val colors = Rb.colors
    var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(initial, androidx.compose.ui.text.TextRange(initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text(stringResource(R.string.edit_title), color = colors.text) },
        text = {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.text),
                cursorBrush = SolidColor(colors.text),
                maxLines = 8,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.raised)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSend(text.text.trim()) }, enabled = text.text.isNotBlank()) {
                Text(stringResource(R.string.send), color = colors.text)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = colors.textSecondary) }
        },
    )
}

@Composable
private fun MenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = Rb.colors.text)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = Rb.colors.text)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolRow(items: List<TimelineItem>) {
    if (items.isEmpty()) return
    val tools = remember(items) { items.map { it.name.orEmpty() } }
    // 调得多了收成一行，点开再看是哪些
    val foldable = tools.size > TOOLS_SHOWN
    var open by remember { mutableStateOf(false) }
    if (foldable) {
        val colors = Rb.colors
        Row(
            Modifier
                .padding(bottom = 10.dp)
                .clip(RoundedCornerShape(50))
                .background(colors.raised)
                .pressable { open = !open }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(RbIcons.Tool, null, Modifier.size(12.dp), tint = colors.textSecondary)
            Spacer(Modifier.width(5.dp))
            Text(
                stringResource(R.string.tools_count, tools.size),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.width(3.dp))
            Icon(
                RbIcons.ChevronDown,
                null,
                Modifier.size(14.dp).rotate(if (open) 180f else 0f),
                tint = colors.textMuted,
            )
        }
        if (!open) return
    }
    // 电脑说了每一步对什么做的：一步一行。没说就只有名字，摆成一排
    if (items.any { !it.target.isNullOrBlank() }) {
        Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.name.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Rb.colors.textSecondary,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        item.target.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Rb.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        return
    }
    // 同名工具连着调多次时合并成「名字 ×3」
    val grouped = remember(tools) {
        tools.fold(mutableListOf<Pair<String, Int>>()) { acc, name ->
            if (acc.lastOrNull()?.first == name) acc[acc.lastIndex] = name to acc.last().second + 1 else acc += name to 1
            acc
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(bottom = 10.dp),
    ) {
        grouped.forEach { (name, count) -> Pill(if (count > 1) "$name ×$count" else name, RbIcons.Tool) }
    }
}

@Composable
private fun LiveBlock(
    parts: List<TimelineItem>,
    modifier: Modifier = Modifier,
    team: ai.uebox.rebox.data.RemoteTeam? = null,
    teamFeed: List<ai.uebox.rebox.data.TeamLine> = emptyList(),
    note: String? = null,
    /** 有提问在等用户回答 */
    asking: Boolean = false,
    plan: List<ai.uebox.rebox.data.PlanItem> = emptyList(),
    /** 电脑说工具都跑完了：模型在想下一步 */
    idle: Boolean = false,
) {
    val colors = Rb.colors
    val caret = rememberInfiniteTransition(label = "caret").animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(530, easing = LinearEasing), RepeatMode.Reverse),
        label = "caretAlpha",
    )
    // 电脑那边的正文是一阵一阵到的：按稳定的节奏往外放，落后多了就放快些，不再一跳一大段
    val total = parts.sumOf { if (it.kind == "text") it.text.orEmpty().length else 0 }
    var shown by remember { mutableIntStateOf(total) }
    LaunchedEffect(total) {
        if (total < shown) shown = total
        // 重连后一次补回来一大段：直接显示到快结尾，只把最后一点打出来
        if (total - shown > 400) shown = total - 40
        while (shown < total) {
            shown = minOf(total, shown + maxOf(1, (total - shown) / 6))
            delay(32)
        }
    }
    val visible = remember(parts, shown) { parts.revealed(shown) }
    val last = visible.lastOrNull()
    Column(modifier.fillMaxWidth()) {
        if (visible.isNotEmpty()) Timeline(visible, caretAlpha = if (last?.kind == "text") caret.value else null)
        if (plan.isNotEmpty()) PlanList(plan, Modifier.padding(top = if (visible.isEmpty()) 0.dp else 12.dp))
        // 团队在干活：说每个人在做什么，比「正在思考」有用得多
        val teamActive = team != null && (teamFeed.isNotEmpty() || team.members.any { it.status == "working" })
        if (teamActive) {
            TeamLiveFeed(team, teamFeed, Modifier.padding(top = if (parts.isEmpty()) 0.dp else 14.dp))
        } else if (last?.kind != "text") {
            Row(
                Modifier.padding(top = if (parts.isEmpty() && plan.isEmpty()) 0.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrandMark(16.dp, breathe = true)
                Spacer(Modifier.width(10.dp))
                val tool = last?.takeIf { it.kind == "tool" }?.name
                Text(
                    when {
                        tool == null || (idle && !asking) -> stringResource(R.string.live_thinking)
                        // 提问答完（或电脑到点自动选了）之后没有别的信号，不能还写着在运行它
                        tool == ASK_TOOL -> stringResource(if (asking) R.string.live_asking else R.string.live_thinking)
                        else -> stringResource(R.string.live_tool, tool)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                )
            }
            val detail = (note ?: last?.target).takeIf { last?.kind == "tool" && last.name != ASK_TOOL && !idle }
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 26.dp, top = 4.dp),
                )
            }
        }
    }
}

/** 一排最多直接摆这么多个工具，再多就收起来 */
private const val TOOLS_SHOWN = 6

/** GDBox、UEBox 向用户提问的那个工具 */
private const val ASK_TOOL = "ask_user"

/** 只放出前 [chars] 个正文字符；正文没放完时，后面的工具和插话也先不画 */
private fun List<TimelineItem>.revealed(chars: Int): List<TimelineItem> {
    var left = chars
    val out = mutableListOf<TimelineItem>()
    for (item in this) {
        if (item.kind != "text") {
            out += item
            continue
        }
        val text = item.text.orEmpty()
        if (text.length <= left) {
            out += item
            left -= text.length
        } else {
            if (left > 0) out += item.copy(text = text.take(left))
            break
        }
    }
    return out
}

/** 按时间线画一条回复：相邻的工具并成一排，正文走 Markdown，插话是靠右的描边气泡 */
@Composable
private fun Timeline(items: List<TimelineItem>, caretAlpha: Float? = null, onLink: ((String) -> Unit)? = null) {
    // 相邻的工具并成一组，其余一项一组
    val groups = remember(items) {
        items.fold(listOf<List<TimelineItem>>()) { acc, item ->
            val last = acc.lastOrNull()
            if (item.kind == "tool" && last?.firstOrNull()?.kind == "tool") acc.dropLast(1) + listOf(last + item) else acc + listOf(listOf(item))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        groups.forEachIndexed { index, group ->
            val first = group.first()
            when (first.kind) {
                "tool" -> ToolRow(group)
                "answer" -> AnswerBlock(first)
                "steer" -> SteerBubble(first.text.orEmpty())
                else -> Markdown(
                    first.text.orEmpty(),
                    caretAlpha = if (index == groups.lastIndex) caretAlpha else null,
                    onLink = onLink,
                )
            }
        }
    }
}

/** Agent 列的步骤：做完的打勾，正在做的那步用正文色 */
@Composable
private fun PlanList(plan: List<ai.uebox.rebox.data.PlanItem>, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        plan.forEach { item ->
            val current = item.status == "in_progress"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    if (item.status == "completed") {
                        Icon(RbIcons.Check, null, Modifier.size(14.dp), tint = colors.textMuted)
                    } else {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .then(if (current) Modifier.background(colors.text) else Modifier.border(1.dp, colors.borderStrong, CircleShape)),
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    item.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (current) colors.text else colors.textMuted,
                )
            }
        }
    }
}

/** 一次提问答成了什么 */
@Composable
private fun AnswerBlock(item: TimelineItem) {
    val colors = Rb.colors
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, colors.border, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (item.auto) Pill(stringResource(R.string.answer_auto))
        item.answers.forEach { line ->
            Row {
                Text(line.header, style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
                Spacer(Modifier.width(10.dp))
                Text(
                    line.text.ifBlank { stringResource(R.string.answer_delegated) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.text,
                )
            }
        }
    }
}

/** 运行中插进去的话 */
@Composable
private fun SteerBubble(text: String) {
    val colors = Rb.colors
    val shape = RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(shape)
                .border(1.dp, colors.border, shape)
                .padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun ApprovalCard(event: RunEvent, canOperate: Boolean, onVerdict: (String) -> Unit) {
    val colors = Rb.colors
    var busy by remember { mutableStateOf(false) }
    // 最后一行是无底色按钮时，按钮自带的留白已经够了
    CardFrame(accent = colors.warning, bottom = if (canOperate && event.allowAlways) 4.dp else 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(stringResource(R.string.notify_approval), tint = colors.warning, background = colors.warningTint)
            if (!event.risk.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                Pill(event.risk)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(event.toolName.orEmpty(), style = MaterialTheme.typography.titleMedium, color = colors.text)
        if (canOperate) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RbButton(
                    stringResource(R.string.approve),
                    onClick = { busy = true; onVerdict("approve") },
                    icon = RbIcons.Check,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
                RbButton(
                    stringResource(R.string.reject),
                    onClick = { busy = true; onVerdict("reject") },
                    kind = ButtonKind.Danger,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
            }
            if (event.allowAlways) {
                RbButton(
                    stringResource(R.string.approve_always),
                    onClick = { busy = true; onVerdict("always") },
                    kind = ButtonKind.Ghost,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(
    event: RunEvent,
    canOperate: Boolean,
    onHold: () -> Unit = {},
    onAnswer: (String, List<String>?) -> Unit,
) {
    val colors = Rb.colors
    val picked = remember(event.toolCallId) { event.questions.map { mutableStateListOf<String>() } }
    var busy by remember { mutableStateOf(false) }
    // 全部权限档下电脑到点会自己选第一项：剩多久要让人看得到
    val deadline = event.autoAnswerAt
    var left by remember(deadline) { mutableStateOf(deadline?.let { ((it - System.currentTimeMillis()) / 1000).coerceAtLeast(0) }) }
    LaunchedEffect(deadline) {
        if (deadline == null) return@LaunchedEffect
        // 到 0 就停：之后等电脑发 question-settled 撤卡片
        do {
            val remaining = ((deadline - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
            left = remaining
            if (remaining > 0) delay(1_000)
        } while (remaining > 0)
    }
    CardFrame(accent = colors.text) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(stringResource(R.string.notify_question))
            left?.let {
                Spacer(Modifier.width(8.dp))
                Pill(
                    stringResource(R.string.question_auto, "%d:%02d".format(it / 60, it % 60)),
                    tint = colors.warning,
                    background = colors.warningTint,
                )
            }
        }
        event.questions.forEachIndexed { index, question ->
            Spacer(Modifier.height(14.dp))
            Text(question.question, style = MaterialTheme.typography.titleMedium, color = colors.text)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                question.options.forEach { option ->
                    val selected = option.label in picked[index]
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) colors.inverse else colors.raised)
                            .border(1.dp, if (selected) colors.inverse else colors.border, RoundedCornerShape(12.dp))
                            .pressable(enabled = canOperate && !busy) {
                                if (deadline != null) onHold()
                                val list = picked[index]
                                if (question.multiSelect) {
                                    if (selected) list.remove(option.label) else list.add(option.label)
                                } else {
                                    list.clear()
                                    if (!selected) list.add(option.label)
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            option.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) colors.onInverse else colors.text,
                        )
                        if (option.description.isNotBlank()) {
                            Text(
                                option.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (selected) colors.onInverse.copy(alpha = 0.7f) else colors.textMuted,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
        if (canOperate) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RbButton(
                    stringResource(R.string.submit),
                    onClick = {
                        busy = true
                        onAnswer("accept", picked.map { it.joinToString("、") })
                    },
                    enabled = !busy && picked.any { it.isNotEmpty() },
                    modifier = Modifier.weight(1f),
                )
                RbButton(
                    stringResource(R.string.skip),
                    onClick = {
                        busy = true
                        onAnswer("decline", null)
                    },
                    kind = ButtonKind.Secondary,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun CardFrame(accent: androidx.compose.ui.graphics.Color, bottom: Dp = 18.dp, content: @Composable () -> Unit) {
    val colors = Rb.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, accent.copy(alpha = 0.45f), shape)
            .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = bottom),
    ) { content() }
}

@Composable
private fun Composer(
    value: String,
    onValueChange: (String) -> Unit,
    running: Boolean,
    sending: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    autoFocus: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    onVoice: (() -> Unit)? = null,
    listening: Boolean = false,
    top: (@Composable () -> Unit)? = null,
    canSend: Boolean = false,
    focusSignal: Int = 0,
) {
    val colors = Rb.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(autoFocus) { if (autoFocus) focus.requestFocus() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(26.dp))
            .animateContentSize(),
    ) {
        top?.invoke()
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = if (leading != null) 6.dp else 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(10.dp))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.text),
                cursorBrush = SolidColor(colors.text),
                maxLines = 6,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .heightIn(min = 44.dp)
                    .padding(vertical = 10.dp),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            Text(stringResource(R.string.composer_hint), style = MaterialTheme.typography.bodyLarge, color = colors.textMuted)
                        }
                        inner()
                    }
                },
            )
            // 听的时候字会边说边填进来，麦克风要一直留着好点停
            if (onVoice != null && (listening || (value.isBlank() && !canSend))) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (listening) colors.dangerTint else androidx.compose.ui.graphics.Color.Transparent)
                        .pressable(onClick = onVoice),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        RbIcons.Mic,
                        stringResource(if (listening) R.string.voice_stop else R.string.voice_input),
                        Modifier.size(21.dp),
                        tint = if (listening) colors.danger else colors.textSecondary,
                    )
                }
            }
            val showStop = running && value.isBlank() && !canSend
            AnimatedContent(
                targetState = showStop,
                transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
                label = "sendStop",
            ) { stop ->
                val enabled = stop || ((value.isNotBlank() || canSend) && !sending)
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (stop) colors.dangerTint else if (enabled) colors.inverse else colors.raised)
                        .pressable(enabled = enabled, onClick = if (stop) onStop else onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (stop) RbIcons.Stop else RbIcons.Send,
                        stringResource(if (stop) R.string.stop else R.string.send),
                        Modifier.size(20.dp),
                        tint = if (stop) colors.danger else if (enabled) colors.onInverse else colors.textMuted,
                    )
                }
            }
        }
    }
}
