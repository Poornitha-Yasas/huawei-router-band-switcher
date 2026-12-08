package rbs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.model.LteBands
import rbs.model.NrBands
import rbs.model.Rat
import rbs.model.SeenCell
import rbs.router.Busy
import rbs.router.CellFinder
import rbs.router.Conn
import rbs.router.RouterRepository
import rbs.router.UiState

enum class TowerSort(val label: String) { BEST("Best"), NEAREST("Nearest"), BAND("Band") }

fun bandText(c: SeenCell): String {
    val b = c.band ?: return "Channel ${c.arfcn}"
    val info = if (c.rat == Rat.NR) NrBands.of(b) else LteBands.of(b)
    val name = if (c.rat == Rat.NR) "n$b" else "B$b"
    return name + info.label.takeIf { it.isNotEmpty() }?.let { " · $it MHz" }.orEmpty()
}

fun towerName(c: SeenCell): String = c.enb?.let { e -> "Tower $e" + (c.sector?.let { "/$it" } ?: "") } ?: "PCI ${c.pci}"

fun ago(now: Long, then: Long): String {
    val s = ((now - then) / 1000).coerceAtLeast(0)
    return when {
        s < 10 -> "just now"
        s < 60 -> "${s}s ago"
        s < 3600 -> "${s / 60} min ago"
        else -> "${s / 3600} h ago"
    }
}

@Composable
fun TowersScreen(state: UiState, repo: RouterRepository) {
    var sort by remember { mutableStateOf(TowerSort.BEST) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var confirmLock by remember { mutableStateOf<SeenCell?>(null) }
    var confirmScan by remember { mutableStateOf(false) }
    var confirmSweep by remember { mutableStateOf(false) }
    val caps = state.capabilities
    val online = state.conn == Conn.Online
    val idle = state.busy == null && online
    val best = remember(state.cells) { CellFinder.best(state.cells) }
    val sorted = remember(state.cells, sort, state.settings.cell.towers) {
        when (sort) {
            TowerSort.BEST -> state.cells.sortedByDescending { CellFinder.score(it) }
            TowerSort.NEAREST -> state.cells.sortedBy { repo.distanceTo(it)?.meters ?: Double.MAX_VALUE }
            TowerSort.BAND -> state.cells.sortedWith(compareBy({ it.rat }, { it.band ?: 999 }, { -(it.rsrp ?: -200) }))
        }
    }
    val lock = state.settings.cell.lock

    Screen {
        Eyebrow(if (state.conn is Conn.Connecting) "Detecting router…" else "Towers your router can use")
        Display(if (state.cells.isEmpty()) "No towers yet" else "${state.cells.size} tower${if (state.cells.size == 1) "" else "s"} found", 22.sp)
        Body(
            when {
                caps.canLockCell -> "Tap a tower to see details. Lock to one and your router stays on it."
                caps.canLockBands -> "Your router can't lock to a single tower, but it can stick to a tower's band. That works when it's the only tower on that band."
                else -> "This router reports the tower it's on but can't be locked."
            },
            size = 13.sp,
            color = Palette.Ink3,
        )

        Section("Find more towers", trailing = state.sweep ?: if (state.busy == Busy.SCANNING) "working" else null) {
            if (state.busy == Busy.SCANNING) Working()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (caps.canLockBands) {
                    QuietButton("Check every band", { confirmSweep = true }, Modifier.weight(1f), enabled = idle && state.supportedMask != 0uL)
                }
                if (caps.canScanCells) {
                    QuietButton("Deep scan", { confirmScan = true }, Modifier.weight(1f), enabled = idle)
                }
            }
            Body(
                buildString {
                    if (caps.canScanNeighbours) append("Nearby towers show up by themselves. ")
                    if (caps.canLockBands) append("Band check moves the router through each band for a few seconds, then puts your bands back. ")
                    if (caps.canScanCells) append("Deep scan drops the internet for about a minute.")
                    if (isEmpty()) append("Towers you connect to are remembered here as the app sees them.")
                }.trim(),
                size = 12.sp,
                color = Palette.Ink3,
            )
        }

        Section("Towers", trailing = if (state.cells.isNotEmpty()) "sort: ${sort.label}" else null) {
            if (state.cells.isNotEmpty()) {
                ChoiceRow(TowerSort.entries, { it.label }, { it == sort }, { sort = it })
            }
            state.lastAction?.let { Notice(it.message, it.success, onDismiss = repo::dismissAction) }
            sorted.forEach { c ->
                TowerCard(
                    c = c,
                    state = state,
                    repo = repo,
                    recommended = c.key == best?.key && state.cells.size > 1,
                    locked = lock?.key == c.key,
                    open = expanded == c.key,
                    onToggle = { expanded = if (expanded == c.key) null else c.key },
                    onLock = { confirmLock = c },
                    canLock = idle && state.canLockTower && (c.rat == Rat.LTE || caps.canLockNrCell),
                )
            }
            if (state.cells.isNotEmpty()) TextAction("Forget old towers", repo::clearCells, enabled = state.busy == null)
        }
    }

    confirmLock?.let { c ->
        val soft = !caps.canLockCell
        ConfirmSheet(
            title = "Lock to ${towerName(c)}?",
            body = buildString {
                append(if (soft) "Your router will only use ${bandText(c).substringBefore(" ·")}. " else "Your router will only use this tower. ")
                append("If the tower goes down you can lose signal until you unlock")
                append(if (state.settings.cell.guardOn) ", or Failover switches you to a backup." else ". Turn on Failover to switch automatically.")
                if (caps.lockNeedsReboot) append(" This router restarts to apply the lock.")
            },
            command = if (soft) repo.previewBandSwitch(rbs.at.BandMask.mask(listOfNotNull(c.band))) else repo.previewCellLock(c.target),
            confirm = "Lock",
            onConfirm = {
                confirmLock = null
                repo.lockTower(c.target)
            },
            onDismiss = { confirmLock = null },
        )
    }
    if (confirmScan) {
        ConfirmSheet(
            title = "Run a deep scan?",
            body = "The router disconnects from the network for up to a minute while it listens for every tower, then reconnects.",
            command = repo.previewScan(),
            confirm = "Scan",
            onConfirm = {
                confirmScan = false
                repo.scan()
            },
            onDismiss = { confirmScan = false },
        )
    }
    if (confirmSweep) {
        val n = rbs.at.BandMask.bands(state.supportedMask).size
        ConfirmSheet(
            title = "Check every band?",
            body = "The router tries each of its $n bands for a few seconds and notes the tower it lands on. The internet drops briefly on each switch. Your current bands are put back at the end.",
            command = null,
            confirm = "Start",
            onConfirm = {
                confirmSweep = false
                repo.sweepBands()
            },
            onDismiss = { confirmSweep = false },
        )
    }
}

