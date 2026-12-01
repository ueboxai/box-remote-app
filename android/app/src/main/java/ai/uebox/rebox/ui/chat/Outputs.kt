package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.R
import ai.uebox.rebox.core.Remote
import ai.uebox.rebox.data.OutputRef
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.theme.Rb
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import ai.uebox.rebox.core.MediaSaver
import ai.uebox.rebox.core.SaveTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.net.URLDecoder

/** 同一时间只放一首 */
class AudioPlayback {
    var playingId by mutableStateOf<String?>(null)
        private set
    var paused by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    private var player: MediaPlayer? = null

    fun play(id: String, file: File) {
        stop()
        player = MediaPlayer().apply {
            setDataSource(file.path)
            setOnCompletionListener { stop() }
            prepare()
            start()
        }
        playingId = id
    }

    fun toggle() {
        val current = player ?: return
        if (current.isPlaying) current.pause() else current.start()
        paused = !current.isPlaying
    }

    fun stop() {
        player?.release()
        player = null
        playingId = null
        paused = false
        progress = 0f
    }

    fun tick() {
        val current = player ?: return
        if (current.duration > 0) progress = current.currentPosition.toFloat() / current.duration
    }
}

/** 一条对话里工具产出的下载、播放、打开 */
class OutputsController(
    private val scope: CoroutineScope,
    private val context: Context,
    private val remote: Remote,
    private val chatId: String,
    val playback: AudioPlayback,
    private val onError: (Int) -> Unit,
) {
    /** 正在下的：编号 → 进度 */
    val downloading = mutableStateMapOf<String, Float>()

    fun open(output: OutputRef) {
        if (output.kind == "audio" && playback.playingId == output.id) {
            playback.toggle()
            return
        }
        if (output.id in downloading) return
        scope.launch {
            downloading[output.id] = 0f
            val file = runCatching {
                remote.download(chatId, output, File(context.cacheDir, "outputs")) { downloading[output.id] = it }
            }.getOrNull()
            downloading.remove(output.id)
            if (file == null) {
                onError(R.string.err_generic)
                return@launch
            }
            if (output.kind == "audio") {
                runCatching { playback.play(output.id, file) }.onFailure { openWithApp(file, output) }
            } else {
                openWithApp(file, output)
            }
        }
    }

    /** 下好（下过就直接用）再存到手机的音乐 / 影片 / 下载 */
    fun save(output: OutputRef, onSaved: (SaveTarget) -> Unit) {
        if (output.id in downloading) return
        scope.launch {
            downloading[output.id] = 0f
            val target = runCatching {
                val file = remote.download(chatId, output, File(context.cacheDir, "outputs")) { downloading[output.id] = it }
                withContext(Dispatchers.IO) { MediaSaver.save(context, file, output.name) }
            }.getOrNull()
            downloading.remove(output.id)
            if (target == null) onError(R.string.save_failed) else onSaved(target)
        }
    }

    /** 回复里的「试听」这类链接指的是电脑上的路径：按文件名认回产出 */
    fun openLink(url: String, outputs: List<OutputRef>, openWeb: (String) -> Unit) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            openWeb(url)
            return
        }
        val name = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
            .substringBefore('?').substringAfterLast('/').substringAfterLast('\\')
        outputs.firstOrNull { it.name == name }?.let(::open)
    }

    private fun openWithApp(file: File, output: OutputRef) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val type = when (output.kind) {
            "video" -> "video/*"
            "audio" -> "audio/*"
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(Intent.createChooser(intent, output.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            onError(R.string.output_no_app)
        }
    }
}

@Composable
fun rememberOutputs(remote: Remote, chatId: String?, onError: (Int) -> Unit): OutputsController? {
    chatId ?: return null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playback = remember(chatId) { AudioPlayback() }
    DisposableEffect(playback) { onDispose { playback.stop() } }
    LaunchedEffect(playback.playingId) {
        while (playback.playingId != null) {
            playback.tick()
            delay(250)
        }
    }
    return remember(chatId) { OutputsController(scope, context.applicationContext, remote, chatId, playback, onError) }
}

/** 回复下面那一列：音频能直接放，视频和模型下好后交给手机上的应用打开 */
@Composable
fun OutputList(outputs: List<OutputRef>, controller: OutputsController, onSave: (OutputRef) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        outputs.forEach { OutputCard(it, controller, onSave) }
    }
}

@Composable
private fun OutputCard(output: OutputRef, controller: OutputsController, onSave: (OutputRef) -> Unit) {
    val colors = Rb.colors
    val context = LocalContext.current
    val progress = controller.downloading[output.id]
    val playing = controller.playback.playingId == output.id
    Row(
        Modifier
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.raised)
            .pressable { controller.open(output) }
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (output.kind == "model") colors.surface else colors.inverse),
            contentAlignment = Alignment.Center,
        ) {
            when {
                progress != null -> CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(22.dp),
                    color = if (output.kind == "model") colors.text else colors.onInverse,
                    trackColor = colors.border,
                    strokeWidth = 2.dp,
                )
                output.kind == "model" -> Icon(RbIcons.Cube, null, Modifier.size(20.dp), tint = colors.text)
                else -> Icon(
                    if (playing && !controller.playback.paused) RbIcons.Pause else RbIcons.Play,
                    stringResource(if (playing && !controller.playback.paused) R.string.output_pause else R.string.output_play),
                    Modifier.size(18.dp),
                    tint = colors.onInverse,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                output.name,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Spacer(Modifier.height(4.dp))
            if (playing) {
                LinearProgressIndicator(
                    progress = { controller.playback.progress },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                    color = colors.text,
                    trackColor = colors.border,
                    drawStopIndicator = {},
                    gapSize = 0.dp,
                )
            } else {
                Text(
                    listOf(
                        stringResource(
                            when (output.kind) {
                                "audio" -> R.string.output_audio
                                "video" -> R.string.output_video
                                else -> R.string.output_model
                            },
                        ),
                        if (output.size > 0) Formatter.formatShortFileSize(context, output.size) else null,
                    ).filterNotNull().joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
        IconAction(RbIcons.Download, stringResource(R.string.save), { onSave(output) }, tint = colors.textSecondary)
    }
}
