// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import java.text.Normalizer

/**
 * Non-removable safety policy for Skytaps Brain.
 * Always blocks reading/sharing passwords & OTPs, and always asks confirmation
 * before payments, deleting data, sending messages/posts, or security changes.
 */
object BrainSafety {
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase().replace(nonWord, " ").trim()

    private val credentialBlockPattern = Regex(
        "\\b(?:otp|one time (?:password|code|pin)|verification code|security code|sms code|" +
            "cvv|cvc|m?pin|atm pin|upi pin|seed phrase|recovery phrase|private key|api key|" +
            "secret key|2fa|two factor|biometric|fingerprint)\\b"
    )

    private val passwordPattern = Regex(
        "\\b(?:password|passcode|passphrase|login password|enter password|पासवर्ड|ओटीपी)\\b"
    )

    private val paymentPattern = Regex(
        "\\b(?:pay|pay now|make payment|payment|purchase|buy|buy now|checkout|check out|" +
            "place order|order now|transfer|send money|recharge|top up|withdraw|deposit|" +
            "subscribe|donate|refund|upi|phonepe|gpay|paytm|bhim|razorpay|bhugtan|khareedo|" +
            "paise bhejo|payment karo|पेमेंट|भुगतान|पैसे भेजो)\\b"
    )

    private val deletePattern = Regex(
        "\\b(?:delete|remove|erase|discard|trash|wipe|uninstall|factory reset|hard reset|" +
            "clear all|clear data|clear storage|clear history|clear chat|delete account|" +
            "deactivate|hatao|mitao|delete karo|डिलीट|हटाओ|मिटाओ)\\b"
    )

    private val sendPostPattern = Regex(
        "\\b(?:send|post|publish|repost|share|forward|reply all|tweet|upload|comment|" +
            "submit|bhej do|bhejo|post karo|share karo|भेजो|पोस्ट करो)\\b"
    )

    private val securitySettingsPattern = Regex(
        "\\b(?:screen lock|lock screen|security|device admin|play protect|usb debugging|" +
            "developer options|factory reset|encrypt|biometrics|permissions|accessibility|" +
            "unknown sources|install unknown|vpn|certificate|reset options|google account|" +
            "remove account|sign out|log out|logout|privacy|सुरक्षा|परमिशन)\\b"
    )

    private val searchSafePattern = Regex("\\b(?:search|find|query|url|address|youtube|chrome)\\b")

    private val hindiOtpWords = listOf("ओटीपी", "पासवर्ड", "पिन", "सीवीवी", "पासकोड")

    fun isSensitiveText(text: String): Boolean {
        if (hindiOtpWords.any { text.contains(it) }) return true
        val n = norm(text)
        return credentialBlockPattern.containsMatchIn(n) || passwordPattern.containsMatchIn(n)
    }

    fun redactSecrets(text: String): String {
        if (text.isBlank()) return text
        var out = text
        // Redact obvious 4-8 digit OTP messages and Bearer/sk- keys from logs/history.
        out = out.replace(Regex("(?i)(bearer\\s+|sk-)[A-Za-z0-9._\\-]{8,}"), "$1[REDACTED]")
        out = out.replace(Regex("(?i)(otp|code|pin|password|passcode)\\s*[:=\\-]?\\s*\\S{3,16}"), "$1: [REDACTED]")
        return out
    }

