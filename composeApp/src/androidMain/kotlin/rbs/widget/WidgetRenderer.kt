package rbs.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import rbs.app.R
import rbs.AndroidSettings
import rbs.router.RouterOps
import rbs.ui.Palette
import rbs.ui.Quality
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object WidgetRenderer {
    const val PAD = 12f
    const val HEADER = 30f
    const val KEYS = 28f
    const val GAP = 5f
    private const val MAX_PIXELS = 220_000f

    private class Fonts(val display: Typeface, val mono: Typeface, val body: Typeface)

    private var fonts: Fonts? = null

    private fun fonts(context: Context): Fonts = fonts ?: Fonts(
        context.resources.getFont(R.font.space_grotesk_medium),
        context.resources.getFont(R.font.jetbrains_mono_medium),
        context.resources.getFont(R.font.inter_medium),
    ).also { fonts = it }

    private fun paint(tf: Typeface, size: Float, color: Color, spacing: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf
        textSize = size
        this.color = color.toArgb()
        letterSpacing = spacing
    }

    private fun fill(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() }

    private fun stroke(color: Color, width: Float = 1f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
    }

    private fun fit(text: String, p: Paint, max: Float): String {
        if (p.measureText(text) <= max) return text
        var t = text
        while (t.isNotEmpty() && p.measureText("$t...") > max) t = t.dropLast(1)
        return "$t..."
    }

    private fun Canvas.refreshMark(cx: Float, cy: Float, r: Float, color: Color) {
        drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -60f, 290f, false, stroke(color, 1.4f))
        val path = android.graphics.Path().apply {
            moveTo(cx + r * 0.5f + 2.5f, cy - r * 0.87f)
            lineTo(cx + r * 0.5f - 2f, cy - r * 0.87f - 3f)
            lineTo(cx + r * 0.5f - 1.5f, cy - r * 0.87f + 2.5f)
            close()
        }
        drawPath(path, fill(color))
    }

    private var lastKey: Any? = null
    private var lastBitmap: Bitmap? = null

    fun render(context: Context, d: WidgetData, presets: List<ULong>, wDp: Float, hDp: Float, density: Float): Bitmap {
        val night = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val theme = AndroidSettings(context).load().theme
        val key = listOf(d, presets, wDp, hDp, density, night, theme, System.currentTimeMillis() - d.updatedAt < 10_000L)
        synchronized(this) {
            lastBitmap?.takeIf { key == lastKey }?.let { return it }
        }
        val bmp = draw(context, d, presets, wDp, hDp, density, night, theme)
        synchronized(this) {
            lastKey = key
            lastBitmap = bmp
        }
        return bmp
    }

    private fun draw(context: Context, d: WidgetData, presets: List<ULong>, wDp: Float, hDp: Float, density: Float, night: Boolean, theme: rbs.router.ThemeMode): Bitmap {
        val w = wDp.coerceAtLeast(120f)
        val h = hDp.coerceAtLeast(100f)
        val s = min(density, sqrt(MAX_PIXELS / (w * h)))
        val bmp = Bitmap.createBitmap((w * s).roundToInt().coerceAtLeast(1), (h * s).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.scale(s, s)
        val f = fonts(context)
        val c = Palette.of(theme, night)

        cv.drawRoundRect(RectF(0f, 0f, w, h), 14f, 14f, fill(c.Paper))

        var y = PAD
        val dot = when {
            d.busy != null -> c.Accent.copy(alpha = 0.5f)
            d.error != null -> c.Ink3
            else -> c.Accent
        }
        if (d.error != null && d.busy == null) cv.drawCircle(PAD + 4f, y + 10f, 3.5f, stroke(dot, 1.5f)) else cv.drawCircle(PAD + 4f, y + 10f, 4f, fill(dot))
        cv.refreshMark(w - PAD - 6f, y + 10f, 5.5f, c.Ink2)
        val rw = 14f
        val live = System.currentTimeMillis() - d.updatedAt < 10_000L
        val status = d.busy ?: d.error ?: if (live) "Live" else d.timeText
        val sp = paint(f.body, 10f, if (d.busy != null || live) c.Accent else c.Ink3)
        val titleP = paint(f.display, 15f, c.Ink, -0.01f)
        val tw = titleP.measureText(d.title)
        val statusMax = (w - PAD - rw - 10f) - (PAD + 16f + tw + 10f)
        val st = fit(status, sp, statusMax.coerceAtLeast(20f))
        cv.drawText(d.title, PAD + 16f, y + 15f, titleP)
        cv.drawText(st, w - PAD - rw - 10f - sp.measureText(st), y + 14f, sp)
        y += HEADER

        val keysTop = h - PAD - KEYS
        val big = paint(f.display, 36f, if (d.rsrp == null) c.Ink3 else c.Ink, -0.03f)
        val rsrpText = d.rsrp?.toString() ?: "--"
        cv.drawText(rsrpText, PAD - 1f, y + 30f, big)
        val bx = PAD + big.measureText(rsrpText) + 8f
        cv.drawText("dBm", bx, y + 16f, paint(f.mono, 9f, c.Ink3))
        cv.drawText(Quality.overall(d.rsrp?.let { rbs.model.Signal("LTE", rsrp = it, sinr = d.sinr) })?.level?.label ?: "--", bx, y + 29f, paint(f.body, 11f, c.Ink))
        y += 38f

        val frac = d.rsrp?.let(Quality::rsrpFraction) ?: 0f
        cv.drawRect(PAD, y, w - PAD, y + 3f, fill(c.PaperDeep))
        if (frac > 0f) cv.drawRect(PAD, y, PAD + (w - 2 * PAD) * frac.coerceIn(0f, 1f), y + 3f, fill(c.Accent))
        y += 11f

        if (y + 34f <= keysTop - 8f) {
            val bw = (w - 2 * PAD) / 3
            listOf("SINR" to d.sinrText, "RSRQ" to d.rsrqText, "RSSI" to d.rssi?.toString()).forEachIndexed { i, (label, value) ->
                val l = PAD + i * bw + if (i > 0) 8f else 0f
                if (i > 0) cv.drawLine(PAD + i * bw, y, PAD + i * bw, y + 30f, stroke(c.Hairline))
                cv.drawText(label, l, y + 10f, paint(f.body, 9f, c.Ink3))
                cv.drawText(value ?: "--", l, y + 27f, paint(f.mono, 13f, if (value == null) c.Ink3 else c.Ink))
            }
            y += 40f
        }
        val detail = paint(f.mono, 9f, c.Ink3)
        if (y + 10f <= keysTop - 6f && d.line1.isNotEmpty()) {
            cv.drawText(fit(d.line1, detail, w - 2 * PAD), PAD, y + 9f, detail)
            y += 14f
        }
        if (y + 10f <= keysTop - 6f && d.line2.isNotEmpty()) {
            cv.drawText(fit(d.line2, detail, w - 2 * PAD), PAD, y + 9f, detail)
        }

        val n = presets.size.coerceAtLeast(1)
        val kw = (w - 2 * PAD - GAP * (n - 1)) / n
        presets.forEachIndexed { i, m ->
            val l = PAD + i * (kw + GAP)
            val active = RouterOps.sameLock(d.lockMask, m, d.supportedMask)
            val enabled = d.busy == null && !active
            val edge = if (active) c.Accent else if (enabled) c.Ink3.copy(alpha = 0.5f) else c.Hairline
            cv.drawRoundRect(RectF(l + 0.5f, keysTop + 0.5f, l + kw - 0.5f, keysTop + KEYS - 0.5f), 4f, 4f, stroke(edge))
            val label = RouterOps.presetLabel(m, d.supportedMask)
            val kp = paint(f.body, 11f, if (active) c.Accent else if (enabled) c.Ink else c.Disabled)
            val lw = kp.measureText(label)
            cv.drawText(label, l + (kw - lw) / 2, keysTop + KEYS / 2 + 4f, kp)
        }
        return bmp
    }
}
