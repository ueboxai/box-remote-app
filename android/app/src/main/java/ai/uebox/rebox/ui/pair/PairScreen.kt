package ai.uebox.rebox.ui.pair

import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.R
import ai.uebox.rebox.data.PairingLink
import ai.uebox.rebox.net.RemoteError
import ai.uebox.rebox.ui.components.BrandMark
import ai.uebox.rebox.ui.components.ButtonKind
import ai.uebox.rebox.ui.components.RbButton
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.theme.Rb
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun PairScreen(
    incomingLink: String?,
    canGoBack: Boolean,
    onBack: () -> Unit,
    onScan: () -> Unit,
    onPaired: () -> Unit,
) {
    val context = LocalContext.current
    val colors = Rb.colors
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val errInvalid = stringResource(R.string.pair_invalid_link)
    val errNoClip = stringResource(R.string.pair_no_link_in_clipboard)
    val errCode = stringResource(R.string.pair_bad_code)
    val errLocked = stringResource(R.string.pair_locked)
    val errUpdate = stringResource(R.string.pair_update_app)
    val errOffline = stringResource(R.string.pair_unreachable)

    fun submit(raw: String) {
        val link = PairingLink.find(raw)
        if (link == null) {
            error = errInvalid
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                ReboxApp.instance.remote.pair(link)
                onPaired()
            } catch (e: RemoteError) {
                error = when (e.status) {
                    429 -> errLocked
                    426 -> errUpdate
                    else -> errCode
                }
            } catch (e: Exception) {
                error = errOffline
            } finally {
                busy = false
            }
        }
    }

    fun paste() {
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        val value = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (PairingLink.find(value) == null) error = errNoClip else submit(value)
    }

    // 分享过来的、扫到的链接直接连
    LaunchedEffect(incomingLink) {
        if (!incomingLink.isNullOrBlank()) submit(incomingLink)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.page)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        if (canGoBack) {
            IconAction(RbIcons.Back, stringResource(R.string.back), onBack, Modifier.padding(8.dp))
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            BrandMark(56.dp, breathe = busy)
            Spacer(Modifier.height(36.dp))
            Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.displaySmall, color = colors.text)
            Spacer(Modifier.height(40.dp))
            RbButton(
                text = stringResource(R.string.pair_scan),
                icon = RbIcons.Scan,
                loading = busy,
                onClick = onScan,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            )
            Spacer(Modifier.height(12.dp))
            RbButton(
                text = stringResource(R.string.pair_paste),
                icon = RbIcons.Clipboard,
                kind = ButtonKind.Secondary,
                enabled = !busy,
                onClick = ::paste,
                modifier = Modifier.fillMaxWidth(),
            )
            Box(Modifier.height(56.dp), contentAlignment = Alignment.CenterStart) {
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                }
            }
        }
    }
}
