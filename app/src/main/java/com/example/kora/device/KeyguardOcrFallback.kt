package com.example.kora.device

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Visual Text Prompt Fallback:
 * Scans Accessibility node text and contentDescription for common OEM unlock prompt keywords
 * ("PIN", "Password", "Use Password", "Unlock") on custom ROMs where View IDs are obfuscated.
 */
internal object KeyguardOcrFallback {

    private val UNLOCK_PROMPT_KEYWORDS = listOf(
        "pin", "password", "use pin", "use password", "enter pin", "enter password",
        "unlock", "pattern", "passcode",
    )

    fun findUnlockPromptTarget(root: AccessibilityNodeInfo, windowBounds: Rect): Pair<Int, Int>? {
        if (windowBounds.right <= windowBounds.left || windowBounds.bottom <= windowBounds.top) return null
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40) return
            if (n.isVisibleToUser && n.isEnabled) {
                val text = n.text?.toString()?.lowercase().orEmpty()
                val desc = n.contentDescription?.toString()?.lowercase().orEmpty()
                val matched = UNLOCK_PROMPT_KEYWORDS.any { kw -> kw in text || kw in desc }
                if (matched && (n.isClickable || n.isFocusable)) {
                    val b = Rect()
                    n.getBoundsInScreen(b)
                    if (b.right > b.left && b.bottom > b.top && windowBounds.contains(b)) {
                        candidates += n
                    }
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { visit(it, depth + 1) }
            }
        }
        visit(root, 0)

        val best = candidates.maxByOrNull { n ->
            val b = Rect()
            n.getBoundsInScreen(b)
            b.width() * b.height()
        } ?: return null

        val rect = Rect()
        best.getBoundsInScreen(rect)
        if (rect.right <= rect.left || rect.bottom <= rect.top) return null
        return (rect.left + rect.right) / 2 to (rect.top + rect.bottom) / 2
    }
}
