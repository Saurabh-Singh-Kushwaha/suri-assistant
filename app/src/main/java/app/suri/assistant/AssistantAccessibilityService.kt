package app.suri.assistant

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Accessibility layer — the parts Termux physically cannot do:
 * global back / home / recents, and pasting the clipboard into whatever
 * text field is focused (the "paste the code into Termux" ask).
 */
class AssistantAccessibilityService : AccessibilityService() {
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
        // only global actions + paste are needed; no event processing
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
}
