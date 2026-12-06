package rbs.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

@Composable
fun Display(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = Palette.Ink, maxLines: Int = 1, align: TextAlign? = null) {
    Text(
        text,
        modifier = modifier,
        color = color,
        fontSize = size,
        fontFamily = LocalFonts.current.display,
        fontWeight = FontWeight.Medium,
        letterSpacing = if (size.value >= 28f) (-0.03).em else (-0.01).em,
        lineHeight = size * 1.1f,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        textAlign = align,
    )
}

@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = Palette.Ink3, size: TextUnit = 12.sp, maxLines: Int = 1) {
    Text(
        text,
        modifier = modifier,
        color = color,
        fontSize = size,
        fontFamily = LocalFonts.current.body,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.02.em,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Num(text: String, size: TextUnit = 14.sp, modifier: Modifier = Modifier, color: Color = Palette.Ink, medium: Boolean = false, maxLines: Int = 1) {
    Text(
        text,
        modifier = modifier,
        color = color,
        fontSize = size,
        fontFamily = LocalFonts.current.mono,
        fontWeight = if (medium) FontWeight.Medium else FontWeight.Normal,
        style = TextStyle(fontFeatureSettings = "tnum"),
        lineHeight = size * 1.3f,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier, size: TextUnit = 14.sp, color: Color = Palette.Ink2, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text,
        modifier = modifier,
        color = color,
        fontSize = size,
        fontFamily = LocalFonts.current.body,
        lineHeight = size * 1.5f,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

enum class Status { LIVE, WORKING, IDLE, OFFLINE, ALERT }

@Composable
fun StatusDot(status: Status, size: Dp = 8.dp) {
    val shape = Modifier.size(size).clip(CircleShape)
    when (status) {
        Status.LIVE -> Box(shape.background(Palette.Accent))
        Status.ALERT -> Box(shape.background(Palette.Alert))
        Status.IDLE -> Box(shape.background(Palette.Hairline))
        Status.OFFLINE -> Box(Modifier.size(size).border(1.5.dp, Palette.Ink3, CircleShape))
        Status.WORKING -> {
            val t = rememberInfiniteTransition()
            val a by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse))
            Box(shape.background(Palette.Accent.copy(alpha = a)))
        }
    }
}

@Composable
fun Working(modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        modifier = modifier.fillMaxWidth().height(2.dp),
        color = Palette.Accent,
        trackColor = Palette.PaperDeep,
    )
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Palette.Hairline))
}

@Composable
fun VHairline(modifier: Modifier = Modifier) {
    Box(modifier.width(1.dp).fillMaxHeight().background(Palette.Hairline))
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(top = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
            Display(title, 17.sp, Modifier.weight(1f))
            if (trailing != null) Num(trailing, 12.sp, color = Palette.Ink3)
        }
        Hairline()
        Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun Screen(bottom: (@Composable RowScope.() -> Unit)? = null, busy: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp), content = content)
        }
        if (bottom != null) {
            if (busy) Working() else Hairline()
            Box(Modifier.fillMaxWidth().background(Palette.Paper), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    content = bottom,
                )
            }
        }
    }
}

@Composable
fun Meter(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    val f = fraction.coerceIn(0f, 1f)
    Box(modifier.fillMaxWidth().height(height).background(Palette.PaperDeep)) {
        if (f > 0f) Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(Palette.Accent))
    }
}

@Composable
fun Scale(
    value: Double?,
    min: Double,
    max: Double,
    labels: List<Double>,
    modifier: Modifier = Modifier,
    best: Double? = null,
    format: (Double) -> String = { it.roundToInt().toString() },
) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontSize = 11.sp, fontFamily = LocalFonts.current.mono, color = Palette.Ink3, fontFeatureSettings = "tnum")
    Canvas(modifier.fillMaxWidth().height(34.dp)) {
        val w = size.width
        val base = 10.dp.toPx()
        fun x(v: Double) = (((v - min) / (max - min)).coerceIn(0.0, 1.0) * w).toFloat()
        labels.zipWithNext().forEach { (a, b) ->
            val xv = x((a + b) / 2)
            drawLine(Palette.Hairline, Offset(xv, 0f), Offset(xv, base * 0.5f), 1.dp.toPx())
        }
        labels.forEach { v ->
            val xv = x(v)
            drawLine(Palette.Ink3, Offset(xv, 0f), Offset(xv, base), 1.dp.toPx())
            val m = measurer.measure(format(v), style)
            val lx = (xv - m.size.width / 2f).coerceIn(0f, w - m.size.width)
            drawText(m, topLeft = Offset(lx, base + 4.dp.toPx()))
        }
        if (best != null) {
            val bx = x(best)
            drawLine(Palette.Accent, Offset(bx, 0f), Offset(bx, base + 2.dp.toPx()), 2.dp.toPx())
        }
        if (value != null) {
            val vx = x(value)
            val p = Path().apply {
                moveTo(vx, 0f)
                lineTo(vx - 5.dp.toPx(), base)
                lineTo(vx + 5.dp.toPx(), base)
                close()
            }
            drawPath(p, Palette.Ink)
        }
    }
}

