package rbs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.schedule.ScheduleCodec

@Composable
fun PickerField(label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier, error: String? = null) {
    Column(modifier) {
        Eyebrow(label)
        Box(
            Modifier.fillMaxWidth().height(40.dp).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.CenterStart,
        ) {
            Num(value.ifBlank { "Choose" }, 16.sp, color = if (value.isBlank()) Palette.Ink3 else Palette.Ink)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Ink3))
        if (error != null) Body(error, color = Palette.Alert, size = 12.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(minuteOfDay: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val st = rememberTimePickerState(minuteOfDay / 60, minuteOfDay % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextAction("OK", { onPick(st.hour * 60 + st.minute) }) },
        dismissButton = { TextAction("Cancel", onDismiss) },
        text = { TimePicker(st) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerDialog(date: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val st = rememberDatePickerState(initialSelectedDateMillis = ScheduleCodec.dateToUtcMillis(date))
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextAction("OK", { st.selectedDateMillis?.let { onPick(ScheduleCodec.utcMillisToDate(it)) } ?: onDismiss() })
        },
        dismissButton = { TextAction("Cancel", onDismiss) },
    ) { DatePicker(st, showModeToggle = false) }
}
