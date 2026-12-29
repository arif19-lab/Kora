package com.example.kora.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class FreeTtsReadoutTest {
    private fun notice(pkg: String, title: String, text: String, messages: List<String> = emptyList()) =
        SavedNotice("k", pkg, title, text, messages, 1L, ongoing = false)

    @Test
    fun messagingReadsOnlyNewestMessageWithAppName() {
        val n = notice("com.whatsapp", "Rahim", "Rahim: old\nRahim: aso?", listOf("Rahim: old", "Rahim: aso?"))
        assertEquals("From WhatsApp. Rahim: aso?", KoraProactiveNotifier.buildSpeakText("WhatsApp", n))
    }

    @Test
    fun groupTitlePrependedWhenMissingFromMessage() {
        val n = notice("com.whatsapp", "Family", "Rahim: hi", listOf("Rahim: hi"))
        assertEquals("From WhatsApp. Family. Rahim: hi", KoraProactiveNotifier.buildSpeakText("WhatsApp", n))
    }

    @Test
    fun plainNotificationUsesTitleAndText() {
        val n = notice("com.facebook.orca", "Emran Hossain", "hi")
        assertEquals("From Messenger. Emran Hossain. hi", KoraProactiveNotifier.buildSpeakText("Messenger", n))
    }

    @Test
    fun titleEqualToAppNameIsNotRepeated() {
        val n = notice("org.telegram.messenger", "Telegram", "code 123")
        assertEquals("From Telegram. code 123", KoraProactiveNotifier.buildSpeakText("Telegram", n))
    }

    @Test
    fun emptyBodyStillNamesApp() {
        val n = notice("com.example.app", "", "")
        assertEquals("From app", KoraProactiveNotifier.buildSpeakText("", n))
    }

    @Test
    fun longTextIsCapped() {
        val n = notice("com.whatsapp", "Rahim", "x".repeat(400))
        val out = KoraProactiveNotifier.buildSpeakText("WhatsApp", n)
        assertEquals("From WhatsApp. ".length + 220, out.length)
    }

    @Test
    fun extractLinesUsesEachChatMessage() {
        val n = notice("com.whatsapp", "Family", "joined", listOf("Rahim: hi", "Ma: khete aso"))
        assertEquals(listOf("Rahim: hi", "Ma: khete aso"), KoraProactiveNotifier.extractLines(n))
    }

    @Test
    fun extractLinesUsesTitleAndTextForPlainNotifications() {
        val n = notice("com.bkash", "bKash", "Payment received")
        assertEquals(listOf("bKash: Payment received"), KoraProactiveNotifier.extractLines(n))
    }

    @Test
    fun fallbackSummaryListsSendersAndLatest() {
        val lines = listOf("Rahim: aso?", "Rahim: tui koi?", "Ma: khete aso", "Rahim: call dio")
        assertEquals(
            "From WhatsApp. 4 messages from Rahim, Ma. Latest: Rahim: call dio",
            KoraProactiveNotifier.buildFallbackSummary("WhatsApp", lines),
        )
    }

    @Test
    fun singleSpeechKeepsFromAppFormat() {
        val n = notice("com.whatsapp", "Rahim", "aso?")
        assertEquals(
            "From WhatsApp. Rahim. aso?",
            KoraProactiveNotifier.buildSingleSpeech("WhatsApp", listOf(n), "Rahim: aso?"),
        )
    }
}
