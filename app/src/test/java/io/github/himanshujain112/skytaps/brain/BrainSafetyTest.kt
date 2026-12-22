// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainSafetyTest {
    private val settingsScreen = ScreenSnapshot(
        packageName = "com.android.settings",
        windowTitle = "Settings",
        width = 1080,
        height = 2400,
        nodes = emptyList()
    )

    private val chromeScreen = ScreenSnapshot(
        packageName = "com.android.chrome",
        windowTitle = "Chrome",
        width = 1080,
        height = 2400,
        nodes = listOf(
            UiNodeSnapshot(0, "Search", "Search", "", "com.android.chrome:id/url_bar", "android.widget.EditText",
                50, 100, 1000, 200, true, false, true, false, false, false, true, false)
        )
    )

    @Test fun paymentActionsAlwaysRequireConfirmation() {
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Pay Now"), null).decision)
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Paise bhejo"), null).decision)
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Place Order"), null).decision)
    }

    @Test fun deleteActionsAlwaysRequireConfirmation() {
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Delete"), null).decision)
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Uninstall"), null).decision)
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Hatao"), null).decision)
    }

    @Test fun sendPostActionsAlwaysRequireConfirmation() {
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Send"), null).decision)
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Post karo"), null).decision)
    }

    @Test fun securitySettingsChangesAlwaysRequireConfirmation() {
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Screen lock"), settingsScreen).decision)
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("USB debugging"), settingsScreen).decision)
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TapText("Factory reset"), settingsScreen).decision)
    }

    @Test fun passwordAndOtpAreNeverAutoEnteredOrCleared() {
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TypeText("123456", target = "OTP"), null).decision)
        assertEquals(BrainSafetyDecision.CONFIRM, BrainSafety.evaluate(BrainAction.TypeText("secret", target = "Password"), null).decision)
        assertEquals(BrainSafetyDecision.BLOCK, BrainSafety.evaluate(BrainAction.ClearText("OTP"), null).decision)
        assertTrue(BrainSafety.isSensitiveText("Enter OTP"))
        assertTrue(BrainSafety.isSensitiveText("पासवर्ड डालें"))
    }

    @Test fun safeSearchAndNavigationRunImmediately() {
        assertEquals(BrainSafetyDecision.RUN, BrainSafety.evaluate(BrainAction.OpenApp("Settings"), null).decision)
        assertEquals(BrainSafetyDecision.RUN, BrainSafety.evaluate(BrainAction.TapText("Search"), chromeScreen).decision)
        assertEquals(BrainSafetyDecision.RUN, BrainSafety.evaluate(BrainAction.TypeText("https://m.youtube.com", true, "url_bar"), chromeScreen).decision)
        assertEquals(BrainSafetyDecision.RUN, BrainSafety.evaluate(BrainAction.PressKey("back"), chromeScreen).decision)
    }

    @Test fun secretsAreRedactedFromLogsAndHistory() {
        val redacted = BrainSafety.redactSecrets("Bearer sk-abcdefghijk123456 OTP: 482910")
        assertFalse(redacted.contains("abcdefghijk123456"))
        assertFalse(redacted.contains("482910"))
    }
}
