package rbs.desktop

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import rbs.router.Busy
import rbs.router.Conn
import rbs.router.UiState
import rbs.ui.Palette
import rbs.ui.Quality

class BarsPainter(private val filled: Int, private val lit: Color) : Painter() {
    override val intrinsicSize: Size = Size(64f, 64f)

    override fun DrawScope.onDraw() {
        val w = size.width
        val h = size.height
        drawRoundRect(Palette.Paper, Offset.Zero, size, CornerRadius(w * 0.18f))
        val gap = w * 0.08f
        val barW = (w - gap * 6f) / 4f
        for (i in 0 until 4) {
            val bh = h * (0.28f + 0.16f * i)
            val x = gap * 1.5f + i * (barW + gap)
            drawRect(if (i < filled) lit else Palette.Hairline, Offset(x, h - gap * 1.5f - bh), Size(barW, bh))
        }
    }

    companion object {
        fun spec(state: UiState): Pair<Int, Color> {
            if (state.busy == Busy.APPLYING) return 4 to Palette.Ink
            if (state.conn is Conn.Failed) return 0 to Palette.Hairline
            val rsrp = state.snapshot?.signal?.rsrp ?: return 0 to Palette.Hairline
            return (Quality.overall(state.snapshot?.signal, state.snapshot?.nr)?.level ?: Quality.strength(rsrp)).bars to Palette.Accent
        }
    }
}
