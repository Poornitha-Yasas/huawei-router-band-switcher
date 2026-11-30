package rbs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.router.AtScript
import rbs.router.Conn
import rbs.router.RouterRepository
import rbs.router.ThemeMode
import rbs.router.UiState

@Composable
fun SettingsScreen(state: UiState, repo: RouterRepository, platformControls: (@Composable () -> Unit)? = null) {
    var host by remember(state.settings) { mutableStateOf(state.settings.host) }
    var port by remember(state.settings) { mutableStateOf(state.settings.port.toString()) }
    var poll by remember(state.settings) { mutableStateOf(state.settings.pollSec.toString()) }
    val parsed = port.toIntOrNull()?.takeIf { it in 1..65535 }?.let { p ->
        poll.toIntOrNull()?.takeIf { it in 1..60 }?.let { s ->
            host.trim().takeIf { it.isNotEmpty() }?.let { state.settings.copy(host = it, port = p, pollSec = s) }
        }
    }

    Screen(
        bottom = {
            QuietButton("Re-read", repo::refreshConfig, Modifier.weight(1f))
            PrimaryButton("Save", { parsed?.let(repo::updateSettings) }, Modifier.weight(1f), enabled = parsed != null && parsed != state.settings)
        },
    ) {
        Eyebrow(if (state.conn == Conn.Online) "Connected to" else "Not connected")
        Display(state.settings.host, 40.sp)
        Num("ADB port ${state.settings.port} · refresh every ${state.settings.pollSec} s", 12.sp, Modifier.padding(top = 8.dp), color = Palette.Ink2)

        Section("Router connection") {
            Field("Router IP", host, { host = it.trim() }, Modifier.fillMaxWidth(), KeyboardType.Uri)
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Field("ADB port", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), KeyboardType.Number)
                Field("Refresh", poll, { poll = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), KeyboardType.Number, note = "seconds")
            }
        }
        Section("Router", trailing = state.status.model) {
            Rows(
                listOf(
                    "Manufacturer" to "Huawei",
                    "Model" to (state.status.model ?: "--"),
                    "Firmware" to (state.status.firmware ?: "--"),
                    "LTE category" to (state.lteCat?.let { "Cat $it" } ?: "--"),
                ),
            )
        }
        Section("Appearance", trailing = state.settings.theme.label) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { m ->
                    QuietButton(m.label, { repo.setTheme(m) }, Modifier.weight(1f), selected = state.settings.theme == m)
                }
            }
        }
        platformControls?.invoke()
        Section("How it works") {
            Body(
                "The app opens an ADB connection to the router and sends AT commands to the modem on ${AtScript.PORT}. " +
                    "No router login, and nothing is installed on the router. Polling only reads values; band or mode changes happen only after you confirm.",
            )
        }
    }
}
