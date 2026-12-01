package ai.uebox.rebox.ui.settings

import ai.uebox.rebox.BuildConfig
import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.R
import ai.uebox.rebox.data.Host
import ai.uebox.rebox.ui.components.ButtonKind
import ai.uebox.rebox.ui.components.RbButton
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onBack: () -> Unit, onAddHost: () -> Unit) {
    val app = ReboxApp.instance
    val colors = Rb.colors
    val scope = rememberCoroutineScope()
    val hosts by app.store.hosts.collectAsStateWithLifecycle(emptyList())
    val active by app.remote.host.collectAsStateWithLifecycle()
    val background by app.store.backgroundAlerts.collectAsStateWithLifecycle(true)
    var forgetting by remember { mutableStateOf<Host?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.page)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(RbIcons.Back, stringResource(R.string.back), onBack)
        }
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.displaySmall, color = colors.text)
            Spacer(Modifier.height(28.dp))

            Section(stringResource(R.string.settings_hosts)) {
                hosts.forEach { host ->
                    HostRow(
                        host = host,
                        active = host.id == active?.id,
                        onSelect = { app.remote.switchHost(host.id) },
                        onForget = { forgetting = host },
                    )
                }
                RbButton(
                    stringResource(R.string.settings_add_host),
                    onClick = onAddHost,
                    icon = RbIcons.Plus,
                    kind = ButtonKind.Secondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }

            Spacer(Modifier.height(28.dp))
            Section(stringResource(R.string.settings_alerts)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.surface)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.settings_background_alerts),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.text,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = background,
                        onCheckedChange = { scope.launch { app.store.setBackgroundAlerts(it) } },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = colors.inverse,
                            checkedThumbColor = colors.onInverse,
                            uncheckedTrackColor = colors.raised,
                            uncheckedThumbColor = colors.textMuted,
                            uncheckedBorderColor = colors.border,
                        ),
                    )
                }
            }

            Spacer(Modifier.height(40.dp))
            Text(
                "Rebox ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    forgetting?.let { host ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            containerColor = colors.surface,
            title = { Text(stringResource(R.string.forget_title, host.name), color = colors.text) },
            confirmButton = {
                TextButton(onClick = {
                    app.remote.forget(host.id)
                    forgetting = null
                }) { Text(stringResource(R.string.forget), color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { forgetting = null }) { Text(stringResource(R.string.cancel), color = colors.textSecondary) }
            },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = Rb.colors.textMuted,
        modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun HostRow(host: Host, active: Boolean, onSelect: () -> Unit, onForget: () -> Unit) {
    val colors = Rb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .pressable(onClick = onSelect)
            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (host.viaRelay) RbIcons.Cloud else RbIcons.Desktop, null, Modifier.size(22.dp), tint = colors.textSecondary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(host.name, style = MaterialTheme.typography.titleMedium, color = colors.text)
            Text(
                listOfNotNull(
                    host.product,
                    stringResource(if (host.viaRelay) R.string.host_relay else R.string.host_lan),
                    stringResource(if (host.canOperate) R.string.scope_operate else R.string.scope_read),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        }
        if (active) Icon(RbIcons.Check, null, Modifier.size(20.dp), tint = colors.success)
        IconAction(RbIcons.Trash, stringResource(R.string.forget), onForget)
    }
}
