package rbs.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import rbs.router.UiState
import rbs.schedule.BandStep
import rbs.schedule.ScheduleCodec
import rbs.schedule.ScheduleController
import rbs.schedule.ScheduleKind
import rbs.schedule.ScheduleRule

@Composable
fun ScheduleScreen(state: UiState, schedules: ScheduleController?) {
    if (schedules == null) {
        Screen {
            Eyebrow("Schedule")
            Body("Band scheduling is not available on this platform.")
        }
        return
    }
    val sched by schedules.state.collectAsState()
    var editing by remember { mutableStateOf<ScheduleRule?>(null) }
    var running by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    val sup = state.supportedMask

    editing?.let { rule ->
        RuleEditor(
            state, rule,
            onSave = {
                schedules.upsert(it)
                editing = null
            },
            onCancel = { editing = null },
        )
        return
    }

    Screen(
        bottom = {
            PrimaryButton(
                "Add schedule",
                { editing = ScheduleRule(id = schedules.newId(), steps = listOf(BandStep(lte = state.settings.presets.firstOrNull()))) },
                Modifier.weight(1f),
            )
        },
    ) {
        Eyebrow("Band schedule")
        Display(
            when (val n = sched.rules.count { it.enabled }) {
                0 -> "Nothing scheduled"
                1 -> "1 active rule"
                else -> "$n active rules"
            },
            24.sp,
        )

        Section("Rules", trailing = "${sched.rules.size}") {
            if (sched.rules.isEmpty()) {
                Body("Switch bands automatically: at set times or during a time window each day, once at a date and time, or rotating through band sets on an interval.", size = 13.sp, color = Palette.Ink3)
            }
            sched.rules.forEach { r ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Display(r.name.ifBlank { summary(r) }, 16.sp)
                            if (r.name.isNotBlank()) Num(summary(r), 12.sp, color = Palette.Ink2)
                            Num(
                                r.steps.joinToString(if (r.kind == ScheduleKind.ROTATE) " → " else ", ") { it.label(sup) }.ifEmpty { "no bands" },
                                12.sp, color = Palette.Ink2, maxLines = 3,
                            )
                            Eyebrow(schedules.nextLabel(r), color = if (r.enabled) Palette.Accent else Palette.Ink3, size = 11.sp)
                        }
                        Toggle(r.enabled, { schedules.setEnabled(r.id, it) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QuietButton("Edit", { editing = r }, Modifier.weight(1f), compact = true)
                        QuietButton(
                            if (running == r.id) "Running…" else "Run now",
                            {
                                running = r.id
                                scope.launch {
                                    schedules.runNow(r)
                                    running = null
                                }
                            },
                            Modifier.weight(1f),
                            enabled = running == null && r.steps.isNotEmpty(),
                            compact = true,
                        )
                        QuietButton("Delete", { schedules.delete(r.id) }, Modifier.weight(1f), compact = true)
                    }
                    Hairline(Modifier.padding(top = 6.dp))
                }
            }
        }

        Section("Recent runs", trailing = sched.history.size.takeIf { it > 0 }?.toString()) {
            if (sched.history.isEmpty()) {
                Body("Nothing has run yet.", size = 13.sp, color = Palette.Ink3)
            }
            sched.history.forEach { e ->
                Row(verticalAlignment = Alignment.Top) {
                    StatusDot(if (e.ok) Status.LIVE else Status.ALERT)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Row {
                            Eyebrow(e.rule, Modifier.weight(1f), color = Palette.Ink)
                            Num(schedules.formatStamp(e.at), 11.sp, color = Palette.Ink3)
                        }
                        Body(e.message, size = 12.sp, color = if (e.ok) Palette.Ink2 else Palette.Alert, maxLines = 2)
                    }
                }
            }
        }

        Section("How it runs") {
            Body(schedules.backgroundNote, size = 13.sp, color = Palette.Ink3)
            Body("Scheduled switches skip the confirmation prompt. A time window switches back to whatever lock was active when it started.", size = 13.sp, color = Palette.Ink3)
        }
    }
}

private fun days(d: Int): String = when (d) {
    0, 0x7F -> "every day"
    0x1F -> "Mon–Fri"
    0x60 -> "weekends"
    else -> ScheduleCodec.DAY_LABELS.filterIndexed { i, _ -> (d shr i) and 1 == 1 }.joinToString(" ")
}

private fun summary(r: ScheduleRule): String {
    val t = ScheduleCodec.formatTime(r.minuteOfDay)
    return when (r.kind) {
        ScheduleKind.DAILY ->
            if (r.isWindow) "$t–${ScheduleCodec.formatTime(r.endMinute!!)} · ${days(r.days)}" else "$t · ${days(r.days)}"
        ScheduleKind.ONCE -> "${r.onceDate} $t"
        ScheduleKind.ROTATE -> "Every ${r.intervalMin} min · ${r.steps.size} sets"
    }
}

