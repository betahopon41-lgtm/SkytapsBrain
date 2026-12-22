// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

enum class BrainLanguageMode(val code: String, val label: String) {
    AUTO("auto", "Auto (HI/EN)"),
    HINGLISH("hi-Latn", "Hinglish"),
    HINDI("hi-IN", "हिंदी"),
    ENGLISH("en-IN", "English")
}

enum class ControlBackend(val label: String) {
    NONE("Disconnected / बंद"),
    SHIZUKU("Shizuku"),
    ACCESSIBILITY("Accessibility")
}

enum class ShizukuStatus(val label: String) {
    NOT_INSTALLED("Not Installed / इंस्टॉल नहीं"),
    STOPPED("Not Running / चालू नहीं"),
    NEEDS_PERMISSION("Permission Needed / अनुमति चाहिए"),
    CONNECTED("Connected / जुड़ा हुआ")
}

enum class AgentPhase(val label: String) {
    IDLE("Ready / तैयार"),
    PLANNING("Planning / प्लान बना रहा हूँ…"),
    THINKING("Thinking / सोच रहा हूँ…"),
    ACTING("Acting / काम कर रहा हूँ…"),
    OBSERVING("Observing / स्क्रीन पढ़ रहा हूँ…"),
    VERIFYING("Verifying / जांच रहा हूँ…"),
    RETRYING("Retrying / दोबारा कोशिश…"),
    AWAITING_CONFIRM("Confirm Needed / पुष्टि करें"),
    DONE("Done / पूरा हुआ"),
    STOPPED("Stopped / रोका गया"),
    ERROR("Error / त्रुटि")
}

enum class StepStatus {
    PENDING, RUNNING, RETRYING, DONE, FAILED, SKIPPED
}

data class BrainConfig(
    val apiKey: String = "",
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = DEFAULT_MODEL,
    val visionEnabled: Boolean = true,
    val voiceReplies: Boolean = true,
    val handsFree: Boolean = false,
    val fastMode: Boolean = true,
    val promptWriterMode: Boolean = false,
    val shizukuPreferred: Boolean = true,
    val languageMode: BrainLanguageMode = BrainLanguageMode.AUTO
) {
    val sanitizedKey: String get() = sanitizeApiKey(apiKey)
    val normalizedBaseUrl: String get() = normalizeBaseUrl(baseUrl)
    val isOllamaLocal: Boolean
        get() = normalizedBaseUrl.contains(":11434") || normalizedBaseUrl.contains("ollama", ignoreCase = true)
    val hasApiConfigured: Boolean
        get() = (sanitizedKey.isNotEmpty() || isOllamaLocal) && normalizedBaseUrl.isNotBlank() && model.trim().isNotBlank()

    companion object {
        const val DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"
        const val DEFAULT_MODEL = "google/gemini-2.5-flash"

        val PRESETS = listOf(
            ApiPreset("OpenRouter", "https://openrouter.ai/api/v1", "google/gemini-2.5-flash"),
            ApiPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-flash"),
            ApiPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
            ApiPreset("Ollama", "http://192.168.1.100:11434/v1", "qwen2.5:7b")
        )

        fun sanitizeApiKey(raw: String): String =
            raw.replace("\r", "")
                .replace("\n", "")
                .replace("\t", "")
                .replace(" ", "")
                .trim()
                .removeSurrounding("\"")
                .removeSurrounding("'")

        fun normalizeBaseUrl(raw: String): String {
            var url = raw.trim().trimEnd('/')
            if (url.isEmpty()) return DEFAULT_BASE_URL
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                url = "https://$url"
            }
            return url
        }
    }
}

data class ApiPreset(
    val name: String,
    val baseUrl: String,
    val suggestedModel: String
)

data class BrainStep(
    val index: Int,
    val title: String,
    val status: StepStatus = StepStatus.PENDING,
    val detail: String = ""
)

data class TaskRecord(
    val id: String,
    val command: String,
    val expandedPrompt: String = "",
    val status: AgentPhase,
    val summary: String,
    val steps: List<BrainStep>,
    val backend: ControlBackend,
    val timestampMs: Long,
    val durationMs: Long
)

data class ConfirmationRequest(
    val id: String,
    val reason: String,
    val actionLabel: String,
    val appName: String
)

data class AgentUiState(
    val running: Boolean = false,
    val phase: AgentPhase = AgentPhase.IDLE,
    val command: String = "",
    val expandedPrompt: String = "",
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val liveMessage: String = "Ready for your command / कमांड देने के लिए तैयार",
    val thinkingPreview: String = "",
    val steps: List<BrainStep> = emptyList(),
    val backend: ControlBackend = ControlBackend.NONE,
    val confirmation: ConfirmationRequest? = null,
    val lastError: String? = null
)

