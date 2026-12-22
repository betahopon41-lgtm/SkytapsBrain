// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Handles Hindi / Hinglish / English voice input (SpeechRecognizer) and TTS voice replies.
 * Safe lifecycle: never leaks or crashes when app closes.
 */
class BrainVoiceController(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val listeningFlow = MutableStateFlow(false)
    val listening = listeningFlow.asStateFlow()

    private val partialFlow = MutableStateFlow("")
    val partialText = partialFlow.asStateFlow()

    fun initTts() {
        if (tts != null) return
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    val hi = Locale.forLanguageTag("hi-IN")
                    val res = tts?.setLanguage(hi)
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts?.setLanguage(Locale.forLanguageTag("en-IN"))
                    }
                    tts?.setSpeechRate(1.05f)
                }
            }
        }
    }

    fun speak(text: String, language: BrainLanguage.DetectedLang = BrainLanguage.DetectedLang.HINGLISH) {
        if (text.isBlank()) return
        val safe = BrainSafety.redactSecrets(text).take(220)
        mainHandler.post {
            initTts()
            if (!ttsReady) return@post
            runCatching {
                val targetLocale = if (language == BrainLanguage.DetectedLang.ENGLISH) {
                    Locale.forLanguageTag("en-IN")
                } else {
                    Locale.forLanguageTag("hi-IN")
                }
                val res = tts?.setLanguage(targetLocale)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.ENGLISH)
                }
                tts?.speak(safe, TextToSpeech.QUEUE_FLUSH, null, "brain_${System.currentTimeMillis()}")
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post { runCatching { tts?.stop() } }
    }

    fun startListening(
        languageTag: String = "hi-IN",
        onResult: (String) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onError("Voice recognition unavailable on this phone.")
                return@post
            }
            stopListening()
            runCatching {
                recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            listeningFlow.value = true
                            partialFlow.value = ""
                        }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {
                            listeningFlow.value = false
                        }
                        override fun onError(error: Int) {
                            listeningFlow.value = false
                            val msg = when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH -> "No speech heard / आवाज सुनाई नहीं दी।"
                                SpeechRecognizer.ERROR_AUDIO -> "Microphone error."
                                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error for voice."
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow microphone permission."
                                else -> "Voice error ($error)."
                            }
                            onError(msg)
                        }
                        override fun onResults(results: Bundle?) {
                            listeningFlow.value = false
                            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                            partialFlow.value = text
                            if (text.isNotBlank()) onResult(text)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {
                            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                            partialFlow.value = text
                        }
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                recognizer?.startListening(intent)
                listeningFlow.value = true
            }.onFailure {
                listeningFlow.value = false
                onError("Could not start microphone.")
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            listeningFlow.value = false
            runCatching { recognizer?.stopListening() }
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }

    fun release() {
        stopListening()
        mainHandler.post {
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
            ttsReady = false
        }
    }
}
