// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainLanguageTest {
    @Test fun detectsHindiHinglishAndEnglish() {
        assertEquals(BrainLanguage.DetectedLang.HINDI, BrainLanguage.detectLanguage("सेटिंग्स खोलो"))
        assertEquals(BrainLanguage.DetectedLang.HINGLISH, BrainLanguage.detectLanguage("Settings kholo"))
        assertEquals(BrainLanguage.DetectedLang.ENGLISH, BrainLanguage.detectLanguage("Open Settings"))
    }

    @Test fun detectsStopWordsInAllLanguages() {
        assertTrue(BrainLanguage.isStopCommand("stop"))
        assertTrue(BrainLanguage.isStopCommand("ruko"))
        assertTrue(BrainLanguage.isStopCommand("band karo"))
        assertTrue(BrainLanguage.isStopCommand("रुको"))
        assertFalse(BrainLanguage.isStopCommand("open youtube"))
    }

    @Test fun detectsTopicOnlyForPromptWriterMode() {
        assertTrue(BrainLanguage.looksLikeTopicOnly("Sidhu Kanhu history"))
        assertFalse(BrainLanguage.looksLikeTopicOnly("Chrome me YouTube kholo"))
        assertFalse(BrainLanguage.looksLikeTopicOnly("Open Settings"))
    }

    @Test fun parsesTest1SettingsKholoShortcut() {
        val actions = BrainLanguage.parseFastShortcut("Settings kholo")
        assertNotNull(actions)
        assertEquals(1, actions!!.size)
        val open = actions.first() as BrainAction.OpenApp
        assertEquals("Settings", open.appName)
    }

    @Test fun parsesTest2ChromeYouTubeSidhuKanhuShortcut() {
        val actions = BrainLanguage.parseFastShortcut("Chrome me YouTube kholo aur Sidhu Kanhu search karo")
        assertNotNull(actions)
        assertTrue(actions!!.size >= 5)
        assertTrue(actions.first() is BrainAction.OpenApp)
        assertEquals("Chrome", (actions.first() as BrainAction.OpenApp).appName)
        assertTrue(actions.any { it is BrainAction.TypeText && it.text.contains("youtube", ignoreCase = true) })
        assertTrue(actions.any { it is BrainAction.TypeText && it.text.equals("Sidhu Kanhu", ignoreCase = true) })
    }
}
