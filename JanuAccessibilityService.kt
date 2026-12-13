package ai.janu.app.access

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

data class ScreenItem(val role: String, val text: String, val tappable: Boolean)

data class ScreenSnapshot(val app: String, val items: List<ScreenItem>) {
    fun toReadableText(): String = buildString {
        appendLine("App: $app")
        items.forEach { appendLine("- [${it.role}${if (it.tappable) ", tappable" else ""}] ${it.text}".trimEnd()) }
    }
}

/**
 * Reads the visible screen only when JANU asks (the user said so, or a confirmed task step). It listens to no content events,
 * never stores snapshots, hides password fields, and cannot see apps that block screen reading (FLAG_SECURE). It does not try to.
 */
class JanuAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { if (instance === this) instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* intentionally empty: JANU reads on request only */ }
    override fun onInterrupt() {}

    fun snapshot(maxItems: Int = 1200): ScreenSnapshot? {
        val root = rootInActiveWindow ?: return null
        return try {
            val out = ArrayList<ScreenItem>()
            walk(root, out, maxItems)
            ScreenSnapshot(root.packageName?.toString().orEmpty(), out).takeIf { out.isNotEmpty() }
        } finally { if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") root.recycle() }
    }

    /** Taps the first visible element whose text matches. Callers must have the user's confirmation. */
    fun clickByLabel(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        try {
            for (n in root.findAccessibilityNodeInfosByText(label)) {
                if (n.isPassword) continue
                var cur: AccessibilityNodeInfo? = n
                while (cur != null && !cur.isClickable) cur = cur.parent
                if (cur != null && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            return false
        } finally { if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") root.recycle() }
    }

    private fun walk(n: AccessibilityNodeInfo?, out: MutableList<ScreenItem>, limit: Int) {
        if (n == null || out.size >= limit || !n.isVisibleToUser) return
        val text = if (n.isPassword) "[password field hidden]" else (n.text ?: n.contentDescription)?.toString().orEmpty()
        val role = roleOf(n)
        if (text.isNotBlank() || (n.isClickable && role != "item")) out += ScreenItem(role, text.take(500), n.isClickable)
        for (i in 0 until n.childCount) {
            val c = n.getChild(i)
            walk(c, out, limit)
            if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") c?.recycle()
        }
    }

    private fun roleOf(n: AccessibilityNodeInfo): String {
        val c = n.className?.toString().orEmpty().substringAfterLast('.')
        return when {
            c.contains("Button") -> "button"
            c.contains("EditText") -> "text field"
            c.contains("CheckBox") || c.contains("Switch") || c.contains("Toggle") || c.contains("Radio") -> "toggle"
            c.contains("Image") -> "image"
            c.contains("TextView") -> "text"
            else -> "item"
        }
    }

    companion object {
        @Volatile var instance: JanuAccessibilityService? = null
            private set
    }
}
