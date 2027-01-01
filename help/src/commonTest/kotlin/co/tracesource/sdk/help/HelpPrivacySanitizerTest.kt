package co.tracesource.sdk.help

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HelpPrivacySanitizerTest {
    @Test
    fun stripsEmailsPhonesAndTokensFromLabels() {
        val raw = "Contact alice.smith@example.com or +1 (415) 555-0199 with ts_sk_secret123"
        val clean = HelpPrivacySanitizer.sanitizeText(raw)
        assertFalse(clean.contains("alice.smith"), clean)
        assertFalse(clean.contains("example.com"), clean)
        assertFalse(clean.contains("555-0199"), clean)
        assertFalse(clean.contains("ts_sk_secret123"), clean)
        assertEquals("Contact or with", clean)
    }

    @Test
    fun preservesShortUiNumbersWhileStrippingLongPhoneDigits() {
        assertEquals("Step 2 of 5", HelpPrivacySanitizer.sanitizeText("Step 2 of 5"))
        assertEquals("24h shift", HelpPrivacySanitizer.sanitizeText("24h shift"))
        val stripped = HelpPrivacySanitizer.sanitizeText("Call 0701234567 now")
        assertFalse(stripped.contains("0701234567"), stripped)
        assertEquals("Call now", stripped)
    }

    @Test
    fun capsLabelLengthAt64Chars() {
        val long = "A".repeat(120)
        val clean = HelpPrivacySanitizer.sanitizeText(long)
        assertEquals(64, clean.length)
    }

    @Test
    fun enforcesSafeTargetIds() {
        assertEquals("nav.clock_in:primary-1", HelpPrivacySanitizer.sanitizeTargetId("  nav.clock_in:primary-1 "))
        assertNull(HelpPrivacySanitizer.sanitizeTargetId(""))
        assertNull(HelpPrivacySanitizer.sanitizeTargetId("   "))
        assertNull(HelpPrivacySanitizer.sanitizeTargetId("user@example.com"))
        assertNull(HelpPrivacySanitizer.sanitizeTargetId("has spaces"))
        assertNull(HelpPrivacySanitizer.sanitizeTargetId("ts_sk_live_abc123"))
        assertNull(HelpPrivacySanitizer.sanitizeTargetId("a".repeat(65)))
    }

    @Test
    fun capsTargetsAt40AndDeduplicates() {
        val many = (1..55).map { i ->
            HelpScreenTarget(id = "target-$i", label = "Action $i", section = "Main")
        } + HelpScreenTarget(id = "target-1", label = "Duplicate")
        val clean = HelpPrivacySanitizer.sanitizeTargets(many)
        assertEquals(40, clean.size)
        assertEquals("target-1", clean.first().id)
        assertEquals("Action 1", clean.first().label)
        assertEquals("target-40", clean.last().id)
    }

    @Test
    fun stripsQueryAndPiiFromRoute() {
        val route = HelpPrivacySanitizer.sanitizeRoute("/shifts/detail?token=abc&email=user@example.com#top")
        assertEquals("/shifts/detail", route)
    }

    @Test
    fun configAndTurnToStringNeverLeakSecretsOrAnswerBodies() {
        val config = HelpConfig(siteKey = "ts_pk_super_secret_site_key", baseUrl = "https://app.tracesource.co")
        assertFalse(config.toString().contains("ts_pk_super_secret_site_key"))

        val turn = HelpTurn(
            id = "t1",
            question = "My private question about payroll",
            answer = "Sensitive answer body text",
            source = HelpAnswerSource.REMOTE_AI,
        )
        assertFalse(turn.toString().contains("payroll"))
        assertFalse(turn.toString().contains("Sensitive answer"))

        val target = HelpPrivacySanitizer.sanitizeTarget(
            HelpScreenTarget(id = "save_btn", label = "Save changes for jane@acme.io", role = "BUTTON", section = "Header"),
        )
        assertNotNull(target)
        assertEquals("button", target.role)
        assertEquals("Save changes for", target.label)
    }
}
