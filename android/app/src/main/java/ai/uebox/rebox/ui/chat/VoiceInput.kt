package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.R
import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

class VoiceInput(val listening: Boolean, val toggle: () -> Unit, val cancel: () -> Unit)

/**
 * 输入框里的语音输入：用手机自带的语音识别服务，边说边把字接在 [text] 后面。
 * 手机没有识别服务时返回 null。
 */
@Composable
fun rememberVoiceInput(text: String, onText: (String) -> Unit, onError: (String) -> Unit): VoiceInput? {
    val context = LocalContext.current
    val available = remember { SpeechRecognizer.isRecognitionAvailable(context) }
    if (!available) return null

    val currentText by rememberUpdatedState(text)
    val currentOnText by rememberUpdatedState(onText)
    val currentOnError by rememberUpdatedState(onError)
    var listening by remember { mutableStateOf(false) }
    val holder = remember { arrayOfNulls<SpeechRecognizer>(1) }
    DisposableEffect(Unit) { onDispose { holder[0]?.destroy() } }

    fun start() {
        val recognizer = holder[0] ?: SpeechRecognizer.createSpeechRecognizer(context).also { holder[0] = it }
        recognizer.setRecognitionListener(object : RecognitionListener {
            val dictation = Dictation(currentText)

            fun show(results: Bundle?) {
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!heard.isNullOrBlank()) currentOnText(dictation.heard(currentText, heard))
            }

            override fun onPartialResults(partialResults: Bundle?) = show(partialResults)
            override fun onResults(results: Bundle?) {
                show(results)
                listening = false
            }

            override fun onError(error: Int) {
                listening = false
                if (error !in QUIET_ERRORS) currentOnError(context.getString(R.string.voice_failed, error))
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        listening = true
        recognizer.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName),
        )
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start()
    }

    return VoiceInput(
        listening = listening,
        toggle = {
            val engine = if (listening) null else engineWithoutMic(context)
            when {
                // 停下来等最后的结果，结果到了照样填进去
                listening -> {
                    listening = false
                    holder[0]?.stopListening()
                }
                // 识别服务自己没有麦克风权限时什么都听不到（小米的「系统语音引擎」默认就是关的），带用户去开
                engine != null -> {
                    val pm = context.packageManager
                    val name = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(engine, 0)).toString() }.getOrDefault(engine)
                    Toast.makeText(context, context.getString(R.string.voice_needs_mic, name), Toast.LENGTH_LONG).show()
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", engine, null)))
                    }
                }
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> start()
                else -> permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        cancel = {
            listening = false
            holder[0]?.cancel()
        },
    )
}

// 没听到、没说话、主动停掉，都不算出错
private val QUIET_ERRORS = setOf(
    SpeechRecognizer.ERROR_CLIENT,
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
    SpeechRecognizer.ERROR_NO_MATCH,
)

/**
 * 一次听写。识别结果是越来越长的整句，每来一次就把框里的字整段换一遍：开始时框里的字 + 这句话。
 * 说话这会儿用户手改了框里的字，就以他改完的为准、把后面新说的接上去，不拿开始时的那份盖回去。
 */
internal class Dictation(private var base: String) {
    /** 最近填进框里的几份。界面晚一帧才把新字传回来，传回来的是这几份之一就不算手改 */
    private val written = ArrayDeque(listOf(base))

    /** 这句话里已经留在 [base] 里的那一截 */
    private var kept = ""
    private var last = ""

    /** [current] 是框里现在的字，[heard] 是这句话到目前为止的识别结果；回要填进框里的字 */
    fun heard(current: String, heard: String): String {
        if (current !in written) {
            base = current
            kept = last
            written.clear()
        }
        last = heard
        // 引擎边听边改前面的字（同音字、标点），新结果不一定还以原来那截开头：对不上就按长度截，
        // 不然整句会被当成新说的再接一遍
        val fresh = (if (heard.startsWith(kept)) heard.removePrefix(kept) else heard.drop(kept.length)).trimStart()
        val next = if (fresh.isEmpty()) base else join(base, fresh)
        written.addLast(next)
        while (written.size > 4) written.removeFirst()
        return next
    }
}

/** 两段英文之间补一个空格，中文直接接上。 */
private fun join(base: String, heard: String): String {
    val last = base.lastOrNull() ?: return heard
    val gap = !last.isWhitespace() && last.code < 128 && heard.first().code < 128
    return if (gap) "$base $heard" else base + heard
}

/** 手机当前用的识别服务声明了麦克风权限却没拿到时，返回它的包名。 */
private fun engineWithoutMic(context: Context): String? {
    val pm = context.packageManager
    val engine = runCatching { Settings.Secure.getString(context.contentResolver, "voice_recognition_service") }.getOrNull()
        ?.let(ComponentName::unflattenFromString)?.packageName
        ?: pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).firstOrNull()?.serviceInfo?.packageName
        ?: return null
    val mic = Manifest.permission.RECORD_AUDIO
    val off = runCatching {
        pm.getPackageInfo(engine, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(mic) == true &&
            pm.checkPermission(mic, engine) != PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
    return engine.takeIf { off }
}
