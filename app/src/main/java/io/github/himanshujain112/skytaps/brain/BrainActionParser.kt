// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import org.json.JSONArray
import org.json.JSONObject

/** Parses streaming or complete LLM responses into structured AgentStepReply safely. */
object BrainActionParser {
    fun extractJsonObject(raw: String): JSONObject? {
        var cleaned = raw
            .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
            .trim()
        cleaned = cleaned
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val slice = cleaned.substring(start, end + 1)
        return runCatching { JSONObject(slice) }.getOrNull()
    }

    fun parseStepReply(raw: String): AgentStepReply? {
        val obj = extractJsonObject(raw) ?: return null
        val thought = obj.optString("thought").trim()
        val plan = parsePlan(obj.optJSONArray("plan"))
        val stepIndex = obj.optInt("step_index", 0)
        val totalSteps = obj.optInt("total_steps", plan.size)
        val userUpdate = obj.optString("user_update").trim()
        val needsConfirm = obj.optBoolean("confirm", false)
        val confirmReason = obj.optString("confirm_reason").trim()

        val actionObj = obj.optJSONObject("action") ?: obj
        val parsedAction = parseAction(actionObj, thought) ?: return null
        val finalAction = if (needsConfirm && parsedAction !is BrainAction.Done && parsedAction !is BrainAction.AskUser) {
            BrainAction.NeedsConfirm(
                reason = confirmReason.ifBlank { "Please confirm this action / कृपया इस एक्शन की पुष्टि करें" },
                action = parsedAction
            )
        } else parsedAction

        return AgentStepReply(
            thought = thought,
            plan = plan,
            stepIndex = stepIndex,
            totalSteps = totalSteps,
            action = finalAction,
            userUpdate = userUpdate
        )
    }

    private fun parsePlan(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotBlank()) add(item)
            }
        }.take(15)
    }

    private fun parseAction(obj: JSONObject, thought: String): BrainAction? {
        return when (obj.optString("type").trim().lowercase()) {
            "open_app", "open", "launch" -> {
                val name = obj.optString("app").ifBlank { obj.optString("name") }.ifBlank { obj.optString("text") }.trim()
                if (name.isBlank()) null else BrainAction.OpenApp(name, thought)
            }
            "tap_text", "tap" -> {
                val text = obj.optString("text").ifBlank { obj.optString("label") }.trim()
                if (text.isNotBlank()) BrainAction.TapText(text, thought)
                else if (obj.has("x") && obj.has("y")) {
                    BrainAction.TapCoords(obj.optInt("x"), obj.optInt("y"), obj.optString("label"), thought)
                } else null
            }
            "tap_desc", "tap_description" -> {
                val desc = obj.optString("desc").ifBlank { obj.optString("description") }.ifBlank { obj.optString("text") }.trim()
                if (desc.isBlank()) null else BrainAction.TapDesc(desc, thought)
            }
            "tap_coords", "click_coords", "tap_xy" -> {
                if (!obj.has("x") || !obj.has("y")) null
                else BrainAction.TapCoords(obj.optInt("x"), obj.optInt("y"), obj.optString("label"), thought)
            }
            "long_press", "hold" -> {
                BrainAction.LongPress(
                    x = obj.optInt("x", -1),
                    y = obj.optInt("y", -1),
                    text = obj.optString("text").ifBlank { obj.optString("label") }.trim(),
                    thought = thought
                )
            }
            "type_text", "type", "input" -> {
                val text = obj.optString("text")
                BrainAction.TypeText(
                    text = text,
                    submit = obj.optBoolean("submit", false),
                    target = obj.optString("target").trim(),
                    thought = thought
                )
            }
            "clear_text", "clear" -> BrainAction.ClearText(obj.optString("target").trim(), thought)
            "scroll_up", "up" -> BrainAction.Scroll("up", thought)
            "scroll_down", "down" -> BrainAction.Scroll("down", thought)
            "scroll" -> BrainAction.Scroll(obj.optString("direction", "down").ifBlank { "down" }, thought)
            "swipe" -> BrainAction.Swipe(
                x1 = obj.optInt("x1", 540),
                y1 = obj.optInt("y1", 1600),
                x2 = obj.optInt("x2", 540),
                y2 = obj.optInt("y2", 600),
                durationMs = obj.optLong("duration_ms", 350L).coerceIn(120L, 1800L),
                thought = thought
            )
            "back" -> BrainAction.PressKey("back", thought)
            "home" -> BrainAction.PressKey("home", thought)
            "recents" -> BrainAction.PressKey("recents", thought)
            "notifications" -> BrainAction.PressKey("notifications", thought)
            "quick_settings" -> BrainAction.PressKey("quick_settings", thought)
            "press_enter", "enter" -> BrainAction.PressKey("enter", thought)
            "search" -> BrainAction.PressKey("search", thought)
            "press_key", "key" -> BrainAction.PressKey(obj.optString("key", "back"), thought)
            "wait", "sleep" -> BrainAction.Wait(obj.optLong("ms", 1000L).coerceIn(200L, 5000L), thought)
            "screenshot" -> BrainAction.Screenshot(thought)
            "read_screen", "observe" -> BrainAction.ReadScreen(thought)
            "find_element", "find" -> BrainAction.FindElement(obj.optString("query").ifBlank { obj.optString("text") }, thought)
            "done", "finish", "complete" -> BrainAction.Done(
                message = obj.optString("message").ifBlank { obj.optString("result") }.ifBlank { "Done!" },
                thought = thought
            )
            "ask_user", "ask" -> BrainAction.AskUser(
                question = obj.optString("question").ifBlank { obj.optString("message") }.ifBlank { "Please help on this screen." },
                thought = thought
            )
            else -> null
        }
    }

    fun parseVisionCoords(raw: String, screenWidth: Int, screenHeight: Int): Triple<Int, Int, String>? {
        val obj = extractJsonObject(raw) ?: return null
        if (!obj.optBoolean("found", false)) return null
        val nx = obj.optInt("nx", -1)
        val ny = obj.optInt("ny", -1)
        if (nx !in 0..1000 || ny !in 0..1000) return null
        val x = (nx / 1000f * screenWidth).toInt().coerceIn(1, (screenWidth - 1).coerceAtLeast(1))
        val y = (ny / 1000f * screenHeight).toInt().coerceIn(1, (screenHeight - 1).coerceAtLeast(1))
        return Triple(x, y, obj.optString("label").ifBlank { "target" })
    }
}