@Composable
fun Chip(text: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    val fg = if (accent) Palette.Accent else Palette.Ink2
    Box(modifier.border(1.dp, fg.copy(alpha = 0.6f), RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) {
        Eyebrow(text, color = fg, size = 11.sp)
    }
}

@Composable
private fun ButtonBase(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    bg: (Boolean) -> Color,
    edge: Color,
    fg: Color,
    compact: Boolean = false,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier.heightIn(min = if (compact) 36.dp else 40.dp).clip(shape).background(bg(pressed)).border(1.dp, edge, shape)
            .clickable(interactionSource = src, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 6.dp else 12.dp, vertical = if (compact) 6.dp else 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = fg, fontSize = if (compact) 13.sp else 14.sp, fontFamily = LocalFonts.current.body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    ButtonBase(
        text, onClick, modifier, enabled,
        bg = { p -> if (!enabled) Palette.PaperDeep else if (p) Palette.AccentPressed else Palette.Accent },
        edge = Color.Transparent,
        fg = if (enabled) Palette.OnAccent else Palette.Disabled,
    )
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, selected: Boolean = false, compact: Boolean = false) {
    ButtonBase(
        text, onClick, modifier, enabled,
        bg = { p -> if (p) Palette.PaperPressed else Color.Transparent },
        edge = when {
            !enabled -> Palette.Hairline
            selected -> Palette.Accent
            else -> Palette.Ink3.copy(alpha = 0.5f)
        },
        fg = when {
            !enabled -> Palette.Disabled
            selected -> Palette.Accent
            else -> Palette.Ink
        },
        compact = compact,
    )
}

@Composable
fun TextAction(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Box(
        Modifier.heightIn(min = 36.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Eyebrow(text, color = if (enabled) Palette.Accent else Palette.Disabled, size = 13.sp)
    }
}

@Composable
fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Palette.OnAccent,
            checkedTrackColor = Palette.Accent,
            checkedBorderColor = Palette.Accent,
            uncheckedThumbColor = Palette.Ink3,
            uncheckedTrackColor = Palette.Paper,
            uncheckedBorderColor = Palette.Ink3,
        ),
    )
}

@Composable
fun ListRow(
    label: String,
    value: String? = null,
    modifier: Modifier = Modifier,
    valueColor: Color = Palette.Ink,
    rule: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Body(label, Modifier.weight(1f), size = 13.sp, color = Palette.Ink2, maxLines = 2)
            if (value != null) {
                Spacer(Modifier.width(8.dp))
                Num(value, 13.sp, Modifier.widthIn(max = 220.dp), color = valueColor, maxLines = 2)
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
        if (rule) Hairline()
    }
}

@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    note: String? = null,
    error: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier) {
        Row {
            Eyebrow(label, Modifier.weight(1f))
            if (note != null) Eyebrow(note)
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Palette.Ink, fontSize = 16.sp, fontFamily = LocalFonts.current.mono, fontFeatureSettings = "tnum"),
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            visualTransformation = visualTransformation,
            modifier = Modifier.fillMaxWidth().height(40.dp).onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = label },
            decorationBox = { inner -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) { inner() } },
        )
        Box(Modifier.fillMaxWidth().height(if (focused) 2.dp else 1.dp).background(if (focused) Palette.Accent else Palette.Ink3))
        if (error != null) Body(error, color = Palette.Alert, size = 12.sp)
    }
}

@Composable
fun Sparkline(values: List<Double?>, min: Double, max: Double, guides: List<Double>, modifier: Modifier = Modifier, capacity: Int = 150) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontSize = 10.sp, fontFamily = LocalFonts.current.mono, color = Palette.Ink3, fontFeatureSettings = "tnum")
    Canvas(modifier.fillMaxWidth().height(72.dp)) {
        val w = size.width
        val h = size.height
        fun y(v: Double) = (h - ((v - min) / (max - min)).coerceIn(0.0, 1.0) * h).toFloat()
        guides.forEach { g ->
            val m = measurer.measure(g.roundToInt().toString(), style)
            drawLine(Palette.Hairline, Offset(m.size.width + 6.dp.toPx(), y(g)), Offset(w, y(g)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
            drawText(m, topLeft = Offset(0f, y(g) - m.size.height / 2f))
        }
        if (values.size < 2) return@Canvas
        val step = w / (capacity - 1)
        val offset = capacity - values.size
        val line = Path()
        var started = false
        var last: Offset? = null
        values.forEachIndexed { i, v ->
            if (v == null) return@forEachIndexed
            val p = Offset((offset + i) * step, y(v))
            if (!started) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y)
            started = true
            last = p
        }
        if (!started) return@Canvas
        drawPath(line, Palette.Ink, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        last?.let { drawCircle(Palette.Accent, 3.5.dp.toPx(), it) }
    }
}

@Composable
fun ConfirmSheet(title: String, body: String, command: String?, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Palette.Scrim).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            ConfirmPanel(
                title, body, command, confirm, onConfirm, onDismiss,
                Modifier.clickable(remember { MutableInteractionSource() }, null) {},
            )
        }
    }
}

@Composable
fun ConfirmPanel(title: String, body: String, command: String?, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.widthIn(max = 560.dp).fillMaxWidth().background(Palette.Paper).padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Display(title, 20.sp, maxLines = 2)
        Body(body)
        if (command != null) {
            Column(Modifier.fillMaxWidth().background(Palette.PaperDeep).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Eyebrow("Sends")
                Num(command, 12.sp, color = Palette.Ink2, maxLines = 4)
            }
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("Cancel", onDismiss, Modifier.weight(1f))
            PrimaryButton(confirm, onConfirm, Modifier.weight(1f))
        }
    }
}

@Composable
fun Notice(text: String, ok: Boolean, modifier: Modifier = Modifier, onDismiss: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).background(Palette.PaperDeep),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(if (ok) Palette.Accent else Palette.Alert))
        Body(text, Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp), size = 13.sp, color = Palette.Ink)
        if (onDismiss != null) TextAction("Dismiss", onDismiss)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceRow(
    items: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minWidth: Dp = 72.dp,
) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEach { item ->
            QuietButton(label(item), { onPick(item) }, Modifier.weight(1f).widthIn(min = minWidth), enabled = enabled, selected = selected(item), compact = true)
        }
    }
}
