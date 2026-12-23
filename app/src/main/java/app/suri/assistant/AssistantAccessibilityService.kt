package app.suri.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Accessibility layer: global back/home/recents, paste, and (Phase 2) reading
 * the visible screen and tapping / typing / swiping on it. Everything stays
 * on the phone. Call the screen functions from a worker thread, never the UI thread.
 */
class AssistantAccessibilityService : AccessibilityService() {

    /** A frozen view of the screen: [elems] and the real nodes behind them. */
    class Snap(val elems: List<Elem>, val nodes: List<AccessibilityNodeInfo>,
               val w: Int, val h: Int, val pkg: String)

    companion object {
        @JvmStatic
        var instance: AssistantAccessibilityService? = null
            private set

        fun performGlobal(action: Int): Boolean =
            instance?.performGlobalAction(action) ?: false

        const val BACK = AccessibilityService.GLOBAL_ACTION_BACK
        const val HOME = AccessibilityService.GLOBAL_ACTION_HOME
        const val RECENTS = AccessibilityService.GLOBAL_ACTION_RECENTS

        /** Paste clipboard into the focused editable node (best effort). */
        fun pasteIntoFocused(): Boolean {
            val root = instance?.rootInActiveWindow ?: return false
            val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findEditable(root) ?: return false
            return target.performAction(
                AccessibilityNodeInfo.ACTION_PASTE)
        }

        private fun findEditable(node: AccessibilityNodeInfo):
                AccessibilityNodeInfo? {
            if (node.isEditable && node.isFocused) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val found = findEditable(child)
                if (found != null) return found
            }
            return null
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.
                                      AccessibilityEvent?) {
        // nothing is recorded; the screen is read only when you ask
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    // ---- reading the screen ----------------------------------------------------
    private fun screenSize(): Pair<Int, Int> {
        val m = resources.displayMetrics
        return m.widthPixels to m.heightPixels
    }

    /** True when SURI itself is what's on screen. */
    fun suriInFront(): Boolean = rootInActiveWindow?.packageName?.toString() == packageName

    fun snapshot(): Snap? {
        val root = rootInActiveWindow ?: return null
        val (w, h) = screenSize()
        val elems = ArrayList<Elem>()
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val seen = HashSet<String>()
        fun walk(n: AccessibilityNodeInfo, clickAncestor: AccessibilityNodeInfo?, depth: Int) {
            if (depth > 60 || !n.isVisibleToUser) return
            val ca = if (n.isClickable) n else clickAncestor
            // visible text, else description; the view id only names things you can act on
            val label = (n.text?.toString()?.takeIf { it.isNotBlank() }
                ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                ?: (if (ca != null || n.isEditable)
                    n.viewIdResourceName?.substringAfter('/')?.replace('_', ' ') else null)
                ?: "").trim().take(80)
            val act = ca ?: n
            if (label.isNotEmpty() || ca != null || n.isEditable) {
                val r = Rect()
                act.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0 && seen.add("$label@$r")) {
                    elems.add(Elem(elems.size, label, n.className?.toString() ?: "",
                        r.left, r.top, r.right, r.bottom,
                        ca != null, n.isEditable))
                    nodes.add(act)
                }
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                walk(c, ca, depth + 1)
            }
        }
        walk(root, null, 0)
        return Snap(elems, nodes, w, h, root.packageName?.toString() ?: "")
    }

    /** Colour-name lookup for elements, from a real screenshot (Android 11+). */
    fun colorLookup(snap: Snap): ((Elem) -> String?)? {
        if (Build.VERSION.SDK_INT < 30) return null
        val latch = CountDownLatch(1)
        var bmp: Bitmap? = null
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, Executors.newSingleThreadExecutor(),
                object : TakeScreenshotCallback {
                    override fun onSuccess(r: ScreenshotResult) {
                        try {
                            val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                            bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            hw?.recycle()
                            r.hardwareBuffer.close()
                        } catch (e: Throwable) { }
                        latch.countDown()
                    }
                    override fun onFailure(code: Int) { latch.countDown() }
                })
        } catch (e: Throwable) { return null }
        if (!latch.await(4, TimeUnit.SECONDS)) return null
        val b = bmp ?: return null
        val sx = b.width.toFloat() / snap.w
        val sy = b.height.toFloat() / snap.h
        return { e ->
            val px = ArrayList<Int>()
            for (i in 1..6) for (j in 1..6) {
                val x = ((e.l + (e.r - e.l) * i / 7) * sx).toInt().coerceIn(0, b.width - 1)
                val y = ((e.t + (e.b - e.t) * j / 7) * sy).toInt().coerceIn(0, b.height - 1)
                px.add(b.getPixel(x, y))
            }
            ScreenLogic.dominantColor(px.toIntArray())
        }
    }

    // ---- acting on the screen --------------------------------------------------
    fun tap(snap: Snap, e: Elem, long: Boolean): Boolean {
        val node = snap.nodes.getOrNull(e.index) ?: return false
        val ok = node.performAction(
            if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK)
        if (ok) return true
        return gesture(listOf(e.cx.toFloat() to e.cy.toFloat()), if (long) 700L else 60L)
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: firstEditable(root)
            ?: return false
        val cur = if (target.isShowingHintText) "" else target.text?.toString() ?: ""
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, cur + text)
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    /** Type into a specific element (focus it first). */
    fun typeAt(snap: Snap, e: Elem, text: String): Boolean {
        val node = snap.nodes.getOrNull(e.index) ?: return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val cur = if (node.isShowingHintText) "" else node.text?.toString() ?: ""
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, cur + text)
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    private fun firstEditable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (n.isEditable && n.isVisibleToUser) return n
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            firstEditable(c)?.let { return it }
        }
        return null
    }

    /** [dir] is where the finger moves. */
    fun swipe(dir: String): Boolean {
        val (w, h) = screenSize()
        val cx = w / 2f
        val cy = h / 2f
        val pts = when (dir) {
            "up" -> listOf(cx to h * 0.75f, cx to h * 0.25f)
            "down" -> listOf(cx to h * 0.25f, cx to h * 0.75f)
            "left" -> listOf(w * 0.8f to cy, w * 0.2f to cy)
            "right" -> listOf(w * 0.2f to cy, w * 0.8f to cy)
            else -> return false
        }
        return gesture(pts, 300L)
    }

    private fun gesture(pts: List<Pair<Float, Float>>, durMs: Long): Boolean {
        val path = Path()
        path.moveTo(pts[0].first, pts[0].second)
        if (pts.size > 1) path.lineTo(pts[1].first, pts[1].second)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durMs)).build()
        val latch = CountDownLatch(1)
        var ok = false
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, Handler(Looper.getMainLooper()))
        if (!sent) return false
        latch.await(3, TimeUnit.SECONDS)
        return ok
    }
}
