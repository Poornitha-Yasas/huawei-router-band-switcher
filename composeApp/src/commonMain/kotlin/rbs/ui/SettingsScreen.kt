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
    var telnetUser by remember(state.settings) { mutableStateOf(state.settings.telnetUser) }
    var telnetPassword by remember(state.settings) { mutableStateOf(state.settings.telnetPassword) }
    var poll by remember(state.settings) { mutableStateOf(state.settings.pollSec.toString()) }
    var detecting by remember { mutableStateOf(false) }
    var detectMsg by remember { mutableStateOf<String?>(null) }
    var diagCopied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val input = validateSettingsInput(host, port, poll, state.settings, httpPort, mode, username, password, telnetUser, telnetPassword)
    val parsed = input.settings

    Screen(
        bottom = {
            QuietButton("Re-read", repo::refreshConfig, Modifier.weight(1f))
            PrimaryButton("Save", { parsed?.let(repo::updateSettings) }, Modifier.weight(1f), enabled = parsed != null && parsed != state.settings)
        },
    ) {
        Eyebrow(if (state.conn == Conn.Online) "Connected to" else "Not connected")
        Display(state.settings.host, 28.sp)
        val connSubtitle = when (state.settings.mode) {
            ConnectionMode.HUAWEI_ADB -> "ADB port ${state.settings.port}"
            ConnectionMode.TELNET_AT -> "Telnet port ${if (state.settings.port == 5555) 23 else state.settings.port}"
            ConnectionMode.HUAWEI_HTTP, ConnectionMode.ZLT_HTTP, ConnectionMode.HUAWEI_CPE_HTTP, ConnectionMode.ZTE_HTTP -> "${state.settings.mode.label} · port ${state.settings.httpPort}"
            ConnectionMode.AUTO -> "Auto (ADB ${state.settings.port} / Web ${state.settings.httpPort})"
        }
        Num("$connSubtitle · refresh every ${state.settings.pollSec} s", 12.sp, Modifier.padding(top = 8.dp), color = Palette.Ink2)

        Section("Router connection", trailing = state.capabilities.backendLabel.takeIf { it.isNotEmpty() }?.let { if (state.capabilities.isBeta) "$it · Beta" else it }) {
            ChoiceRow(ConnectionMode.entries, { if (it.isBeta) "${it.label} *" else it.label }, { mode == it }, { mode = it }, minWidth = 96.dp)
            Body("* Beta: web logins for Huawei HiLink (B310, B311, B535, B618, H112, H155, E5577), Huawei B2368, ZLT/Tozed (S10, S20, X21), ZTE (MF286, MF289, MC801A, MC888), plus Telnet for Quectel-based CPEs.", size = 12.sp, color = Palette.Ink3)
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
                                    detectMsg = "Found ${found.second.label} at ${found.first}. Tap Save."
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
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (mode == ConnectionMode.AUTO || mode == ConnectionMode.HUAWEI_ADB || mode == ConnectionMode.TELNET_AT) {
                    Field(if (mode == ConnectionMode.TELNET_AT) "Telnet port" else "ADB port", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), KeyboardType.Number, error = input.portError)
                }
                if (mode != ConnectionMode.HUAWEI_ADB && mode != ConnectionMode.TELNET_AT) {
                    Field("Web port", httpPort, { httpPort = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), KeyboardType.Number, error = input.httpPortError)
                }
                Field("Refresh", poll, { poll = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), KeyboardType.Number, note = "s", error = input.pollError)
            }
            if (mode == ConnectionMode.TELNET_AT) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field("Telnet user", telnetUser, { telnetUser = it }, Modifier.weight(1f))
                    Field("Telnet password", telnetPassword, { telnetPassword = it }, Modifier.weight(1f), KeyboardType.Password, note = "optional", visualTransformation = PasswordVisualTransformation())
                }
                Body("Use port 23 unless your router uses another one. If the port box says 5555, the app uses 23.", size = 12.sp, color = Palette.Ink3)
            } else if (mode != ConnectionMode.HUAWEI_ADB) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field("Username", username, { username = it }, Modifier.weight(1f))
                    Field("Password", password, { password = it }, Modifier.weight(1f), KeyboardType.Password, note = "optional", visualTransformation = PasswordVisualTransformation())
                }
                Body("The same login you use on the router's web page. Saved only on this device.", size = 12.sp, color = Palette.Ink3)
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
        TowerLookupSection(state, repo)
        if (state.capabilities.canEnableAccess) AdvancedAccessSection(state, repo)
        Section("Appearance", trailing = state.settings.theme.label) {
            ChoiceRow(ThemeMode.entries, { it.label }, { state.settings.theme == it }, repo::setTheme)
        }
        Section("Display") {
            ListRow("Simple view", trailing = { Toggle(state.settings.simpleView, repo::setSimpleView) })
            Body(
                if (state.settings.simpleView) "Signal shows strength and quality in plain words. Turn off to see every reading."
                else "Signal shows every reading. Turn on for a shorter, plain-words view.",
                size = 13.sp,
                color = Palette.Ink3,
            )
        }
        platformControls?.invoke()
        Section("How it works") {
            Body(
                "Auto tries ADB first, then the router's web page (Huawei, ZTE, ZLT). Reading signal never changes anything. Band, mode and tower changes only happen after you confirm.",
            )
            Body(
                "The app only talks to addresses on your home network. Don't open the router's ADB, Telnet or admin page to the internet.",
                size = 13.sp,
                color = Palette.Ink3,
            )
        }
    }
}

