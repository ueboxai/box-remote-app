package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.R
import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.data.MediaRef
import ai.uebox.rebox.ui.components.BrandMark
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
private fun rememberImage(chatId: String, media: MediaRef, full: Boolean): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, chatId, media.id, full) {
        value = ReboxApp.instance.remote.image(chatId, media.id, full)
    }
    return image
}

/** 消息里工具产出的图：一排缩略图，点开全屏看 */
@Composable
fun MediaStrip(chatId: String, media: List<MediaRef>, modifier: Modifier = Modifier) {
    var viewing by remember { mutableStateOf<Int?>(null) }
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(media, key = { _, item -> item.id }) { index, item ->
            Thumbnail(chatId, item, single = media.size == 1) { viewing = index }
        }
    }
    viewing?.let { start -> ImageViewer(chatId, media, start) { viewing = null } }
}

@Composable
private fun Thumbnail(chatId: String, media: MediaRef, single: Boolean, onClick: () -> Unit) {
    val colors = Rb.colors
    val image = rememberImage(chatId, media, full = false)
    val shape = RoundedCornerShape(14.dp)
    // 只有一张时给大一点：多半是生图的成品
    val width = if (single) 240.dp else 132.dp
    val height = if (single) 180.dp else 132.dp
    Box(
        Modifier
            .size(width, height)
            .clip(shape)
            .background(colors.raised)
            .pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(image != null, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "thumb") { ready ->
            if (ready && image != null) {
                Image(
                    image,
                    stringResource(R.string.image),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                BrandMark(20.dp, breathe = true)
            }
        }
    }
}

