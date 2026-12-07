package rbs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import rbs.router.RouterOps
import rbs.router.UiState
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
                { editing = ScheduleRule(id = schedules.newId(), masks = state.settings.presets.take(1)) },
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
        sched.lastStatus?.let { Body(it, Modifier.padding(top = 6.dp), size = 12.sp, color = Palette.Ink2, maxLines = 3) }

        Section("Rules", trailing = "${sched.rules.size}") {
            if (sched.rules.isEmpty()) {
                Body("Switch bands automatically: at set times each day, once at a date and time, or rotating through band sets on an interval.", size = 13.sp, color = Palette.Ink3)
            }
            sched.rules.forEach { r ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Display(r.name.ifBlank { summary(r) }, 16.sp)
                            Num(
                                listOfNotNull(
                                    r.name.takeIf { it.isNotBlank() }?.let { summary(r) },
                                    r.masks.joinToString(if (r.kind == ScheduleKind.ROTATE) " → " else ", ") { RouterOps.presetLabel(it, sup) }.ifEmpty { "no bands" },
                                ).joinToString(" · "),
                                12.sp, color = Palette.Ink2, maxLines = 2,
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
                            enabled = running == null && r.masks.isNotEmpty(),
                            compact = true,
                        )
                        QuietButton("Delete", { schedules.delete(r.id) }, Modifier.weight(1f), compact = true)
                    }
                    Hairline(Modifier.padding(top = 6.dp))
                }
            }
        }
        Section("How it runs") {
            Body(schedules.backgroundNote, size = 13.sp, color = Palette.Ink3)
            Body("Scheduled switches skip the confirmation prompt. If several rules are due at the same moment, the later one wins.", size = 13.sp, color = Palette.Ink3)
        }
    }
}

private fun summary(r: ScheduleRule): String {
    val t = ScheduleCodec.formatTime(r.minuteOfDay)
    return when (r.kind) {
        ScheduleKind.DAILY -> "$t · " + when (r.days) {
            0, 0x7F -> "every day"
            0x1F -> "Mon–Fri"
            0x60 -> "weekends"
            else -> ScheduleCodec.DAY_LABELS.filterIndexed { i, _ -> (r.days shr i) and 1 == 1 }.joinToString(" ")
        }
        ScheduleKind.ONCE -> "${r.onceDate} $t"
        ScheduleKind.ROTATE -> "Every ${r.intervalMin} min"
    }
}

@Composable
private fun RuleEditor(state: UiState, initial: ScheduleRule, onSave: (ScheduleRule) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var kind by remember { mutableStateOf(initial.kind) }
    var time by remember { mutableStateOf(ScheduleCodec.formatTime(initial.minuteOfDay)) }
    var days by remember { mutableStateOf(initial.days) }
    var date by remember { mutableStateOf(initial.onceDate) }
    var pickTime by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var interval by remember { mutableStateOf(initial.intervalMin.toString()) }
    var masks by remember { mutableStateOf(initial.masks) }
    val sup = state.supportedMask

    val minute = ScheduleCodec.parseTime(time)
    val iv = interval.toIntOrNull()
    val timeErr = if (kind != ScheduleKind.ROTATE && minute == null) "Use HH:MM, 24-hour" else null
    val dateErr = if (kind == ScheduleKind.ONCE && !ScheduleCodec.isDate(date)) "Use YYYY-MM-DD" else null
    val ivErr = if (kind == ScheduleKind.ROTATE && (iv == null || iv < ScheduleCodec.MIN_INTERVAL)) "At least ${ScheduleCodec.MIN_INTERVAL} min" else null
    val bandsErr = when {
        masks.isEmpty() -> "Pick at least one band set"
        kind == ScheduleKind.ROTATE && masks.size < 2 -> "Rotation needs two or more sets"
        else -> null
    }
    val valid = timeErr == null && dateErr == null && ivErr == null && bandsErr == null

    val options = (state.settings.presets + initial.masks).distinct()

    if (pickTime) {
        TimePickerDialog(minute ?: initial.minuteOfDay, {
            time = ScheduleCodec.formatTime(it)
            pickTime = false
        }, { pickTime = false })
    }
    if (pickDate) {
        DatePickerDialog(date, {
            date = it
            pickDate = false
        }, { pickDate = false })
    }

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
                            minuteOfDay = minute ?: initial.minuteOfDay,
                            days = days,
                            onceDate = date.trim(),
                            intervalMin = iv ?: initial.intervalMin,
                            masks = if (kind == ScheduleKind.ROTATE) masks else masks.take(1),
                            enabled = true,
                            rotateIndex = 0,
                            lastRun = 0L,
                            created = 0L,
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
            ChoiceRow(ScheduleKind.entries, { it.label }, { kind == it }, {
                kind = it
                if (it != ScheduleKind.ROTATE) masks = masks.take(1)
            })
        }

        Section("When") {
            when (kind) {
                ScheduleKind.DAILY -> {
                    PickerField("Time", time, { pickTime = true }, Modifier.fillMaxWidth(), error = timeErr)
                    Eyebrow("Days (none = every day)")
                    ChoiceRow(
                        (0..6).toList(), { ScheduleCodec.DAY_LABELS[it] }, { (days shr it) and 1 == 1 },
                        { days = days xor (1 shl it) }, minWidth = 40.dp,
                    )
                    ChoiceRow(listOf("Every day" to 0, "Mon–Fri" to 0x1F, "Weekend" to 0x60), { it.first }, { days == it.second }, { days = it.second })
                }
                ScheduleKind.ONCE -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PickerField("Date", date, { pickDate = true }, Modifier.weight(1.4f), error = dateErr)
                    PickerField("Time", time, { pickTime = true }, Modifier.weight(1f), error = timeErr)
                }
                ScheduleKind.ROTATE -> {
                    Field("Every", interval, { interval = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), KeyboardType.Number, note = "minutes", error = ivErr)
                    Body("Starts with the first set as soon as you save, then moves to the next set each interval.", size = 12.sp, color = Palette.Ink3)
                }
            }
        }

        Section(if (kind == ScheduleKind.ROTATE) "Band sets, in order" else "Switch to", trailing = bandsErr) {
            if (options.isEmpty()) {
                Body("Save band presets on the Bands tab first; they appear here.", size = 13.sp, color = Palette.Ink3)
            } else {
                ChoiceRow(
                    options,
                    { m ->
                        val label = RouterOps.presetLabel(m, sup)
                        val pos = masks.indexOf(m)
                        if (kind == ScheduleKind.ROTATE && pos >= 0) "${pos + 1}. $label" else label
                    },
                    { it in masks },
                    { m ->
                        masks = when {
                            kind != ScheduleKind.ROTATE -> listOf(m)
                            m in masks -> masks - m
                            else -> masks + m
                        }
                    },
                    minWidth = 64.dp,
                )
            }
            Body("Add or change presets on the Bands tab.", size = 12.sp, color = Palette.Ink3)
        }
    }
}
