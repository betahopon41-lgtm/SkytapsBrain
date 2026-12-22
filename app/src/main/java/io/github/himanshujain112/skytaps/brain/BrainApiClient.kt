// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * High-speed OpenAI-compatible client (OpenRouter, DeepSeek, Gemini OpenAI endpoint, Ollama).
 * Supports streaming SSE responses, single automatic retry on timeout/5xx, and NEVER logs API keys.
 */
class BrainApiClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val fastTestHttp = http.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun validateConfig(config: BrainConfig) {
        if (config.normalizedBaseUrl.isBlank()) {
            throw UserNotice("Base URL खाली है। Settings में Base URL डालें। / Base URL is empty.")
        }
        if (config.model.trim().isBlank()) {
            throw UserNotice("Model name खाली है। Settings में model नाम डालें। / Model name is empty.")
        }
        if (!config.isOllamaLocal && config.sanitizedKey.isEmpty()) {
            throw UserNotice("API key नहीं डाली गई है। पहले Settings में API key पेस्ट करें। / API key missing — add it in Settings.")
        }
    }

    private fun buildRequest(config: BrainConfig, path: String, body: JSONObject? = null): Request {
        val url = "${config.normalizedBaseUrl}$path"
        val builder = Request.Builder().url(url)
        val key = config.sanitizedKey
        if (key.isNotEmpty()) {
            builder.header("Authorization", "Bearer $key")
        }
        if (config.normalizedBaseUrl.contains("openrouter.ai", ignoreCase = true)) {
            builder.header("HTTP-Referer", "https://github.com/himanshujain112/skytaps")
            builder.header("X-Title", "Skytaps Brain")
        }
        if (body != null) {
            builder.post(body.toString().toRequestBody(jsonMedia))
        } else {
            builder.get()
        }
        return builder.build()
    }

    private fun friendlyHttpError(code: Int, rawBody: String): String {
        val detail = runCatching {
            val obj = JSONObject(rawBody)
            obj.optJSONObject("error")?.optString("message")
                ?.ifBlank { obj.optString("message") }
                .orEmpty()
        }.getOrDefault("").let(BrainSafety::redactSecrets).take(160)
        return when (code) {
            400 -> "Bad request (400): ${detail.ifBlank { "Check model name or prompt format." }}"
            401, 403 -> "Invalid API key ($code) / API key गलत है। Check Settings and re-paste."
            404 -> "Model or URL not found (404) / Model या Base URL नहीं मिला। ${detail.take(80)}"
            429 -> "Rate limit / quota hit (429). Wait a moment or try another model."
            in 500..599 -> "Provider server error ($code). Retrying / दोबारा कोशिश…"
            else -> "API error ($code): ${detail.ifBlank { "Request failed." }}"
        }
    }

    suspend fun testConnection(config: BrainConfig): ConnectionTestResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            validateConfig(config)
        } catch (e: UserNotice) {
            return@withContext ConnectionTestResult(false, e.message.orEmpty())
        }
        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("max_tokens", 12)
            .put("temperature", 0.0)
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", "Reply OK"))
            )
        return@withContext try {
            val req = buildRequest(config, "/chat/completions", payload)
            fastTestHttp.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val latency = System.currentTimeMillis() - start
                if (!resp.isSuccessful) {
                    ConnectionTestResult(false, friendlyHttpError(resp.code, text), latency)
                } else {
                    val reply = runCatching {
                        JSONObject(text)
                            .getJSONArray("choices")
                            .getJSONObject(0)
                            .getJSONObject("message")
                            .optString("content")
                            .trim()
                    }.getOrDefault("OK")
                    ConnectionTestResult(
                        ok = true,
                        message = "Connected! Model replied \"${reply.take(24)}\" in ${latency}ms",
                        latencyMs = latency,
                        modelPreview = config.model.trim()
                    )
                }
            }
        } catch (_: SocketTimeoutException) {
            ConnectionTestResult(false, "Timeout! Server slow or unreachable / सर्वर जवाब नहीं दे रहा।", System.currentTimeMillis() - start)
        } catch (e: IOException) {
            ConnectionTestResult(false, "Network error: ${e.message?.take(80) ?: "check internet / Wi-Fi"}", System.currentTimeMillis() - start)
        } catch (_: Exception) {
            ConnectionTestResult(false, "Connection failed. Check Base URL & API key.", System.currentTimeMillis() - start)
        }
    }

    /**
     * Calls /chat/completions with SSE streaming so UI sees thinking immediately.
     * Automatically retries ONCE on timeout / transient 5xx / network drop.
     */
    suspend fun chatStream(
        config: BrainConfig,
        messages: JSONArray,
        maxTokens: Int = 600,
        temperature: Double = 0.2,
        onStatus: (String) -> Unit = {},
        onToken: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        validateConfig(config)
        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("messages", messages)
            .put("temperature", temperature)
            .put("max_tokens", maxTokens)
            .put("stream", true)

        var lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                if (attempt == 1) {
                    onStatus("Thinking… retrying / दोबारा कोशिश कर रहा हूँ…")
                    delay(450)
                }
                val req = buildRequest(config, "/chat/completions", payload)
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val errBody = resp.body?.string().orEmpty()
                        val msg = friendlyHttpError(resp.code, errBody)
                        if (resp.code in 500..599 && attempt == 0) {
                            lastError = IOException(msg)
                            return@use
                        }
                        throw UserNotice(msg)
                    }
                    val contentType = resp.header("Content-Type").orEmpty()
                    val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty response body")
                    if (!contentType.contains("event-stream", ignoreCase = true)) {
                        // Some OpenAI-compatible backends ignore stream=true and return plain JSON.
                        val raw = bodyStream.bufferedReader(Charsets.UTF_8).readText()
                        val parsed = runCatching {
                            JSONObject(raw)
                                .getJSONArray("choices")
                                .getJSONObject(0)
                                .getJSONObject("message")
                                .optString("content")
                        }.getOrDefault("")
                        if (parsed.isNotBlank()) onToken(parsed)
                        return@withContext parsed
                    }
                    val full = StringBuilder()
                    BufferedReader(InputStreamReader(bodyStream, Charsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data == "[DONE]") break
                            if (data.isBlank()) continue
                            val chunk = runCatching {
                                val choices = JSONObject(data).optJSONArray("choices") ?: return@runCatching ""
                                if (choices.length() == 0) return@runCatching ""
                                val delta = choices.getJSONObject(0).optJSONObject("delta") ?: return@runCatching ""
                                delta.optString("content")
                            }.getOrDefault("")
                            if (chunk.isNotEmpty()) {
                                full.append(chunk)
                                onToken(full.toString())
                            }
                        }
                    }
                    val out = full.toString().trim()
                    if (out.isEmpty()) throw IOException("Empty stream response")
                    return@withContext out
                }
            } catch (notice: UserNotice) {
                throw notice
            } catch (e: SocketTimeoutException) {
                lastError = e
                onStatus("Slow response, thinking… / जवाब धीमा है, कोशिश जारी…")
            } catch (e: IOException) {
                lastError = e
                onStatus("Connection hiccup, retrying… / दोबारा जोड़ रहा हूँ…")
            }
        }
        throw UserNotice(
            when (lastError) {
                is SocketTimeoutException -> "API timed out after retry. Try a faster model / इंटरनेट या मॉडल धीमा है।"
                else -> "Network error after retry: ${lastError?.message?.take(80) ?: "check connection"}"
            }
        )
    }

    suspend fun chatSimple(
        config: BrainConfig,
        messages: JSONArray,
        maxTokens: Int = 250,
        temperature: Double = 0.1
    ): String = chatStream(config, messages, maxTokens, temperature)
}
