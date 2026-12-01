package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.R
import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.core.MediaSaver
import ai.uebox.rebox.core.saveNeedsPermission
import ai.uebox.rebox.data.MediaRef
import ai.uebox.rebox.net.RemoteError
import ai.uebox.rebox.ui.components.BrandMark
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.components.RbIcons
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/** 存到公共目录前要不要先拿存储权限（Android 9 及以下）。拿到了再接着做 */
@Composable
fun rememberStorageGate(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pending?.invoke()
        pending = null
    }
    return { action ->
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        if (!saveNeedsPermission || granted) {
            action()
        } else {
            pending = action
            ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
}

@Composable
private fun rememberViewerImage(chatId: String, media: MediaRef, full: Boolean): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, chatId, media.id, full) {
        value = ReboxApp.instance.remote.image(chatId, media.id, full)
    }
    return image
}

/**
 * 全屏看图：左右滑切换；双指缩放，双击在点的位置放大；往下拖关掉；点一下收起 / 显示顶栏。
 * 顶栏能把原图存进相册、分享出去。
 */
@Composable
fun ImageViewer(chatId: String, media: List<MediaRef>, start: Int, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = start) { media.size }
    var chrome by remember { mutableStateOf(true) }
    var drag by remember { mutableFloatStateOf(0f) }
    var zoomed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val gate = rememberStorageGate()
    val texts = mapOf(
        "saved" to stringResource(R.string.saved_photo),
        "failed" to stringResource(R.string.save_failed),
        "plan" to stringResource(R.string.save_plan_required),
    )

    /** 下好当前这张的原图再做 [action] */
    fun withOriginal(action: suspend (File) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val file = ReboxApp.instance.remote.downloadImage(chatId, media[pager.currentPage].id, File(context.cacheDir, "outputs"))
                action(file)
            } catch (error: Exception) {
                message = texts[if ((error as? RemoteError)?.status == 402) "plan" else "failed"]
            } finally {
                busy = false
            }
        }
    }
    val save = {
        gate {
            withOriginal { file ->
                withContext(Dispatchers.IO) { MediaSaver.save(context, file, file.name) }
                message = texts["saved"]
            }
        }
    }
    val share = {
        withOriginal { file ->
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            val intent = Intent(Intent.ACTION_SEND)
                .setType("image/*")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(Intent.createChooser(intent, null))
            } catch (_: ActivityNotFoundException) {
                message = texts["failed"]
            }
        }
    }
    LaunchedEffect(message) {
        if (message != null) {
            delay(2400)
            message = null
        }
    }

    // 往下拖时背景跟着变淡
    val fade = 1f - (abs(drag) / 1400f).coerceIn(0f, 0.75f)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = fade)),
        ) {
            HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, userScrollEnabled = !zoomed) { page ->
                ZoomableImage(
                    chatId = chatId,
                    media = media[page],
                    onTap = { chrome = !chrome },
                    onZoomed = { if (page == pager.currentPage) zoomed = it },
                    onDrag = { drag = it },
                    onDismiss = onClose,
                )
            }
            AnimatedVisibility(
                visible = chrome && drag == 0f,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(RbIcons.Close, stringResource(R.string.close), onClose, tint = Color.White)
                    // 页码放正中：左右按钮数不一样，用两边等宽的占位会偏
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (media.size > 1) {
                            Text(
                                "${pager.currentPage + 1} / ${media.size}",
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                modifier = Modifier.padding(start = 44.dp),
                            )
                        }
                    }
                    IconAction(RbIcons.Share, stringResource(R.string.share), share, tint = Color.White)
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        } else {
                            IconAction(RbIcons.Download, stringResource(R.string.save), save, tint = Color.White)
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = message != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(24.dp),
            ) {
                Text(
                    message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Black,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

private const val MAX_SCALE = 5f
private const val DOUBLE_TAP_SCALE = 2.5f
private const val DISMISS_DISTANCE = 220f

@Composable
private fun ZoomableImage(
    chatId: String,
    media: MediaRef,
    onTap: () -> Unit,
    onZoomed: (Boolean) -> Unit,
    onDrag: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    // 先显示缩略图，大图到了再换上
    val thumb = rememberViewerImage(chatId, media, full = false)
    val full = rememberViewerImage(chatId, media, full = true)
    val scope = rememberCoroutineScope()
    val scale = remember { Animatable(1f) }
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val drag = remember { Animatable(0f) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val isZoomed = scale.value > 1.01f
    LaunchedEffect(isZoomed) { onZoomed(isZoomed) }
    LaunchedEffect(drag.value) { onDrag(drag.value) }

    /** 放大后能拖的范围：图边不离开屏幕 */
    fun clamp(value: Offset, s: Float): Offset {
        val maxX = size.width * (s - 1) / 2
        val maxY = size.height * (s - 1) / 2
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(media.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tap ->
                        scope.launch {
                            if (scale.value > 1.01f) {
                                launch { scale.animateTo(1f) }
                                offset.animateTo(Offset.Zero)
                            } else {
                                // 以点的位置为中心放大
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val target = clamp((center - tap) * (DOUBLE_TAP_SCALE - 1), DOUBLE_TAP_SCALE)
                                launch { scale.animateTo(DOUBLE_TAP_SCALE) }
                                offset.animateTo(target)
                            }
                        }
                    },
                )
            }
            .pointerInput(media.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var total = Offset.Zero
                    var dismissing = false
                    var decided = false
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (fingers >= 2 || scale.value > 1.01f) {
                            // 缩放、放大后平移：自己处理，翻页让位
                            val next = (scale.value * zoom).coerceIn(1f, MAX_SCALE)
                            val moved = clamp(offset.value + pan, next)
                            scope.launch {
                                scale.snapTo(next)
                                offset.snapTo(moved)
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (fingers == 1) {
                            total += pan
                            if (!decided && total.getDistance() > viewConfiguration.touchSlop) {
                                decided = true
                                dismissing = abs(total.y) > abs(total.x) * 1.4f
                            }
                            if (dismissing) {
                                scope.launch { drag.snapTo(drag.value + pan.y) }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (dismissing) {
                        if (abs(drag.value) > DISMISS_DISTANCE) onDismiss() else scope.launch { drag.animateTo(0f) }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val image = full ?: thumb
        if (image != null) {
            // 拖着关的时候图也跟着缩一点
            val shrink = 1f - (abs(drag.value) / 2400f).coerceIn(0f, 0.2f)
            Image(
                image,
                stringResource(R.string.image),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale.value * shrink
                        scaleY = scale.value * shrink
                        translationX = offset.value.x
                        translationY = offset.value.y + drag.value
                    },
            )
        } else {
            BrandMark(28.dp, breathe = true)
        }
    }
}
