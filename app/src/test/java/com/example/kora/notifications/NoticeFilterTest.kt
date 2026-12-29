package com.example.kora.notifications

import android.app.Notification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeFilterTest {
    private fun worth(
        title: String,
        text: String,
        messages: List<String> = emptyList(),
        category: String? = null,
        flags: Int = 0,
        hasProgress: Boolean = false,
    ) = NoticeFilter.isWorthReading(title, text, messages, category, flags, hasProgress)

    @Test
    fun realMessagesAreWorthReading() {
        assertTrue(worth("Rahim", "aso?"))
        assertTrue(worth("bKash", "Payment received 500 Taka"))
        assertTrue(worth("Family", "Rahim: hi\nMa: khete aso", listOf("Rahim: hi", "Ma: khete aso")))
    }

    @Test
    fun chatLineDoneIsStillRead() {
        assertTrue(worth("Rahim", "Done", listOf("Done")))
    }

    @Test
    fun progressAndLoadingAreSkipped() {
        assertFalse(worth("Update", "Downloading update 45%"))
        assertFalse(worth("Gallery", "45%"))
        assertFalse(worth("Sync", "2 of 5"))
        assertFalse(worth("Rahim", "Processing…"))
        assertFalse(worth("Video", "Uploading 00:12"))
        assertFalse(worth("Rahim", "Please wait"))
        assertFalse(worth("Processing", "3 files"))
        assertFalse(worth("Rahim", "Tap to cancel"))
    }

    @Test
    fun zeroedProgressExtrasAreNotProgress() {
        // Messenger ships progress=0, max=0, indeterminate=false on normal chat messages.
        assertFalse(NoticeFilter.isShowingProgress(progress = 0, progressMax = 0, indeterminate = false))
        assertTrue(NoticeFilter.isShowingProgress(progress = 45, progressMax = 100, indeterminate = false))
        assertTrue(NoticeFilter.isShowingProgress(progress = 0, progressMax = 0, indeterminate = true))
    }

    @Test
    fun progressExtrasAndNoiseCategoriesAreSkipped() {
        assertFalse(worth("Update", "Installing", hasProgress = true))
        assertFalse(worth("Music", "Song name", category = Notification.CATEGORY_TRANSPORT))
        assertFalse(worth("Steps", "4500", category = Notification.CATEGORY_STATUS))
        assertFalse(worth("Offer", "Big deal", category = Notification.CATEGORY_PROMO))
    }

    @Test
    fun summaryAndForegroundNotificationsAreSkipped() {
        assertFalse(worth("Family", "2 messages", flags = Notification.FLAG_GROUP_SUMMARY))
        assertFalse(worth("Kora", "Listening", flags = Notification.FLAG_FOREGROUND_SERVICE))
    }

    @Test
    fun promosAreSkippedButRealAlertsAreNot() {
        assertFalse(worth("Theme Store", "Mega Sale - 50% off today only"))
        assertFalse(worth("Shop", "Buy now and get free delivery"))
        assertTrue(worth("bKash", "Cashback received 20 Taka"))
    }

    @Test
    fun statusOnlyTitlesAreSkipped() {
        assertFalse(worth("Done", ""))
        assertFalse(worth("Download complete", "Tap to open"))
        assertFalse(worth("Rahim", "Loading...", listOf("Loading...")))
    }
}
