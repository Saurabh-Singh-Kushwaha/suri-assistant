package app.suri.assistant

import android.content.Context
import android.graphics.drawable.GradientDrawable

/** Colours taken from the 👻 icon: night-slate, ghost grey, tongue pink. */
object Ui {
    val BG = 0xFF101418.toInt()
    val SURFACE = 0xFF1A2027.toInt()
    val BOT = 0xFF242C35.toInt()
    val PINK = 0xFFF2467F.toInt()
    val PINK_DIM = 0x66F2467F.toInt()
    val TEXT = 0xFFE9ECEF.toInt()
    val MUTED = 0xFF8C97A3.toInt()
    val MINT = 0xFF7CE0A6.toInt()

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun round(color: Int, radiusPx: Float, stroke: Int = 0, strokePx: Int = 0) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx
            if (strokePx > 0) setStroke(strokePx, stroke)
        }

    /** Chat-bubble shape with a sharper corner on the speaker's side. */
    fun bubble(color: Int, big: Float, small: Float, fromUser: Boolean) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadii = if (fromUser)
                floatArrayOf(big, big, big, big, small, small, big, big)
            else floatArrayOf(big, big, big, big, big, big, small, small)
        }
}
