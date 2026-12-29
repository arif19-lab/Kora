package com.example.kora.notifications

import android.app.Notification

/**
 * Minimal structural guard for notifications. Content-level filtering (ads, loading,
 * status noise, etc.) is handled by Gemini Decision 2 in Decision2Client.isWorthReading().
 */
internal object NoticeFilter {
    private val NOISE_CATEGORIES = setOf(
        Notification.CATEGORY_PROGRESS,
        Notification.CATEGORY_SERVICE,
        Notification.CATEGORY_TRANSPORT,
        Notification.CATEGORY_STOPWATCH,
        Notification.CATEGORY_NAVIGATION,
        Notification.CATEGORY_SYSTEM,
    )

    fun isWorthReading(
        title: String,
        text: String,
        messages: List<String>,
        category: String?,
        flags: Int,
        hasProgress: Boolean,
    ): Boolean {
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return false
        if (hasProgress || category in NOISE_CATEGORIES) return false
        return messages.isNotEmpty() || title.isNotBlank() || text.isNotBlank()
    }

    /** Messenger and some apps bundle progress extras at 0/0 by default. */
    fun isShowingProgress(progress: Int, progressMax: Int, indeterminate: Boolean): Boolean =
        indeterminate || (progressMax > 0 && progress in 0..progressMax)
}
