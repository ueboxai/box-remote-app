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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun PairScreen(
    incomingLink: String?,
    canGoBack: Boolean,
    onBack: () -> Unit,
    onPaired: () -> Unit,
) {
    val context = LocalContext.current
    val colors = Rb.colors
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(incomingLink.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var clipboard by remember { mutableStateOf<PairingLink?>(null) }

    val errInvalid = stringResource(R.string.pair_invalid_link)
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

    LaunchedEffect(Unit) {
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        val value = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        clipboard = PairingLink.find(value)?.takeIf { text.isBlank() }
        if (!incomingLink.isNullOrBlank() && PairingLink.find(incomingLink) != null) submit(incomingLink)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.page)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        if (canGoBack) {
            IconAction(RbIcons.Back, stringResource(R.string.back), onBack, Modifier.padding(8.dp))
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Spacer(Modifier.height(48.dp))
            BrandMark(56.dp, breathe = busy)
            Spacer(Modifier.height(36.dp))
            Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.displaySmall, color = colors.text)
            Spacer(Modifier.height(32.dp))

            AnimatedVisibility(
                visible = clipboard != null && text.isBlank(),
                enter = fadeIn() + slideInVertically { -it / 3 },
                exit = fadeOut(),
            ) {
                RbButton(
                    text = stringResource(R.string.pair_from_clipboard),
                    icon = RbIcons.Clipboard,
                    kind = ButtonKind.Secondary,
                    onClick = {
                        val link = clipboard ?: return@RbButton
                        val raw = buildString {
                            append(link.baseUrl)
                            if (link.relayHostId != null) {
                                append("/relay/h/${link.relayHostId}/#k=${link.relayKey}&code=${link.code}")
                            } else {
                                append("/?code=${link.code}")
                            }
                        }
                        text = raw
                        submit(raw)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                )
            }

            val shape = RoundedCornerShape(16.dp)
            BasicTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                },
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
                cursorBrush = SolidColor(colors.text),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                minLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface, shape)
                    .border(1.dp, if (error != null) colors.danger else colors.border, shape)
                    .padding(16.dp),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) {
                            Text(
                                "http://192.168.1.5:17880/?code=ABCD2345",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMuted,
                            )
                        }
                        inner()
                    }
                },
            )

            Box(Modifier.height(36.dp), contentAlignment = Alignment.CenterStart) {
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                }
            }

            RbButton(
                text = stringResource(R.string.pair_connect),
                icon = RbIcons.Link,
                loading = busy,
                enabled = text.isNotBlank(),
                onClick = { submit(text) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(48.dp))
        }
    }
}