@Composable
private fun TowerCard(
    c: SeenCell,
    state: UiState,
    repo: RouterRepository,
    recommended: Boolean,
    locked: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
    onLock: () -> Unit,
    canLock: Boolean,
) {
    val rating = Quality.overall(
        if (c.rat == Rat.LTE) rbs.model.Signal("LTE", rsrp = c.rsrp ?: c.bestRsrp, sinr = c.sinr) else null,
        if (c.rat == Rat.NR) rbs.model.NrSignal(rsrp = c.rsrp ?: c.bestRsrp, sinr = c.sinr) else null,
    )
    val dist = repo.distanceTo(c)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (locked) Palette.Accent.copy(alpha = 0.10f) else Palette.PaperDeep)
            .clickable(onClick = onToggle).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Bars(rating?.level?.bars ?: 0)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Display(bandText(c), 16.sp, maxLines = 1)
                Num(
                    listOfNotNull(towerName(c), dist?.text, rating?.level?.label).joinToString(" · "),
                    12.sp,
                    color = Palette.Ink2,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (locked) Chip("Locked", accent = true)
                if (c.serving) Chip("Connected") else if (recommended) Chip("Recommended", accent = true)
            }
        }
        if (open) {
            Hairline()
            val rows = listOfNotNull(
                "Signal strength" to (c.rsrp?.let { "$it dBm" } ?: c.bestRsrp?.let { "best $it dBm" } ?: "--"),
                c.sinr?.let { "Signal quality" to "${it.f1()} dB" },
                c.rsrq?.let { "RSRQ" to "${it.f1()} dB" },
                c.rssi?.let { "RSSI" to "$it dBm" },
                dist?.let { "Distance" to "${it.text} (${it.kind.note})" },
                repo.bearingTo(c)?.let { "Direction" to "${it.toInt()}° from north" },
                "Channel" to "${if (c.rat == Rat.NR) "NR-ARFCN" else "EARFCN"} ${c.arfcn}",
                "PCI" to c.pci.toString(),
                c.ci?.let { "Cell ID" to it.toString() },
                c.enb?.let { "${if (c.rat == Rat.NR) "gNB" else "eNB"} / sector" to "$it / ${c.sector}" },
                c.tac?.let { "Area code (TAC)" to it.toString() },
                c.plmn?.let { "Network" to it },
                c.bwMhz?.let { "Width" to "${it.compact()} MHz" },
                c.ta?.let { "Timing advance" to it.toString() },
                "Seen" to "${ago(state.now, c.lastSeen)} · ${c.source.label}",
            )
            rows.forEach { (k, v) -> ListRow(k, v, rule = false) }
            if (state.settings.cell.lookup != rbs.router.LookupMode.OFF && c.ci != null && dist?.kind != rbs.router.DistanceInfo.Kind.TOWER_DB) {
                TextAction("Look up tower location", { repo.lookupTower(c) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (locked) {
                    QuietButton("Unlock", repo::unlockTower, Modifier.weight(1f), enabled = state.busy == null)
                } else {
                    PrimaryButton("Lock to this tower", onLock, Modifier.weight(1f), enabled = canLock)
                }
            }
        }
    }
}

@Composable
fun Bars(n: Int, modifier: Modifier = Modifier) {
    Row(modifier.size(22.dp, 18.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        for (i in 1..4) {
            Box(Modifier.size(4.dp, (6 + i * 3).dp).background(if (i <= n) Palette.Accent else Palette.Hairline))
        }
    }
}

@Composable
fun CellLockBanner(state: UiState, repo: RouterRepository) {
    val lock = state.settings.cell.lock ?: return
    val name = repo.describe(lock)
    val guard = state.settings.cell.guardOn
    Row(
        Modifier.fillMaxWidth().background(Palette.Accent.copy(alpha = 0.12f)).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Body(
            (if (state.settings.cell.lockSoft) "Sticking to $name" else "Locked to $name") + if (guard) " · Failover on" else "",
            Modifier.weight(1f),
            size = 13.sp,
            color = Palette.Ink,
            maxLines = 2,
        )
        TextAction("Unlock", repo::unlockTower, enabled = state.busy == null && state.conn == Conn.Online)
    }
}
