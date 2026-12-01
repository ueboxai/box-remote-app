package ai.uebox.rebox.ui.pair

import ai.uebox.rebox.R
import ai.uebox.rebox.data.PairingLink
import ai.uebox.rebox.ui.components.RbButton
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.IconAction
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import android.view.MotionEvent

/** 扫电脑上的配对二维码。认出配对链接就回调，认不出的码不理 */
@Composable
fun ScanScreen(onBack: () -> Unit, onLink: (String) -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        denied = !it
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (granted) {
            CameraPreview(onLink)
            Viewfinder()
        } else if (denied) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(stringResource(R.string.scan_need_camera), style = MaterialTheme.typography.titleMedium, color = Color.White)
                RbButton(
                    stringResource(R.string.scan_open_settings),
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                        )
                    },
                )
            }
        }
        Row(Modifier.statusBarsPadding().padding(6.dp)) {
            IconAction(RbIcons.Close, stringResource(R.string.back), onBack, tint = Color.White)
        }
    }
}

@Composable
private fun CameraPreview(onLink: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val callback by rememberUpdatedState(onLink)
    val executor = remember { Executors.newSingleThreadExecutor() }
    var handled by remember { mutableStateOf(false) }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }

    DisposableEffect(lifecycle) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            // 默认只给 640×480：电脑屏幕上一个密一点的码落到画面里每格不到 3 像素，解不出来
            val resolution = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(android.util.Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                )
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolution)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            val reader = MultiFormatReader().apply {
                setHints(
                    mapOf(
                        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                        DecodeHintType.TRY_HARDER to true,
                        DecodeHintType.CHARACTER_SET to "UTF-8",
                    ),
                )
            }
            var frame = 0
            analysis.setAnalyzer(executor) { image ->
                val text = decode(reader, image, frame++)
                image.close()
                if (text != null && !handled && PairingLink.find(text) != null) {
                    handled = true
                    previewView.post {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        callback(text)
                    }
                }
            }
            provider.unbindAll()
            val camera = provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            // 点哪对焦哪；对着屏幕时自动对焦常常对不上
            @Suppress("ClickableViewAccessibility")
            previewView.setOnTouchListener { view, event ->
                if (event.action == MotionEvent.ACTION_UP) {
                    val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                    camera.cameraControl.startFocusAndMetering(
                        FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                            .setAutoCancelDuration(4, TimeUnit.SECONDS)
                            .build(),
                    )
                    view.performClick()
                }
                true
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            runCatching { future.get().unbindAll() }
            executor.shutdown()
        }
    }
    AndroidView({ previewView }, Modifier.fillMaxSize())
}

/**
 * 只取亮度平面去解，二维码不需要颜色。一帧里换几种办法试：
 * 先用局部阈值（光照不匀时稳），不行换全局阈值（屏幕摩尔纹、反光时常常更好），
 * 隔帧再试一次反色（深色底浅色块的码）。
 */
private fun decode(reader: MultiFormatReader, image: ImageProxy, frame: Int): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
    return decodeLuminance(reader, data, plane.rowStride, image.width, image.height, frame)
}

internal fun decodeLuminance(reader: MultiFormatReader, data: ByteArray, rowStride: Int, width: Int, height: Int, frame: Int): String? {
    val source = PlanarYUVLuminanceSource(data, rowStride, height, 0, 0, width, height, false)
    val attempts = buildList<() -> BinaryBitmap> {
        add { BinaryBitmap(HybridBinarizer(source)) }
        add { BinaryBitmap(GlobalHistogramBinarizer(source)) }
        if (frame % 2 == 1) add { BinaryBitmap(HybridBinarizer(source.invert())) }
    }
    for (attempt in attempts) {
        try {
            return reader.decodeWithState(attempt()).text
        } catch (_: Exception) {
            // 换下一种
        } finally {
            reader.reset()
        }
    }
    return null
}

/** 取景框：四周压暗，中间留一个圆角方框，四角是 Rebox 那样的粗线，框里一条扫描线上下走 */
@Composable
private fun Viewfinder() {
    val sweep = rememberInfiniteTransition(label = "scan").animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "line",
    )
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val side = size.minDimension * 0.68f
        val left = (size.width - side) / 2
        val top = (size.height - side) / 2.2f
        val radius = CornerRadius(side * 0.08f)
        drawRect(Color.Black.copy(alpha = 0.55f))
        drawRoundRect(Color.Transparent, Offset(left, top), Size(side, side), radius, blendMode = BlendMode.Clear)

        val stroke = 5.dp.toPx()
        val arm = side * 0.16f
        val r = radius.x
        val corners = listOf(
            Triple(left, top, 0f), Triple(left + side, top, 90f),
            Triple(left + side, top + side, 180f), Triple(left, top + side, 270f),
        )
        corners.forEach { (x, y, angle) ->
            val path = androidx.compose.ui.graphics.Path().apply {
                when (angle) {
                    0f -> { moveTo(x, y + arm); lineTo(x, y + r); quadraticTo(x, y, x + r, y); lineTo(x + arm, y) }
                    90f -> { moveTo(x - arm, y); lineTo(x - r, y); quadraticTo(x, y, x, y + r); lineTo(x, y + arm) }
                    180f -> { moveTo(x, y - arm); lineTo(x, y - r); quadraticTo(x, y, x - r, y); lineTo(x - arm, y) }
                    else -> { moveTo(x + arm, y); lineTo(x + r, y); quadraticTo(x, y, x, y - r); lineTo(x, y - arm) }
                }
            }
            drawPath(path, Color.White, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        val lineY = top + side * sweep.value
        drawLine(
            Color.White.copy(alpha = 0.7f),
            Offset(left + side * 0.1f, lineY),
            Offset(left + side * 0.9f, lineY),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}
