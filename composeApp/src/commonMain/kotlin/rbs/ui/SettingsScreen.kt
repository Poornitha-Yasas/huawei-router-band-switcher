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
    val input = validateSettingsInput(host, port, poll, state.settings)
    val parsed = input.settings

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
            Field("Router IP", host, { host = it }, Modifier.fillMaxWidth(), KeyboardType.Uri, error = input.hostError)
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Field("ADB port", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), KeyboardType.Number, error = input.portError)
                Field("Refresh", poll, { poll = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), KeyboardType.Number, note = "seconds", error = input.pollError)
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
                "The app opens an ADB connection to the router and sends AT commands to the modem on ${AtScript.PORT}. " +
                    "No router login, and nothing is installed on the router. Polling only reads values; band or mode changes happen only after you confirm.",
            )
            Body(
                "Security: this requires an unauthenticated ADB service on your router. Keep the router on a trusted private network, never forward its ADB port to the internet, and disable ADB when you are not using this app.",
                size = 13.sp,
                color = Palette.Ink3,
            )
        }
    }
}
