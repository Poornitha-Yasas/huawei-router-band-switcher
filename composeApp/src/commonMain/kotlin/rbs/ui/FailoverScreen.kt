package rbs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.model.CellTarget
import rbs.router.RouterRepository
import rbs.router.UiState

@Composable
fun FailoverScreen(state: UiState, repo: RouterRepository, onOpenTowers: () -> Unit) {
    val prefs = state.settings.cell
    val canLock = state.canLockTower
    val known = state.cells

    fun label(t: CellTarget): String {
        val c = known.firstOrNull { it.key == t.key }
        return if (c != null) "${bandText(c).substringBefore(" ·")} · ${towerName(c)}" else repo.describe(t)
    }

    Screen {
        Eyebrow("Keep the connection up")
        Display(if (prefs.guardOn) state.guardStatus else "Failover is off", 22.sp, maxLines = 2)
        Body(
            "Pick a main tower and up to three backups. If the main tower loses service, gets weak, or the internet stops working, the app moves the router to a backup. When the main tower is healthy again, it moves back.",
            size = 13.sp,
            color = Palette.Ink3,
        )
        if (!canLock) {
            Notice("This router can't be locked to towers or bands, so Failover can't work on it.", ok = false)
            return@Screen
        }

        Section("Main tower") {
            val p = prefs.primary
            if (p == null) {
                Body("Not set. Lock to a tower on the Towers page, or pick one below.", size = 13.sp)
            } else {
                ListRow(label(p), rule = false, trailing = { TextAction("Clear", { repo.updateCellPrefs { it.copy(primary = null, guardOn = false) } }) })
            }
            val current = prefs.lock
            if (current != null && current.key != p?.key) {
                QuietButton("Use the locked tower as main", { repo.updateCellPrefs { it.copy(primary = current, backups = it.backups.filter { b -> b.key != current.key }) } }, Modifier.fillMaxWidth())
            }
        }

        Section("Backups", trailing = "${prefs.backups.size}/3") {
            prefs.backups.forEachIndexed { i, b ->
                ListRow("${i + 1}. ${label(b)}", rule = i < prefs.backups.lastIndex, trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (i > 0) TextAction("Up", { repo.updateCellPrefs { it.copy(backups = it.backups.toMutableList().apply { add(i - 1, removeAt(i)) }) } })
                        TextAction("Remove", { repo.updateCellPrefs { it.copy(backups = it.backups.filterIndexed { j, _ -> j != i }) } })
                    }
                })
            }
            ListRow("When all backups fail, use the best tower in range", rule = false, trailing = {
                Toggle(prefs.bestFallback, { v -> repo.updateCellPrefs { it.copy(bestFallback = v) } })
            })
        }

        Section("Add from towers in range") {
            val taken = (listOfNotNull(prefs.primary) + prefs.backups).map { it.key }.toSet()
            val options = known.filter { it.key !in taken }.sortedByDescending { rbs.router.CellFinder.score(it) }.take(8)
            if (options.isEmpty()) {
                Body("No other towers found yet.", size = 13.sp)
                QuietButton("Find towers", onOpenTowers, Modifier.fillMaxWidth())
            }
            options.forEach { c ->
                ListRow("${bandText(c).substringBefore(" ·")} · ${towerName(c)}", c.rsrp?.let { "$it dBm" }, trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (prefs.primary == null) TextAction("Main", { repo.updateCellPrefs { it.copy(primary = c.target) } })
                        if (prefs.backups.size < 3) TextAction("Backup", { repo.updateCellPrefs { it.copy(backups = it.backups + c.target) } })
                    }
                })
            }
        }

        Section("Checks") {
            ListRow("Also check that the internet works", rule = false, trailing = {
                Toggle(prefs.checkInternet, { v -> repo.updateCellPrefs { it.copy(checkInternet = v) } })
            })
            Body(
                "Switches after 20 s with no service, a minute of Poor signal, or 3 failed internet checks in a row. It waits at least 90 s between switches and caps switches per hour, so short dips don't cause flapping.",
                size = 12.sp,
                color = Palette.Ink3,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Display("Failover", 17.sp, Modifier.weight(1f))
                Toggle(prefs.guardOn, { v -> repo.updateCellPrefs { it.copy(guardOn = v) } }, enabled = prefs.primary != null)
            }
        }

        if (state.guardEvents.isNotEmpty()) {
            Section("What happened", trailing = "${state.guardEvents.size}") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    state.guardEvents.forEach { e ->
                        ListRow(e.text, ago(state.now, e.at), rule = false)
                    }
                }
            }
        }
    }
}
