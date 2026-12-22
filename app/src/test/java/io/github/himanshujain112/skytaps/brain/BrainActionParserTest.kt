// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainActionParserTest {
    @Test fun parsesFencedAndThinkTaggedJson() {
        val raw = """
            <think>need to open settings</think>
            ```json
            {"thought":"Opening settings","plan":["Open Settings","Verify"],"step_index":1,"total_steps":2,"user_update":"Settings khol raha hoon","action":{"type":"open_app","app":"Settings"}}
            ```
        """.trimIndent()
        val parsed = BrainActionParser.parseStepReply(raw)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.plan.size)
        assertEquals(1, parsed.stepIndex)
        assertTrue(parsed.action is BrainAction.OpenApp)
        assertEquals("Settings", (parsed.action as BrainAction.OpenApp).appName)
    }

    @Test fun wrapsConfirmedActions() {
        val raw = """{"thought":"pay","confirm":true,"confirm_reason":"Confirm payment","action":{"type":"tap_text","text":"Pay"}}"""
        val parsed = BrainActionParser.parseStepReply(raw)
        assertNotNull(parsed)
        assertTrue(parsed!!.action is BrainAction.NeedsConfirm)
    }

    @Test fun parsesVisionCoordinates() {
        val raw = """{"found":true,"nx":500,"ny":250,"label":"Search"}"""
        val res = BrainActionParser.parseVisionCoords(raw, 1080, 2400)
        assertNotNull(res)
        assertEquals(540, res!!.first)
        assertEquals(600, res.second)
        assertEquals("Search", res.third)
    }

    @Test fun rejectsInvalidJsonSafely() {
        assertNull(BrainActionParser.parseStepReply("not json at all"))
        assertNull(BrainActionParser.parseVisionCoords("""{"found":false}""", 1080, 2400))
    }
}
