// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

/**
 * Bilingual Hindi / Hinglish / English command analysis, stop-word detection,
 * prompt-writer detection, and fast zero-latency local command shortcuts.
 */
object BrainLanguage {
    enum class DetectedLang { HINDI, HINGLISH, ENGLISH }

    private val devanagari = Regex("[\\u0900-\\u097F]")
    private val hinglishWords = setOf(
        "kholo", "khol", "karo", "kar", "kro", "chalao", "search", "dhundo", "dekho",
        "bhejo", "band", "ruko", "mera", "mere", "meri", "aaj", "mein", "me", "aur",
        "phir", "fir", "niche", "upar", "wapas", "likho", "tap", "daba", "dabao",
        "jao", "batao", "suno", "wala", "hai", "h", "do", "de", "pe", "par", "se", "ko", "ka", "ki"
    )
    private val actionVerbs = setOf(
        "open", "launch", "start", "close", "tap", "click", "press", "scroll", "swipe",
        "type", "write", "search", "find", "play", "pause", "call", "send", "turn",
        "go", "back", "home", "check", "read", "take", "screenshot", "delete", "clear",
        "kholo", "khol", "karo", "kro", "chalao", "dhundo", "dekho", "bhejo", "band",
        "likho", "dabao", "jao", "batao", "kholein", "खोलो", "करो", "चलाओ", "खोजो",
        "भेजो", "लिखो", "दबाओ", "जाओ", "बंद", "स्क्रीनशॉट", "रुको"
    )
    private val stopPhrases = listOf(
        "stop", "cancel", "abort", "halt", "ruko", "ruk jao", "ruk", "band karo",
        "bas", "bas karo", "chhodo", "रुको", "रुक जाओ", "बंद करो", "बस"
    )

    fun detectLanguage(input: String, mode: BrainLanguageMode = BrainLanguageMode.AUTO): DetectedLang {
        return when (mode) {
            BrainLanguageMode.HINDI -> DetectedLang.HINDI
            BrainLanguageMode.HINGLISH -> DetectedLang.HINGLISH
            BrainLanguageMode.ENGLISH -> DetectedLang.ENGLISH
            BrainLanguageMode.AUTO -> {
                if (devanagari.containsMatchIn(input)) return DetectedLang.HINDI
                val words = input.lowercase().split(Regex("[^a-z]+")).filter { it.isNotBlank() }
                if (words.count { it in hinglishWords } >= 1) DetectedLang.HINGLISH else DetectedLang.ENGLISH
            }
        }
    }

    fun isStopCommand(input: String): Boolean {
        val clean = input.trim().lowercase().replace(Regex("[.!?।,]+$"), "")
        return clean in stopPhrases || clean.startsWith("stop ") && clean.length <= 20
    }

