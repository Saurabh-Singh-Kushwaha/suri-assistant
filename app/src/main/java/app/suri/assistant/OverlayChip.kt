package app.suri.assistant

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * A tiny non-interactive chip drawn over every app while S.U.R.I.
 * listens / thinks — the "assistant without opening the app" feedback.
 */
class OverlayChip(private val ctx: android.content.Context) {
    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)
    private var view: TextView? = null
    private val main = Handler(Looper.getMainLooper())

    /** Safe to call from any thread: window changes run on the main thread. */
    fun show(text: String) { main.post { showNow(text) } }

    fun hide() { main.post { hideNow() } }

    @SuppressLint("InflateParams")
    private fun showNow(text: String) {
        hideNow()
        val tv = TextView(ctx)
        tv.text = text
        tv.textSize = 15f
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.setTextColor(Color.WHITE)
        val bg = GradientDrawable()
        bg.setColor(0xEE101418.toInt())
        bg.cornerRadius = 40f
        tv.setPadding(36, 22, 36, 22)
        tv.background = bg
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.y = 80
        try {
            wm.addView(tv, params)
            view = tv
        } catch (e: Exception) {
            view = null
        }
    }

    private fun hideNow() {
        view?.let {
            try { wm.removeView(it) } catch (e: Exception) { /* gone */ }
        }
        view = null
    }
}