data class ConnectionTestResult(
    val ok: Boolean,
    val message: String,
    val latencyMs: Long = 0L,
    val modelPreview: String = ""
)

enum class BrainSafetyDecision {
    RUN,
    CONFIRM,
    BLOCK
}

data class SafetyCheck(
    val decision: BrainSafetyDecision,
    val reason: String = ""
)

data class UiNodeSnapshot(
    val index: Int,
    val label: String,
    val description: String,
    val text: String,
    val viewId: String,
    val className: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val longClickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val focused: Boolean,
    val isPassword: Boolean
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val displayText: String
        get() = when {
            isPassword -> "[PASSWORD HIDDEN]"
            text.isNotBlank() -> text
            description.isNotBlank() -> description
            label.isNotBlank() -> label
            else -> ""
        }
}

data class ScreenSnapshot(
    val packageName: String,
    val windowTitle: String,
    val width: Int,
    val height: Int,
    val nodes: List<UiNodeSnapshot>,
    val hasPasswordField: Boolean = false,
    val capturedAtMs: Long = System.currentTimeMillis(),
    val source: ControlBackend = ControlBackend.ACCESSIBILITY
) {
    fun signature(): String = buildString {
        append(packageName).append('|').append(nodes.size).append('|')
        nodes.take(35).forEach {
            if (!it.isPassword) append(it.displayText.take(24)).append(':')
                .append(it.centerX / 20).append(',').append(it.centerY / 20).append(';')
        }
    }

    fun compactSummary(maxItems: Int = 80): String = buildString {
        append("APP: ").append(packageName)
        if (windowTitle.isNotBlank()) append(" (").append(windowTitle).append(')')
        append(" | SCREEN: ").append(width).append('x').append(height)
        append(" | SOURCE: ").append(source.name)
        if (hasPasswordField) append(" | WARNING: PASSWORD_FIELD_VISIBLE")
        append('\n')
        nodes.take(maxItems).forEach { n ->
            if (n.isPassword) {
                append('[').append(n.index).append("] PASSWORD_FIELD (hidden) @(")
                    .append(n.centerX).append(',').append(n.centerY).append(")\n")
            } else {
                val flags = buildList {
                    if (n.clickable) add("click")
                    if (n.editable) add("edit")
                    if (n.scrollable) add("scroll")
                    if (n.longClickable) add("hold")
                    if (n.checked) add("checked")
                    if (n.focused) add("focus")
                }.joinToString(",")
                append('[').append(n.index).append("] ")
                append('"').append(n.displayText.replace("\n", " ").take(80)).append('"')
                if (flags.isNotEmpty()) append(" {").append(flags).append('}')
                val shortId = n.viewId.substringAfterLast('/')
                if (shortId.isNotBlank()) append(" id=").append(shortId.take(36))
                append(" @(").append(n.centerX).append(',').append(n.centerY).append(")\n")
            }
        }
    }
}

sealed class BrainAction {
    data class OpenApp(val appName: String, val thought: String = "") : BrainAction()
    data class TapText(val text: String, val thought: String = "") : BrainAction()
    data class TapDesc(val desc: String, val thought: String = "") : BrainAction()
    data class TapCoords(val x: Int, val y: Int, val label: String = "", val thought: String = "") : BrainAction()
    data class LongPress(val x: Int, val y: Int, val text: String = "", val thought: String = "") : BrainAction()
    data class TypeText(val text: String, val submit: Boolean = false, val target: String = "", val thought: String = "") : BrainAction()
    data class ClearText(val target: String = "", val thought: String = "") : BrainAction()
    data class Scroll(val direction: String, val thought: String = "") : BrainAction()
    data class Swipe(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val durationMs: Long = 350L, val thought: String = "") : BrainAction()
    data class PressKey(val key: String, val thought: String = "") : BrainAction() // back, home, recents, notifications, quick_settings, enter, search
    data class Wait(val ms: Long = 1000L, val thought: String = "") : BrainAction()
    data class Screenshot(val thought: String = "") : BrainAction()
    data class ReadScreen(val thought: String = "") : BrainAction()
    data class FindElement(val query: String, val thought: String = "") : BrainAction()
    data class Done(val message: String, val thought: String = "") : BrainAction()
    data class AskUser(val question: String, val thought: String = "") : BrainAction()
    data class NeedsConfirm(val reason: String, val action: BrainAction) : BrainAction()
}

data class AgentStepReply(
    val thought: String,
    val plan: List<String> = emptyList(),
    val stepIndex: Int = 0,
    val totalSteps: Int = 0,
    val action: BrainAction,
    val userUpdate: String = ""
)