    /** If user supplies only a short topic without an action verb, expand it first in Prompt-Writer mode. */
    fun looksLikeTopicOnly(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || trimmed.length > 80) return false
        val tokens = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.size > 5) return false
        return tokens.none { it.replace(Regex("[^\\p{L}]"), "") in actionVerbs }
    }

    fun fastReply(lang: DetectedLang, hi: String, hinglish: String, en: String): String = when (lang) {
        DetectedLang.HINDI -> hi
        DetectedLang.HINGLISH -> hinglish
        DetectedLang.ENGLISH -> en
    }

    /**
     * Recognizes simple single-shot commands that can start instantaneously (0ms AI wait)
     * while still running through the verified observe->act->verify loop.
     */
    fun parseFastShortcut(command: String): List<BrainAction>? {
        val raw = command.trim().replace(Regex("[.!?।]+$"), "").trim()
        if (raw.isBlank()) return null
        val lower = raw.lowercase()

        // Simple navigation
        when (lower) {
            "back", "go back", "piche jao", "peeche jao", "wapas jao", "पीछे जाओ", "वापस जाओ" ->
                return listOf(BrainAction.PressKey("back", "Going back"))
            "home", "go home", "home screen", "होम", "घर" ->
                return listOf(BrainAction.PressKey("home", "Going home"))
            "recents", "recent apps", "हाल के ऐप्स" ->
                return listOf(BrainAction.PressKey("recents", "Opening recents"))
            "notifications", "open notifications", "notification", "नोटिफिकेशन" ->
                return listOf(BrainAction.PressKey("notifications", "Opening notifications"))
            "quick settings", "control center" ->
                return listOf(BrainAction.PressKey("quick_settings", "Opening quick settings"))
            "scroll down", "niche scroll karo", "neeche scroll", "नीचे स्क्रॉल करो" ->
                return listOf(BrainAction.Scroll("down", "Scrolling down"))
            "scroll up", "upar scroll karo", "ऊपर स्क्रॉल करो" ->
                return listOf(BrainAction.Scroll("up", "Scrolling up"))
            "screenshot", "take screenshot", "screenshot lo", "स्क्रीनशॉट लो" ->
                return listOf(BrainAction.Screenshot("Taking screenshot"))
        }

        // Open Settings / single app (English, Hinglish, Hindi)
        val openPatterns = listOf(
            Regex("""^(?:open|launch|start)\s+(.{2,40})$""", RegexOption.IGNORE_CASE),
            Regex("""^(.{2,40}?)\s+(?:kholo|khol do|khol|chalao|open karo|open kro)$""", RegexOption.IGNORE_CASE),
            Regex("""^(.{2,40}?)\s+(?:खोलो|खोल दो|चलाओ)$""")
        )
        // Exclude compound commands containing "aur", "and", "then", "phir", "me ", "mein "
        val isCompound = Regex("""\b(?:aur|and|then|phir|fir|search|likho|tap|play)\b|और|फिर|सर्च|खोजो""", RegexOption.IGNORE_CASE)
            .containsMatchIn(raw)
        if (!isCompound) {
            for (p in openPatterns) {
                val match = p.matchEntire(raw) ?: continue
                val app = match.groupValues[1].trim()
                    .removePrefix("the ")
                    .removeSuffix(" app")
                    .trim()
                if (app.isNotBlank() && !app.contains(" me ") && !app.contains(" mein ") && !app.contains(" in ")) {
                    return listOf(BrainAction.OpenApp(app, "Opening $app"))
                }
            }
        }

        // Compound Chrome/Browser pattern: "Chrome me YouTube kholo aur Sidhu Kanhu search karo"
        val browserSearch = Regex(
            """^(?:chrome|google chrome|browser)\s+(?:me|mein|par|pe|in)\s+([a-z0-9.\- ]{2,40}?)\s+(?:kholo|khol|open|open karo)\s+(?:aur|and|then|phir|fir)\s+(.{2,80}?)\s+(?:search karo|search kro|search|dhundo|khojo)$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(raw)
        if (browserSearch != null) {
            val site = browserSearch.groupValues[1].trim()
            val query = browserSearch.groupValues[2].trim()
            val url = when {
                site.contains('.') -> if (site.startsWith("http")) site else "https://$site"
                site.equals("youtube", ignoreCase = true) -> "https://m.youtube.com"
                site.equals("google", ignoreCase = true) -> "https://www.google.com"
                else -> "https://$site.com"
            }
            return listOf(
                BrainAction.OpenApp("Chrome", "Opening Chrome"),
                BrainAction.Wait(900L, "Waiting for Chrome"),
                BrainAction.TapDesc("Search or type web address", "Focus address bar"),
                BrainAction.TypeText(url, submit = true, target = "url_bar", thought = "Opening $site"),
                BrainAction.Wait(2200L, "Waiting for $site to load"),
                BrainAction.TapText("Search", "Open search on $site"),
                BrainAction.TypeText(query, submit = true, target = "search", thought = "Searching $query")
            )
        }

        return null
    }
}