@Composable
private fun TowerLookupSection(state: UiState, repo: RouterRepository) {
    val cell = state.settings.cell
    var key by remember(cell.openCellIdKey) { mutableStateOf(cell.openCellIdKey) }
    var home by remember(cell.homeLat, cell.homeLon) {
        mutableStateOf(if (cell.homeLat != null && cell.homeLon != null) "${cell.homeLat}, ${cell.homeLon}" else "")
    }
    val parsedHome = home.split(',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size == 2 && it[0] in -90.0..90.0 && it[1] in -180.0..180.0 }
    Section("Tower locations", trailing = cell.lookup.label) {
        ChoiceRow(rbs.router.LookupMode.entries, { it.label }, { cell.lookup == it }, { m -> repo.updateCellPrefs { it.copy(lookup = m) } })
        Body(
            when (cell.lookup) {
                rbs.router.LookupMode.OFF -> "Distances are estimated on this device. Nothing is sent anywhere."
                rbs.router.LookupMode.BEACONDB -> "Sends the tower's cell ID (network, area code, cell number) to beaconDB to find where it is. No key needed."
                rbs.router.LookupMode.OPENCELLID -> "Sends the tower's cell ID to OpenCellID. Get a free key at opencellid.org."
            },
            size = 12.sp,
            color = Palette.Ink3,
        )
        if (cell.lookup == rbs.router.LookupMode.OPENCELLID) {
            Field("OpenCellID key", key, { key = it.trim() }, Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation())
        }
        Field("Router location (lat, lon)", home, { home = it }, Modifier.fillMaxWidth(), note = "for real distance", error = if (home.isNotBlank() && parsedHome == null) "Use the form 6.9271, 79.8612" else null)
        Body("Copy it from a maps app: long-press where the router is and copy the numbers.", size = 12.sp, color = Palette.Ink3)
        val changed = key != cell.openCellIdKey || parsedHome?.getOrNull(0) != cell.homeLat || parsedHome?.getOrNull(1) != cell.homeLon
        QuietButton("Save tower settings", {
            repo.updateCellPrefs { it.copy(openCellIdKey = key, homeLat = parsedHome?.get(0), homeLon = parsedHome?.get(1)) }
        }, Modifier.fillMaxWidth(), enabled = changed && (home.isBlank() || parsedHome != null))
    }
}

@Composable
private fun AdvancedAccessSection(state: UiState, repo: RouterRepository) {
    var agreed by remember { mutableStateOf(false) }
    Section("Advanced access", trailing = "Beta") {
        Body(
            "Turns on ADB or Telnet inside the router so the app can lock towers and see neighbour cells directly. It uses debug switches in the router's firmware.",
            size = 13.sp,
        )
        Notice(
            "Only do this on a router you own. It may void the warranty. In rare cases the router needs a restart or factory reset to recover. While it's on, anyone on your Wi-Fi can reach ADB/Telnet.",
            ok = false,
        )
        ListRow("I own this router and accept the risk", rule = false, trailing = { Toggle(agreed, { agreed = it }) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Turn on", repo::enableAccess, Modifier.weight(1f), enabled = agreed && state.busy == null && state.conn == Conn.Online)
            QuietButton("Turn off", repo::disableAccess, Modifier.weight(1f), enabled = state.busy == null && state.conn == Conn.Online)
        }
        state.access?.let { Body(it, size = 12.sp, color = Palette.Ink2) }
    }
}