@Composable
private fun RuleEditor(state: UiState, initial: ScheduleRule, onSave: (ScheduleRule) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var kind by remember { mutableStateOf(initial.kind) }
    var minute by remember { mutableStateOf(initial.minuteOfDay) }
    var endMinute by remember { mutableStateOf(initial.endMinute) }
    var days by remember { mutableStateOf(initial.days) }
    var date by remember { mutableStateOf(initial.onceDate) }
    var interval by remember { mutableStateOf(initial.intervalMin.toString()) }
    var steps by remember { mutableStateOf(initial.steps.ifEmpty { listOf(BandStep()) }) }
    var pickTime by remember { mutableStateOf(false) }
    var pickEnd by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }

    val iv = interval.toIntOrNull()
    val dateErr = if (kind == ScheduleKind.ONCE && !ScheduleCodec.isDate(date)) "Pick a date" else null
    val ivErr = if (kind == ScheduleKind.ROTATE && (iv == null || iv < ScheduleCodec.MIN_INTERVAL)) "At least ${ScheduleCodec.MIN_INTERVAL} min" else null
    val endErr = if (kind == ScheduleKind.DAILY && endMinute == minute) "End must differ from start" else null
    val active = if (kind == ScheduleKind.ROTATE) steps else steps.take(1)
    val stepsErr = when {
        active.any { it.isEmpty || it.lte == 0uL } -> "Every set needs bands or a mode"
        kind == ScheduleKind.ROTATE && active.size < 2 -> "Rotation needs two or more sets"
        else -> null
    }
    val valid = dateErr == null && ivErr == null && endErr == null && stepsErr == null

    if (pickTime) TimePickerDialog(minute, { minute = it; pickTime = false }, { pickTime = false })
    if (pickEnd) TimePickerDialog(endMinute ?: ((minute + 60) % 1440), { endMinute = it; pickEnd = false }, { pickEnd = false })
    if (pickDate) DatePickerDialog(date, { date = it; pickDate = false }, { pickDate = false })

    Screen(
        bottom = {
            QuietButton("Cancel", onCancel, Modifier.weight(1f))
            PrimaryButton(
                "Save",
                {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            kind = kind,
                            minuteOfDay = minute,
                            endMinute = if (kind == ScheduleKind.DAILY) endMinute else null,
                            days = days,
                            onceDate = date.trim(),
                            intervalMin = iv ?: initial.intervalMin,
                            steps = active,
                            enabled = true,
                            rotateIndex = 0,
                            lastRun = 0L,
                            created = 0L,
                            inWindow = false,
                            revert = null,
                        ),
                    )
                },
                Modifier.weight(1f),
                enabled = valid,
            )
        },
    ) {
        Eyebrow(if (initial.created == 0L) "New schedule" else "Edit schedule")
        Field("Name", name, { name = it.take(40) }, Modifier.fillMaxWidth(), note = "optional")

        Section("Type") {
            ChoiceRow(ScheduleKind.entries, { it.label }, { kind == it }, { kind = it })
        }

        Section("When") {
            when (kind) {
                ScheduleKind.DAILY -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PickerField("At", ScheduleCodec.formatTime(minute), { pickTime = true }, Modifier.weight(1f))
                        PickerField("Until (optional)", endMinute?.let { ScheduleCodec.formatTime(it) }.orEmpty(), { pickEnd = true }, Modifier.weight(1f), error = endErr)
                    }
                    if (endMinute != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Body("Switches back to the previous lock at the end time.", Modifier.weight(1f), size = 12.sp, color = Palette.Ink3)
                            TextAction("No end", { endMinute = null })
                        }
                    }
                    Eyebrow("Days (none = every day)")
                    ChoiceRow((0..6).toList(), { ScheduleCodec.DAY_LABELS[it] }, { (days shr it) and 1 == 1 }, { days = days xor (1 shl it) }, minWidth = 40.dp)
                    ChoiceRow(listOf("Every day" to 0, "Mon–Fri" to 0x1F, "Weekend" to 0x60), { it.first }, { days == it.second }, { days = it.second })
                }
                ScheduleKind.ONCE -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PickerField("Date", date, { pickDate = true }, Modifier.weight(1.4f), error = dateErr)
                    PickerField("Time", ScheduleCodec.formatTime(minute), { pickTime = true }, Modifier.weight(1f))
                }
                ScheduleKind.ROTATE -> {
                    Field("Every", interval, { interval = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), KeyboardType.Number, note = "minutes", error = ivErr)
                    Body("Starts with set 1 as soon as you save, then moves to the next set each interval.", size = 12.sp, color = Palette.Ink3)
                }
            }
        }

        if (kind == ScheduleKind.ROTATE) {
            Section("Band sets, in order", trailing = stepsErr) {
                steps.forEachIndexed { i, st ->
                    Column(
                        Modifier.fillMaxWidth().border(1.dp, Palette.Hairline, RoundedCornerShape(6.dp)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Display("Set ${i + 1}", 15.sp, Modifier.weight(1f))
                            TextAction("Up", { steps = steps.toMutableList().also { l -> l.add(i - 1, l.removeAt(i)) } }, enabled = i > 0)
                            TextAction("Down", { steps = steps.toMutableList().also { l -> l.add(i + 1, l.removeAt(i)) } }, enabled = i < steps.size - 1)
                            TextAction("Remove", { steps = steps.filterIndexed { j, _ -> j != i } }, enabled = steps.size > 1)
                        }
                        BandStepEditor(state, st, { n -> steps = steps.mapIndexed { j, s -> if (j == i) n else s } })
                    }
                }
                QuietButton("Add set", { steps = steps + BandStep() }, Modifier.fillMaxWidth())
            }
        } else {
            Section("Switch to", trailing = stepsErr) {
                BandStepEditor(state, steps.first(), { n -> steps = listOf(n) + steps.drop(1) })
            }
        }
    }
}
