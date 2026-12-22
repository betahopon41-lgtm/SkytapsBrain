// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.content.Context
import io.github.himanshujain112.skytaps.chat.AccountFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Stores Brain API key & settings encrypted with Android Keystore AES-256-GCM
 * via the existing non-backed-up AccountFile helper. Never logs the API key.
 */
class BrainConfigStore(context: Context) {
    private val file = AccountFile(context.applicationContext, filename = "brain_config.bin", alias = "skytaps.brain.v1")
    private val state = MutableStateFlow(load())
    val config = state.asStateFlow()

    private fun load(): BrainConfig = runCatching {
        val obj = file.read()
        BrainConfig(
            apiKey = BrainConfig.sanitizeApiKey(obj.optString("apiKey")),
            baseUrl = obj.optString("baseUrl", BrainConfig.DEFAULT_BASE_URL).ifBlank { BrainConfig.DEFAULT_BASE_URL },
            model = obj.optString("model", BrainConfig.DEFAULT_MODEL).ifBlank { BrainConfig.DEFAULT_MODEL },
            visionEnabled = obj.optBoolean("visionEnabled", true),
            voiceReplies = obj.optBoolean("voiceReplies", true),
            handsFree = obj.optBoolean("handsFree", false),
            fastMode = obj.optBoolean("fastMode", true),
            promptWriterMode = obj.optBoolean("promptWriterMode", false),
            shizukuPreferred = obj.optBoolean("shizukuPreferred", true),
            languageMode = BrainLanguageMode.entries.firstOrNull {
                it.name == obj.optString("languageMode")
            } ?: BrainLanguageMode.AUTO
        )
    }.getOrDefault(BrainConfig())

    fun save(updated: BrainConfig) {
        val clean = updated.copy(
            apiKey = BrainConfig.sanitizeApiKey(updated.apiKey),
            baseUrl = BrainConfig.normalizeBaseUrl(updated.baseUrl),
            model = updated.model.trim().ifBlank { BrainConfig.DEFAULT_MODEL }
        )
        val obj = JSONObject()
            .put("apiKey", clean.apiKey)
            .put("baseUrl", clean.baseUrl)
            .put("model", clean.model)
            .put("visionEnabled", clean.visionEnabled)
            .put("voiceReplies", clean.voiceReplies)
            .put("handsFree", clean.handsFree)
            .put("fastMode", clean.fastMode)
            .put("promptWriterMode", clean.promptWriterMode)
            .put("shizukuPreferred", clean.shizukuPreferred)
            .put("languageMode", clean.languageMode.name)
        runCatching { file.write(obj) }
        state.value = clean
    }

    fun clearApiKey() {
        save(state.value.copy(apiKey = ""))
    }

    fun current(): BrainConfig = state.value
}
