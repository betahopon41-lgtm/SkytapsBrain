// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainConfigTest {
    @Test fun sanitizesPastedApiKeysWithSpacesAndNewlines() {
        val cleaned = BrainConfig.sanitizeApiKey("  sk-or-v1-\nabc 123\t\r\n  ")
        assertEquals("sk-or-v1-abc123", cleaned)
    }

    @Test fun normalizesBaseUrlAndHandlesOllamaLocal() {
        assertEquals("https://api.deepseek.com/v1", BrainConfig.normalizeBaseUrl("https://api.deepseek.com/v1/"))
        assertEquals("https://openrouter.ai/api/v1", BrainConfig.normalizeBaseUrl("openrouter.ai/api/v1"))
        val ollama = BrainConfig(apiKey = "", baseUrl = "http://192.168.1.10:11434/v1", model = "qwen2.5:7b")
        assertTrue(ollama.isOllamaLocal)
        assertTrue(ollama.hasApiConfigured)
        val cloudEmpty = BrainConfig(apiKey = "   \n ", baseUrl = "https://openrouter.ai/api/v1", model = "google/gemini-2.5-flash")
        assertFalse(cloudEmpty.hasApiConfigured)
    }
}
