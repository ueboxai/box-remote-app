package ai.uebox.rebox.ui.components

import ai.uebox.rebox.R
import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.core.UpdateState
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** 下载完自动拉起安装；没给安装权限时去设置页，回来点「安装」 */
@Composable
fun InstallWhenReady() {
    val updater = ReboxApp.instance.updater
    val state by updater.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val ready = state as? UpdateState.Ready
    LaunchedEffect(ready?.apk) {
        if (ready != null) updater.installOnce(context)
    }
}

/** 对话列表顶上的新版提示。关掉后这个版本不再提示 */
@Composable
fun UpdateBanner(modifier: Modifier = Modifier) {
    val updater = ReboxApp.instance.updater
    val state by updater.state.collectAsStateWithLifecycle()
    val dismissed by updater.dismissed.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = Rb.colors

    val (label, action, onAction) = when (val s = state) {
        is UpdateState.Available ->
            if (s.version == dismissed) return
            else Triple(stringResource(R.string.update_available, s.version), stringResource(R.string.update_action)) { updater.download() }
        is UpdateState.Downloading ->
            Triple(stringResource(R.string.update_downloading, (s.progress * 100).toInt()), null, {})
        is UpdateState.DownloadFailed ->
            Triple(stringResource(R.string.update_download_failed), stringResource(R.string.update_retry)) { updater.download() }
        is UpdateState.Ready ->
            Triple(stringResource(R.string.update_ready, s.version), stringResource(R.string.update_install)) { updater.install(context); Unit }
        else -> return
    }
    Row(
        modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.text,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 12.dp),
        )
        if (action != null) {
            TextButton(onClick = onAction) {
                Text(action, style = MaterialTheme.typography.labelLarge, color = colors.text)
            }
        }
        val available = state as? UpdateState.Available
        if (available != null) {
            IconAction(RbIcons.Close, stringResource(R.string.close), { updater.dismiss(available.version) })
        }
    }
}

/** 设置页底部：版本号 + 检查 / 更新 / 安装 */
@Composable
fun UpdateRow(version: String, modifier: Modifier = Modifier) {
    val updater = ReboxApp.instance.updater
    val state by updater.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = Rb.colors

    val (status, action, onAction) = when (val s = state) {
        UpdateState.Idle -> Triple(null, stringResource(R.string.update_check)) { updater.check() }
        UpdateState.Checking -> Triple(stringResource(R.string.update_checking), null, {})
        UpdateState.Latest -> Triple(stringResource(R.string.update_latest), stringResource(R.string.update_check)) { updater.check() }
        UpdateState.CheckFailed -> Triple(stringResource(R.string.update_check_failed), stringResource(R.string.update_retry)) { updater.check() }
        is UpdateState.Available -> Triple(null, stringResource(R.string.update_to, s.version)) { updater.download() }
        is UpdateState.Downloading -> Triple(stringResource(R.string.update_downloading, (s.progress * 100).toInt()), null, {})
        is UpdateState.DownloadFailed -> Triple(stringResource(R.string.update_download_failed), stringResource(R.string.update_retry)) { updater.download() }
        is UpdateState.Ready -> Triple(null, stringResource(R.string.update_install)) { updater.install(context); Unit }
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            listOfNotNull("Rebox $version", status).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            TextButton(onClick = onAction) {
                Text(action, style = MaterialTheme.typography.labelLarge, color = colors.text)
            }
        }
    }
}
