package rbs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import rbs.router.Conn
import rbs.router.ConnectionMode
import rbs.router.RouterRepository
import rbs.router.ThemeMode
import rbs.router.UiState

@Composable
fun SettingsScreen(state: UiState, repo: RouterRepository, platformControls: (@Composable () -> Unit)? = null) {
    var host by remember(state.settings) { mutableStateOf(state.settings.host) }
    var port by remember(state.settings) { mutableStateOf(state.settings.port.toString()) }
    var httpPort by remember(state.settings) { mutableStateOf(state.settings.httpPort.toString()) }
    var mode by remember(state.settings) { mutableStateOf(state.settings.mode) }
    var username by remember(state.settings) { mutableStateOf(state.settings.username) }
    var password by remember(state.settings) { mutableStateOf(state.settings.password) }
    var poll by remember(state.settings) { mutableStateOf(state.settings.pollSec.toString()) }
    var detecting by remember { mutableStateOf(false) }
    var detectMsg by remember { mutableStateOf<String?>(null) }
    var diagCopied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val input = validateSettingsInput(host, port, poll, state.settings, httpPort, mode, username, password)
    val parsed = input.settings

    Screen(
        bottom = {
            QuietButton("Re-read", repo::refreshConfig, Modifier.weight(1f))
            PrimaryButton("Save", { parsed?.let(repo::updateSettings) }, Modifier.weight(1f), enabled = parsed != null && parsed != state.settings)
        },
    ) {
        Eyebrow(if (state.conn == Conn.Online) "Connected to" else "Not connected")
        Display(state.settings.host, 40.sp)
        val connSubtitle = when (state.settings.mode) {
            ConnectionMode.HUAWEI_ADB -> "ADB port ${state.settings.port}"
            ConnectionMode.HUAWEI_HTTP, ConnectionMode.ZLT_HTTP -> "${state.settings.mode.label} · port ${state.settings.httpPort}"
            ConnectionMode.AUTO -> "Auto (ADB ${state.settings.port} / Web ${state.settings.httpPort})"
        }
        Num("$connSubtitle · refresh every ${state.settings.pollSec} s", 12.sp, Modifier.padding(top = 8.dp), color = Palette.Ink2)

        Section("Router connection", trailing = state.capabilities.backendLabel.takeIf { it.isNotEmpty() }?.let { if (state.capabilities.isBeta) "$it · Beta" else it }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConnectionMode.entries.forEach { m ->
                    val label = if (m.isBeta) "${m.label} *" else m.label
                    QuietButton(label, { mode = m }, Modifier.weight(1f), selected = mode == m, compact = true)
                }
            }
            Body("* Beta experiments: Web HTTP backends (Huawei 4G/5G E6888, ZLT S10/S12/S50) and non-standard ADB fallbacks.", size = 12.sp, color = Palette.Ink3)
            Field("Router IP", host, { host = it }, Modifier.fillMaxWidth(), KeyboardType.Uri, error = input.hostError)
            if (repo.canDetectRouter) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuietButton(
                        if (detecting) "Scanning LAN…" else "Detect router",
                        {
                            detecting = true
                            detectMsg = null
                            scope.launch {
                                val found = repo.detectRouter()
                                detecting = false
                                if (found != null) {
                                    host = found.first
                                    mode = found.second
                                    detectMsg = "Found ${found.second.label} at ${found.first} — tap Save"
                                } else {
                                    detectMsg = "No ADB or Huawei/ZLT web router found on common LAN IPs"
                                }
                            }
                        },
                        Modifier.fillMaxWidth(),
                        enabled = !detecting,
                    )
                }
                detectMsg?.let { Body(it, size = 12.sp, color = Palette.Ink2) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                if (mode == ConnectionMode.AUTO || mode == ConnectionMode.HUAWEI_ADB) {
                    Field("ADB port", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), KeyboardType.Number, error = input.portError)
                }
                if (mode != ConnectionMode.HUAWEI_ADB) {
                    Field("Web port", httpPort, { httpPort = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), KeyboardType.Number, error = input.httpPortError)
                }
                Field("Refresh", poll, { poll = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), KeyboardType.Number, note = "seconds", error = input.pollError)
            }
            if (mode != ConnectionMode.HUAWEI_ADB) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Field("Username", username, { username = it }, Modifier.weight(1f))
                    Field("Password", password, { password = it }, Modifier.weight(1f), KeyboardType.Password, note = "optional", visualTransformation = PasswordVisualTransformation())
                }
                Body("Web login is used for non-ADB Huawei HiLink and ZLT S10/S12/S50 routers. Stored locally on this device.", size = 12.sp, color = Palette.Ink3)
            }
        }
        Section("Router", trailing = state.status.model) {
            Rows(
                listOf(
                    "Backend" to (state.capabilities.backendLabel.ifEmpty { "--" } + if (state.capabilities.isBeta) " (Beta)" else ""),
                    "Model" to (state.status.model ?: "--"),
                    "Firmware" to (state.status.firmware ?: "--"),
                    "LTE category" to (state.lteCat?.let { "Cat $it" } ?: "--"),
                ),
            )
            QuietButton(
                if (diagCopied) "Diagnostics copied" else "Copy diagnostics",
                {
                    clipboard.setText(AnnotatedString(repo.diagnostics()))
                    diagCopied = true
                },
                Modifier.fillMaxWidth(),
            )
        }
        Section("Appearance", trailing = state.settings.theme.label) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { m ->
                    QuietButton(m.label, { repo.setTheme(m) }, Modifier.weight(1f), selected = state.settings.theme == m)
                }
            }
        }
        Section("Display") {
            ListRow("Simple view", trailing = { Toggle(state.settings.simpleView, repo::setSimpleView) })
            Body(
                if (state.settings.simpleView) "Shows signal strength and connection quality in plain language. Turn this off to see every technical reading."
                else "Shows every available technical reading. Turn on Simple view for a shorter, plain-language Signal screen.",
                size = 13.sp,
                color = Palette.Ink3,
            )
        }
        platformControls?.invoke()
        Section("How it works") {
            Body(
                "In Auto mode the app checks ADB (AT commands over the router's modem port) first, then falls back to the router's local Web API (Huawei HiLink XML or ZLT/Tozed S10/S12/S50). " +
                    "Polling only reads values; band or mode changes happen only after you confirm.",
            )
            Body(
                "Security: all connections stay on your local private network. Keep ADB or admin web access restricted to trusted LAN devices and never forward router management ports to the internet.",
                size = 13.sp,
                color = Palette.Ink3,
            )
        }
    }
}
