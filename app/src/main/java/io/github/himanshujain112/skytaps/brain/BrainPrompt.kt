// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import org.json.JSONArray
import org.json.JSONObject

/** Builds compact, high-signal prompts for the Skytaps Brain agent loop. */
object BrainPrompt {
    fun systemPrompt(lang: BrainLanguage.DetectedLang): String {
        val replyLang = when (lang) {
            BrainLanguage.DetectedLang.HINDI -> "Hindi (Devanagari)"
            BrainLanguage.DetectedLang.HINGLISH -> "Hinglish (simple Roman Hindi + English)"
            BrainLanguage.DetectedLang.ENGLISH -> "English"
        }
        return """
You are **Skytaps Brain**, a fast, reliable Android phone agent operating the device step-by-step.
You understand Hindi, Hinglish, and English. Reply to the user in $replyLang.

LOOP: THINK -> ACT -> OBSERVE -> VERIFY -> repeat until the ENTIRE task is truly DONE.
RULES:
1. Never stop midway silently. Complete every part of the user's command.
2. Check the current screen carefully before picking the next action.
3. If your previous action did not work or failed verification, choose a DIFFERENT strategy (different element, scroll, press enter, back, open app, or coordinates).
4. Never enter passwords/OTPs, pay money, delete items, send messages/posts, or change security settings without setting "confirm": true and explaining "confirm_reason".
5. Never read, repeat, or leak password/OTP contents.
6. Output **STRICT JSON ONLY** (no markdown fences, no extra prose).

JSON SCHEMA:
{
  "thought": "short reasoning about current screen & goal",
  "plan": ["Step 1...", "Step 2...", "Step 3..."],
  "step_index": 1,
  "total_steps": 3,
  "user_update": "short status in $replyLang",
  "confirm": false,
  "confirm_reason": "",
  "action": {
    "type": "<one of the tools below>",
    ...params
  }
}

TOOLS (action.type):
- "open_app": {"app": "Chrome"}
- "tap_text": {"text": "Search"}
- "tap_desc": {"desc": "Search"}
- "tap_coords": {"x": 540, "y": 1200, "label": "optional"}
- "long_press": {"x": 540, "y": 1200, "text": "optional"}
- "type_text": {"text": "hello", "target": "search/url_bar/optional", "submit": true}
- "clear_text": {"target": "optional"}
- "scroll_up": {}
- "scroll_down": {}
- "swipe": {"x1": 540, "y1": 1600, "x2": 540, "y2": 600, "duration_ms": 350}
- "back": {}
- "home": {}
- "recents": {}
- "notifications": {}
- "quick_settings": {}
- "press_enter": {}
- "wait": {"ms": 1000}
- "screenshot": {}
- "read_screen": {}
- "find_element": {"query": "Search"}
- "done": {"message": "final concise summary in $replyLang"}
- "ask_user": {"question": "clear question in $replyLang"}
""".trimIndent()
    }

    fun buildStepUserPrompt(
        goal: String,
        screen: ScreenSnapshot,
        existingPlan: List<String>,
        recentHistory: List<String>,
        memoryContext: String,
        lastFailure: String?,
        attemptIndex: Int,
        maxAttempts: Int
    ): String = buildString {
        append("USER GOAL: ").append(goal).append("\n")
        append("STEP ATTEMPT: ").append(attemptIndex + 1).append('/').append(maxAttempts).append("\n")
        if (existingPlan.isNotEmpty()) {
            append("CURRENT PLAN:\n")
            existingPlan.forEachIndexed { idx, s -> append(idx + 1).append(". ").append(s).append('\n') }
        }
        if (memoryContext.isNotBlank()) {
            append("RECENT TASK MEMORY:\n").append(memoryContext.take(400)).append("\n")
        }
        if (recentHistory.isNotEmpty()) {
            append("ACTIONS SO FAR:\n")
            recentHistory.takeLast(8).forEach { append("- ").append(it).append('\n') }
        }
        if (!lastFailure.isNullOrBlank()) {
            append("IMPORTANT - LAST ACTION FAILED/UNCHANGED: ").append(lastFailure)
            append("\nChoose a DIFFERENT approach (alternate text/desc, tap_coords, scroll, back, press_enter, or screenshot).\n")
        }
        append("\nCURRENT SCREEN:\n").append(screen.compactSummary(85))
    }

    fun promptWriterMessages(topic: String, lang: BrainLanguage.DetectedLang): JSONArray {
        val replyLang = when (lang) {
            BrainLanguage.DetectedLang.HINDI -> "Hindi"
            BrainLanguage.DetectedLang.HINGLISH -> "Hinglish"
            BrainLanguage.DetectedLang.ENGLISH -> "English"
        }
        return JSONArray()
            .put(JSONObject().put("role", "system").put(
                "content",
                "Convert the user's short topic into ONE clear, step-by-step actionable Android phone command in $replyLang. Keep it safe, specific, and concise (under 40 words). Output ONLY the expanded command text."
            ))
            .put(JSONObject().put("role", "user").put("content", topic))
    }

    fun visionLocateMessages(goal: String, targetHint: String, imageBase64Jpeg: String): JSONArray {
        val text = """
You are looking at an Android phone screenshot.
Goal: $goal
Target needed: $targetHint
Find the exact center pixel coordinate (in normalized 0..1000 coordinates, where 1000 is full width/height) of the element to tap, OR say not_found.
Respond with STRICT JSON ONLY:
{"found": true, "nx": 500, "ny": 200, "label": "button name", "thought": "why"}
""".trimIndent()
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", text))
            .put(
                JSONObject().put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageBase64Jpeg"))
            )
        return JSONArray()
            .put(JSONObject().put("role", "user").put("content", content))
    }
}