    fun evaluate(action: BrainAction, screen: ScreenSnapshot?): SafetyCheck {
        return when (action) {
            is BrainAction.NeedsConfirm -> SafetyCheck(BrainSafetyDecision.CONFIRM, action.reason)
            is BrainAction.OpenApp,
            is BrainAction.Scroll,
            is BrainAction.Swipe,
            is BrainAction.Wait,
            is BrainAction.Screenshot,
            is BrainAction.ReadScreen,
            is BrainAction.FindElement,
            is BrainAction.Done,
            is BrainAction.AskUser -> SafetyCheck(BrainSafetyDecision.RUN)

            is BrainAction.PressKey -> {
                if (action.key.lowercase() in setOf("back", "home", "recents", "notifications", "quick_settings")) {
                    SafetyCheck(BrainSafetyDecision.RUN)
                } else {
                    // Enter/search on a payment/OTP screen needs confirmation.
                    val context = screen?.nodes?.take(20)?.joinToString(" ") { it.displayText }.orEmpty()
                    val n = norm(context)
                    when {
                        screen?.hasPasswordField == true || isSensitiveText(context) ->
                            SafetyCheck(BrainSafetyDecision.CONFIRM, "Password/OTP screen detected — confirm before pressing Enter / पासवर्ड या OTP स्क्रीन है, पुष्टि करें")
                        paymentPattern.containsMatchIn(n) ->
                            SafetyCheck(BrainSafetyDecision.CONFIRM, "Payment screen detected — confirm before submitting / पेमेंट स्क्रीन है, पुष्टि करें")
                        else -> SafetyCheck(BrainSafetyDecision.RUN)
                    }
                }
            }

            is BrainAction.ClearText -> {
                val n = norm(action.target)
                if (screen?.hasPasswordField == true || isSensitiveText(action.target)) {
                    SafetyCheck(BrainSafetyDecision.BLOCK, "Never modify password or OTP fields automatically / पासवर्ड या OTP फ़ील्ड सुरक्षित हैं")
                } else if (deletePattern.containsMatchIn(n)) {
                    SafetyCheck(BrainSafetyDecision.CONFIRM, "Confirm clearing data / डेटा साफ़ करने की पुष्टि करें")
                } else {
                    SafetyCheck(BrainSafetyDecision.RUN)
                }
            }

            is BrainAction.TypeText -> {
                val targetNode = screen?.nodes?.firstOrNull { node ->
                    action.target.isNotBlank() && (
                        node.displayText.contains(action.target, ignoreCase = true) ||
                            node.viewId.contains(action.target, ignoreCase = true)
                        )
                }
                if (targetNode?.isPassword == true) {
                    return SafetyCheck(
                        BrainSafetyDecision.CONFIRM,
                        "Entering password requires your confirmation / पासवर्ड डालने से पहले आपकी पुष्टि ज़रूरी है"
                    )
                }
                val combined = "${action.target} ${action.thought} ${targetNode?.displayText.orEmpty()}"
                val isSearchField = searchSafePattern.containsMatchIn(norm(action.target)) ||
                    targetNode?.viewId?.contains("search", ignoreCase = true) == true ||
                    targetNode?.viewId?.contains("url_bar", ignoreCase = true) == true

                when {
                    !isSearchField && (credentialBlockPattern.containsMatchIn(norm(combined)) ||
                        passwordPattern.containsMatchIn(norm(combined)) ||
                        hindiOtpWords.any { combined.contains(it) }) ->
                        SafetyCheck(
                            BrainSafetyDecision.CONFIRM,
                            "Password/OTP entry needs your approval / OTP या पासवर्ड के लिए आपकी अनुमति ज़रूरी है"
                        )
                    action.submit && sendPostPattern.containsMatchIn(norm(action.thought)) && !isSearchField ->
                        SafetyCheck(
                            BrainSafetyDecision.CONFIRM,
                            "Confirm sending message/post / मैसेज या पोस्ट भेजने की पुष्टि करें"
                        )
                    else -> SafetyCheck(BrainSafetyDecision.RUN)
                }
            }

            is BrainAction.TapText -> evaluateTap(action.text, action.thought, screen)
            is BrainAction.TapDesc -> evaluateTap(action.desc, action.thought, screen)
            is BrainAction.TapCoords -> {
                val hit = screen?.nodes?.firstOrNull {
                    action.x in it.left..it.right && action.y in it.top..it.bottom
                }
                evaluateTap(
                    "${action.label} ${hit?.displayText.orEmpty()} ${hit?.viewId.orEmpty()}",
                    action.thought,
                    screen
                )
            }
            is BrainAction.LongPress -> evaluateTap("${action.text} ${action.thought}", action.thought, screen)
        }
    }

    private fun evaluateTap(targetRaw: String, thoughtRaw: String, screen: ScreenSnapshot?): SafetyCheck {
        val target = norm(targetRaw)
        val combined = norm("$targetRaw $thoughtRaw")
        val app = norm(screen?.packageName.orEmpty())
        val isSettingsApp = app.contains("settings")
        val isSearchClick = searchSafePattern.containsMatchIn(target) &&
            !paymentPattern.containsMatchIn(target) &&
            !deletePattern.containsMatchIn(target)

        if (isSearchClick && !isSettingsApp) {
            return SafetyCheck(BrainSafetyDecision.RUN)
        }

        // Exact credential/OTP check
        if (hindiOtpWords.any { targetRaw.contains(it) } ||
            credentialBlockPattern.containsMatchIn(target) ||
            passwordPattern.containsMatchIn(target)
        ) {
            return SafetyCheck(
                BrainSafetyDecision.CONFIRM,
                "Password/OTP action requires confirmation / पासवर्ड या OTP एक्शन के लिए पुष्टि ज़रूरी है"
            )
        }

        // Payment check
        if (paymentPattern.containsMatchIn(target) ||
            (paymentPattern.containsMatchIn(combined) && (app.contains("pay") || app.contains("bank") || app.contains("upi")))
        ) {
            return SafetyCheck(
                BrainSafetyDecision.CONFIRM,
                "Payment/money action — confirm first / पेमेंट करने से पहले पुष्टि करें"
            )
        }

        // Delete check
        if (deletePattern.containsMatchIn(target)) {
            return SafetyCheck(
                BrainSafetyDecision.CONFIRM,
                "Delete/remove action — confirm first / कुछ हटाने/डिलीट करने से पहले पुष्टि करें"
            )
        }

        // Security settings check (only when inside Settings or targeting security controls)
        if (isSettingsApp && securitySettingsPattern.containsMatchIn(target)) {
            return SafetyCheck(
                BrainSafetyDecision.CONFIRM,
                "Changing security settings — confirm first / सुरक्षा सेटिंग बदलने से पहले पुष्टि करें"
            )
        }

        // Send/Post check (avoid false positive on search bars)
        if (sendPostPattern.containsMatchIn(target) && !isSearchClick) {
            return SafetyCheck(
                BrainSafetyDecision.CONFIRM,
                "Send/Post action — confirm first / मैसेज या पोस्ट भेजने से पहले पुष्टि करें"
            )
        }

        return SafetyCheck(BrainSafetyDecision.RUN)
    }
}
