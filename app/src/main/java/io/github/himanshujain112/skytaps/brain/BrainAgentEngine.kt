// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.content.Context
import android.view.KeyEvent
import io.github.himanshujain112.skytaps.chat.UserNotice
import io.github.himanshujain112.skytaps.control.PhoneService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Skytaps Brain Agent Engine (OpenPhoneUse-style loop):
 * THINK (plan) -> ACT (Shizuku or Accessibility) -> OBSERVE (cached UI tree) -> VERIFY -> RETRY.
 * Retries with different strategies (minimum 3 times) before ever asking the user.
 */
class BrainAgentEngine(
    private val context: Context,
    val configStore: BrainConfigStore,
    val historyStore: BrainHistoryStore,
    val shizuku: BrainShizuku,
    val voice: BrainVoiceController,
    val apiClient: BrainApiClient = BrainApiClient()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile
    private var activeRunId: String = ""
    private var confirmationDeferred: CompletableDeferred<Boolean>? = null

    private val stateFlow = MutableStateFlow(AgentUiState())
    val state = stateFlow.asStateFlow()

    @Volatile
    private var cachedScreen: ScreenSnapshot? = null
    private var cachedOverlay: BrainStopOverlay? = null

    fun currentBackend(): ControlBackend {
        val cfg = configStore.current()
        val shizukuReady = shizuku.isConnected()
        val accReady = PhoneService.current.value != null
        return when {
            cfg.shizukuPreferred && shizukuReady -> ControlBackend.SHIZUKU
            accReady -> ControlBackend.ACCESSIBILITY
            shizukuReady -> ControlBackend.SHIZUKU
            else -> ControlBackend.NONE
        }
    }

    fun startCommand(rawCommand: String) {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return
        if (BrainLanguage.isStopCommand(trimmed)) {
            stop("Stopped by command / कमांड से रोका गया")
            return
        }
        stopInternal()

        val config = configStore.current()
        val lang = BrainLanguage.detectLanguage(trimmed, config.languageMode)
        val backend = currentBackend()
        if (backend == ControlBackend.NONE) {
            stateFlow.value = AgentUiState(
                running = false,
                phase = AgentPhase.ERROR,
                command = trimmed,
                liveMessage = BrainLanguage.fastReply(
                    lang,
                    "पहले Accessibility चालू करें या Shizuku जोड़ें।",
                    "Pehle Accessibility ON karo ya Shizuku connect karo.",
                    "Enable Accessibility or connect Shizuku first."
                ),
                lastError = "No control backend connected."
            )
            return
        }

        BrainForegroundService.start(context, trimmed)
        showStopOverlay("Starting…")

        val myRunId = UUID.randomUUID().toString()
        activeRunId = myRunId
        job = scope.launch {
            val startedAt = System.currentTimeMillis()
            var expandedPrompt = ""
            var steps = mutableListOf<BrainStep>()
            try {
                stateFlow.value = AgentUiState(
                    running = true,
                    phase = AgentPhase.PLANNING,
                    command = trimmed,
                    liveMessage = BrainLanguage.fastReply(
                        lang,
                        "प्लान बना रहा हूँ…",
                        "Plan bana raha hoon…",
                        "Planning steps…"
                    ),
                    backend = backend
                )

                // Prompt-writer mode: if user gave only a topic, expand it first then execute.
                val effectiveGoal = if (config.promptWriterMode && BrainLanguage.looksLikeTopicOnly(trimmed) && config.hasApiConfigured) {
                    updateLive(AgentPhase.PLANNING, "Writing detailed prompt… / विस्तृत प्रॉम्प्ट बना रहा हूँ…")
                    val expanded = runCatching {
                        apiClient.chatSimple(config, BrainPrompt.promptWriterMessages(trimmed, lang), maxTokens = 160)
                    }.getOrNull()?.trim().orEmpty()
                    if (expanded.isNotBlank()) {
                        expandedPrompt = expanded
                        stateFlow.update { it.copy(expandedPrompt = expanded) }
                        expanded
                    } else trimmed
                } else trimmed

                // Fast shortcut path (0ms wait) — still verified after every action!
                val shortcut = BrainLanguage.parseFastShortcut(effectiveGoal)
                if (shortcut != null) {
                    steps = shortcut.mapIndexed { idx, a ->
                        BrainStep(idx + 1, actionLabel(a), StepStatus.PENDING)
                    }.toMutableList()
                    stateFlow.update { it.copy(steps = steps.toList(), totalSteps = steps.size, currentStep = 1) }

                    var allVerified = true
                    var lastErr = ""
                    for ((idx, action) in shortcut.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        steps[idx] = steps[idx].copy(status = StepStatus.RUNNING)
                        stateFlow.update {
                            it.copy(
                                phase = AgentPhase.ACTING,
                                currentStep = idx + 1,
                                totalSteps = steps.size,
                                steps = steps.toList(),
                                liveMessage = actionLabel(action)
                            )
                        }
                        BrainForegroundService.update(context, actionLabel(action), "Step ${idx + 1}/${steps.size}")
                        showStopOverlay("Step ${idx + 1}/${steps.size}")

                        val ok = executeWithRetry(action, config, lang, maxRetries = 3)
                        if (ok.first) {
                            steps[idx] = steps[idx].copy(status = StepStatus.DONE, detail = ok.second)
                        } else {
                            steps[idx] = steps[idx].copy(status = StepStatus.FAILED, detail = ok.second)
                            lastErr = ok.second
                            allVerified = false
                            break
                        }
                    }

                    if (allVerified) {
                        val doneMsg = BrainLanguage.fastReply(
                            lang,
                            "पूरा हो गया: $effectiveGoal",
                            "Ho gaya: $effectiveGoal",
                            "Done: $effectiveGoal"
                        )
                        finishTask(trimmed, expandedPrompt, AgentPhase.DONE, doneMsg, steps, backend, startedAt, lang, config)
                        return@launch
                    } else if (!config.hasApiConfigured) {
                        finishTask(trimmed, expandedPrompt, AgentPhase.ERROR, lastErr, steps, backend, startedAt, lang, config)
                        return@launch
                    }
                    // Otherwise fall through into full LLM Brain loop to recover & finish!
                }

                // Full OpenPhoneUse-style AI Agent Brain Loop
                if (!config.hasApiConfigured) {
                    throw UserNotice(
                        BrainLanguage.fastReply(
                            lang,
                            "इस काम के लिए Settings में API key डालें और Test Connection करें।",
                            "Is command ke liye Settings mein API key daalein aur Test Connection karein.",
                            "Add your API key in Settings and tap Test Connection for multi-step commands."
                        )
                    )
                }

                val summary = runAiBrainLoop(
                    goal = effectiveGoal,
                    config = config,
                    lang = lang,
                    steps = steps,
                    startedAt = startedAt
                )
                finishTask(trimmed, expandedPrompt, AgentPhase.DONE, summary, steps, currentBackend(), startedAt, lang, config)
            } catch (_: CancellationException) {
                finishTask(
                    trimmed, expandedPrompt, AgentPhase.STOPPED,
                    BrainLanguage.fastReply(lang, "रोका गया।", "Rok diya gaya.", "Stopped."),
                    steps, backend, startedAt, lang, config, speak = false
                )
            } catch (e: UserNotice) {
                finishTask(
                    trimmed, expandedPrompt, AgentPhase.ERROR,
                    e.message ?: "Error occurred.",
                    steps, backend, startedAt, lang, config
                )
            } catch (e: Exception) {
                finishTask(
                    trimmed, expandedPrompt, AgentPhase.ERROR,
                    "Unexpected error (${e.javaClass.simpleName}). App recovered safely.",
                    steps, backend, startedAt, lang, config
                )
            } finally {
                if (activeRunId == myRunId) {
                    hideStopOverlay()
                    BrainForegroundService.stop(context)
                }
            }
        }
    }

    private suspend fun runAiBrainLoop(
        goal: String,
        config: BrainConfig,
        lang: BrainLanguage.DetectedLang,
        steps: MutableList<BrainStep>,
        startedAt: Long
    ): String {
        val maxIterations = if (config.fastMode) 14 else 18
        val history = mutableListOf<String>()
        var planTitles = steps.map { it.title }.toMutableList()
        val memoryContext = historyStore.recentMemorySummary(3)
        var lastFailure: String? = null
        var consecutiveFailures = 0

        for (iter in 0 until maxIterations) {
            currentCoroutineContext().ensureActive()
            updateLive(AgentPhase.OBSERVING, "Reading screen… / स्क्रीन पढ़ रहा हूँ…")
            val screen = observeScreen(forceRefresh = iter > 0)

            val stepLabel = if (planTitles.isNotEmpty()) "Step ${iter + 1}/${maxOf(planTitles.size, iter + 1)}" else "Step ${iter + 1}"
            BrainForegroundService.update(context, "Thinking…", stepLabel)
            showStopOverlay("Thinking · $stepLabel")
            updateLive(AgentPhase.THINKING, "Thinking… / सोच रहा हूँ…")

            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", BrainPrompt.systemPrompt(lang)))
                .put(
                    JSONObject().put("role", "user").put(
                        "content",
                        BrainPrompt.buildStepUserPrompt(
                            goal = goal,
                            screen = screen,
                            existingPlan = planTitles,
                            recentHistory = history,
                            memoryContext = memoryContext,
                            lastFailure = lastFailure,
                            attemptIndex = iter,
                            maxAttempts = maxIterations
                        )
                    )
                )

            val rawReply = apiClient.chatStream(
                config = config,
                messages = messages,
                maxTokens = if (config.fastMode) 360 else 550,
                temperature = 0.15,
                onStatus = { status -> updateLive(AgentPhase.THINKING, status) },
                onToken = { partial ->
                    stateFlow.update { it.copy(thinkingPreview = partial.take(260)) }
                }
            )

            val parsed = BrainActionParser.parseStepReply(rawReply)
            if (parsed == null) {
                lastFailure = "Model returned invalid JSON. Respond with strict JSON action only."
                consecutiveFailures++
                if (consecutiveFailures >= 3) {
                    throw UserNotice("AI could not produce a valid phone action. Try a faster/stronger model.")
                }
                continue
            }

            if (parsed.plan.isNotEmpty() && planTitles.isEmpty()) {
                planTitles = parsed.plan.toMutableList()
                steps.clear()
                planTitles.forEachIndexed { idx, title ->
                    steps.add(BrainStep(idx + 1, title, if (idx == 0) StepStatus.RUNNING else StepStatus.PENDING))
                }
            }
            val displayIdx = (parsed.stepIndex.takeIf { it > 0 } ?: (iter + 1)).coerceAtLeast(1)
            val total = maxOf(planTitles.size, parsed.totalSteps, displayIdx)

            stateFlow.update {
                it.copy(
                    currentStep = displayIdx,
                    totalSteps = total,
                    steps = steps.toList(),
                    liveMessage = parsed.userUpdate.ifBlank { actionLabel(parsed.action) },
                    thinkingPreview = parsed.thought.take(220)
                )
            }

            when (val action = parsed.action) {
                is BrainAction.Done -> {
                    markAllDone(steps)
                    return action.message
                }
                is BrainAction.AskUser -> {
                    return action.question
                }
                else -> {
                    val outcome = executeWithRetry(
                        action = action,
                        config = config,
                        lang = lang,
                        maxRetries = 3,
                        screenHint = screen
                    )
                    if (outcome.first) {
                        consecutiveFailures = 0
                        lastFailure = null
                        history.add("OK: ${actionLabel(action)} -> ${outcome.second}")
                        if (displayIdx - 1 in steps.indices) {
                            steps[displayIdx - 1] = steps[displayIdx - 1].copy(status = StepStatus.DONE, detail = outcome.second)
                            if (displayIdx in steps.indices && steps[displayIdx].status == StepStatus.PENDING) {
                                steps[displayIdx] = steps[displayIdx].copy(status = StepStatus.RUNNING)
                            }
                        } else {
                            steps.add(BrainStep(steps.size + 1, actionLabel(action), StepStatus.DONE, outcome.second))
                        }
                    } else {
                        consecutiveFailures++
                        lastFailure = "${actionLabel(action)} failed: ${outcome.second}"
                        history.add("FAIL: $lastFailure")
                        if (consecutiveFailures >= 4) {
                            throw UserNotice("Tried multiple strategies without success: ${outcome.second}")
                        }
                    }
                    stateFlow.update { it.copy(steps = steps.toList()) }
                }
            }
        }
        return BrainLanguage.fastReply(
            lang,
            "अधिकतम चरण पूरे हुए। कृपया स्क्रीन देखें।",
            "Max steps ho gaye. Ek baar screen check kar lo.",
            "Reached maximum steps. Please check the current screen."
        )
    }

    private suspend fun executeWithRetry(
        action: BrainAction,
        config: BrainConfig,
        lang: BrainLanguage.DetectedLang,
        maxRetries: Int = 3,
        screenHint: ScreenSnapshot? = null
    ): Pair<Boolean, String> {
        var lastDetail = ""
        for (attempt in 0 until maxRetries) {
            currentCoroutineContext().ensureActive()
            val screen = if (attempt == 0 && screenHint != null) screenHint else observeScreen(forceRefresh = attempt > 0)

            // Non-removable safety gate before every execution attempt.
            val check = BrainSafety.evaluate(action, screen)
            when (check.decision) {
                BrainSafetyDecision.BLOCK -> return false to check.reason
                BrainSafetyDecision.CONFIRM -> {
                    val approved = requestUserConfirmation(check.reason, actionLabel(action), screen.packageName, lang)
                    if (!approved) return false to "Cancelled by user / यूज़र ने रद्द किया"
                }
                BrainSafetyDecision.RUN -> Unit
            }

            val actualAction = if (action is BrainAction.NeedsConfirm) action.action else action
            val beforeSig = screen.signature()

            if (attempt > 0) {
                updateLive(AgentPhase.RETRYING, "Retry $attempt/$maxRetries · trying alternate strategy…")
            } else {
                updateLive(AgentPhase.ACTING, actionLabel(actualAction))
            }

            val performed = performSingleStrategy(actualAction, screen, attempt, config)
            cachedScreen = null // invalidate UI cache after any action

            if (!performed.first) {
                lastDetail = performed.second
                delay(if (config.fastMode) 280L else 500L)
                continue
            }

            // Observe & verify screen reaction
            if (actualAction is BrainAction.Wait || actualAction is BrainAction.ReadScreen || actualAction is BrainAction.FindElement) {
                return true to performed.second
            }
            updateLive(AgentPhase.VERIFYING, "Checking screen… / स्क्रीन जांच रहा हूँ…")
            delay(if (actualAction is BrainAction.OpenApp) 750L else if (config.fastMode) 350L else 600L)
            val after = observeScreen(forceRefresh = true)
            val changed = after.signature() != beforeSig ||
                (actualAction is BrainAction.OpenApp && after.packageName.contains(actualAction.appName.lowercase().take(4))) ||
                actualAction is BrainAction.TypeText ||
                actualAction is BrainAction.Screenshot ||
                actualAction is BrainAction.PressKey

            if (changed) {
                return true to performed.second
            }
            lastDetail = "Screen did not change after ${actionLabel(actualAction)}"
        }
        return false to lastDetail.ifBlank { "Action did not succeed after $maxRetries tries." }
    }

    private suspend fun performSingleStrategy(
        action: BrainAction,
        screen: ScreenSnapshot,
        attempt: Int,
        config: BrainConfig
    ): Pair<Boolean, String> {
        val acc = PhoneService.current.value
        val useShizukuFirst = config.shizukuPreferred && shizuku.isConnected()

        return when (action) {
            is BrainAction.OpenApp -> {
                val lower = action.appName.trim().lowercase()
                if (lower in setOf("settings", "setting", "सेटिंग्स", "सेटिंग")) {
                    if (acc != null && acc.brainOpenApp(action.appName)) {
                        return true to "Opened Settings"
                    }
                    if (shizuku.isConnected() && shizuku.exec("am start -a android.settings.SETTINGS") != null) {
                        return true to "Opened Settings (Shizuku)"
                    }
                }
                val ok = if (acc != null) {
                    acc.brainOpenApp(action.appName)
                } else false
                if (ok) true to "Opened ${action.appName}"
                else if (shizuku.isConnected() && acc != null) {
                    val pkg = acc.brainFindAppPackage(action.appName)
                    if (pkg != null && shizuku.launchPackage(pkg)) true to "Opened ${action.appName} (Shizuku)"
                    else false to "App '${action.appName}' not found"
                } else false to "App '${action.appName}' not found"
            }
            is BrainAction.TapText -> tapWithStrategies(action.text, screen, attempt, acc, useShizukuFirst, config)
            is BrainAction.TapDesc -> tapWithStrategies(action.desc, screen, attempt, acc, useShizukuFirst, config)
            is BrainAction.TapCoords -> {
                if (useShizukuFirst && shizuku.tap(action.x, action.y)) true to "Tapped (${action.x},${action.y}) via Shizuku"
                else if (acc != null && acc.brainTapCoords(action.x, action.y)) true to "Tapped (${action.x},${action.y})"
                else if (shizuku.tap(action.x, action.y)) true to "Tapped (${action.x},${action.y}) via Shizuku"
                else false to "Tap failed"
            }
            is BrainAction.LongPress -> {
                val target = if (action.x >= 0 && action.y >= 0) action.x to action.y
                else findNode(screen, action.text)?.let { it.centerX to it.centerY }
                if (target == null) false to "Target not found for long press"
                else if (useShizukuFirst && shizuku.longPress(target.first, target.second)) true to "Long-pressed via Shizuku"
                else if (acc != null && acc.brainLongPress(target.first, target.second)) true to "Long-pressed"
                else false to "Long press failed"
            }
            is BrainAction.TypeText -> {
                val okAcc = acc?.brainTypeText(action.text, action.target, action.submit) ?: false
                if (okAcc) true to "Typed text"
                else if (useShizukuFirst && shizuku.typeText(action.text)) {
                    if (action.submit) shizuku.keyEvent(KeyEvent.KEYCODE_ENTER)
                    true to "Typed via Shizuku"
                } else false to "Could not focus text box"
            }
            is BrainAction.ClearText -> {
                if (acc != null && acc.brainClearText(action.target)) true to "Cleared text"
                else false to "Could not clear text"
            }
            is BrainAction.Scroll -> {
                val down = action.direction.lowercase() != "up"
                if (attempt == 0 && acc != null && acc.brainScroll(down)) true to "Scrolled ${action.direction}"
                else {
                    val x = screen.width / 2
                    val y1 = if (down) (screen.height * 0.72f).toInt() else (screen.height * 0.30f).toInt()
                    val y2 = if (down) (screen.height * 0.28f).toInt() else (screen.height * 0.74f).toInt()
                    if (useShizukuFirst && shizuku.swipe(x, y1, x, y2, 320)) true to "Swiped ${action.direction} (Shizuku)"
                    else if (acc != null && acc.brainSwipe(x, y1, x, y2, 320)) true to "Swiped ${action.direction}"
                    else false to "Scroll failed"
                }
            }
            is BrainAction.Swipe -> {
                if (useShizukuFirst && shizuku.swipe(action.x1, action.y1, action.x2, action.y2, action.durationMs)) {
                    true to "Swiped via Shizuku"
                } else if (acc != null && acc.brainSwipe(action.x1, action.y1, action.x2, action.y2, action.durationMs)) {
                    true to "Swiped"
                } else false to "Swipe failed"
            }
            is BrainAction.PressKey -> {
                val k = action.key.lowercase()
                val ok = when (k) {
                    "enter", "search" -> {
                        if (useShizukuFirst && shizuku.keyEvent(KeyEvent.KEYCODE_ENTER)) true
                        else acc?.brainPressEnter() ?: false
                    }
                    else -> {
                        val accOk = acc?.brainGlobalAction(k) ?: false
                        if (accOk) true
                        else if (useShizukuFirst) when (k) {
                            "back" -> shizuku.keyEvent(KeyEvent.KEYCODE_BACK)
                            "home" -> shizuku.keyEvent(KeyEvent.KEYCODE_HOME)
                            "recents" -> shizuku.keyEvent(KeyEvent.KEYCODE_APP_SWITCH)
                            else -> false
                        } else false
                    }
                }
                if (ok) true to "Pressed $k" else false to "Key '$k' failed"
            }
            is BrainAction.Wait -> {
                delay(action.ms.coerceIn(150L, 4000L))
                true to "Waited ${action.ms}ms"
            }
            is BrainAction.Screenshot -> {
                val ok = acc?.brainTakeSystemScreenshot() ?: false
                if (ok) true to "Screenshot captured" else false to "Screenshot unavailable"
            }
            is BrainAction.ReadScreen -> {
                val snap = observeScreen(forceRefresh = true)
                true to "Read ${snap.nodes.size} elements"
            }
            is BrainAction.FindElement -> {
                val found = findNode(screen, action.query)
                if (found != null) true to "Found '${found.displayText.take(30)}' @(${found.centerX},${found.centerY})"
                else false to "Element '${action.query}' not visible"
            }
            else -> true to "No-op"
        }
    }

    private suspend fun tapWithStrategies(
        query: String,
        screen: ScreenSnapshot,
        attempt: Int,
        acc: PhoneService?,
        useShizukuFirst: Boolean,
        config: BrainConfig
    ): Pair<Boolean, String> {
        val node = findNode(screen, query)
        if (node != null) {
            return when (attempt) {
                0 -> {
                    if (useShizukuFirst && shizuku.tap(node.centerX, node.centerY)) {
                        true to "Tapped '${query.take(24)}' via Shizuku"
                    } else if (acc != null && acc.brainTapNode(node)) {
                        true to "Tapped '${query.take(24)}'"
                    } else if (acc != null && acc.brainTapCoords(node.centerX, node.centerY)) {
                        true to "Tapped '${query.take(24)}' coords"
                    } else false to "Tap rejected"
                }
                1 -> {
                    if (acc != null && acc.brainTapCoords(node.centerX, node.centerY)) {
                        true to "Retried coords tap '${query.take(24)}'"
                    } else if (shizuku.tap(node.centerX, node.centerY)) {
                        true to "Retried Shizuku tap '${query.take(24)}'"
                    } else false to "Retry tap failed"
                }
                else -> {
                    if (acc != null && acc.brainTapNode(node)) true to "Accessibility retry tap"
                    else false to "All node strategies failed"
                }
            }
        }

        // Strategy fallback: try vision model if UI tree doesn't show the element!
        if (attempt >= 1 && config.visionEnabled && config.hasApiConfigured && acc != null) {
            val jpegB64 = acc.brainCaptureVisionJpeg()
            if (!jpegB64.isNullOrBlank()) {
                val visionReply = runCatching {
                    apiClient.chatSimple(config, BrainPrompt.visionLocateMessages("Find $query", query, jpegB64), maxTokens = 140)
                }.getOrNull().orEmpty()
                val coords = BrainActionParser.parseVisionCoords(visionReply, screen.width, screen.height)
                if (coords != null) {
                    val ok = if (useShizukuFirst) shizuku.tap(coords.first, coords.second)
                    else acc.brainTapCoords(coords.first, coords.second)
                    if (ok) return true to "Vision tapped '${coords.third}'"
                }
            }
        }

        // Strategy fallback: scroll slightly if still searching
        if (attempt == 1 && acc != null) {
            acc.brainScroll(down = true)
            return false to "'$query' not found; scrolled down to retry"
        }
        return false to "Element '$query' not found on screen"
    }

    private fun findNode(screen: ScreenSnapshot, query: String): UiNodeSnapshot? {
        val q = query.trim().lowercase()
        if (q.isBlank()) return null
        return screen.nodes.firstOrNull { !it.isPassword && it.displayText.equals(query, ignoreCase = true) }
            ?: screen.nodes.firstOrNull { !it.isPassword && it.description.equals(query, ignoreCase = true) }
            ?: screen.nodes.firstOrNull { !it.isPassword && it.clickable && it.displayText.lowercase().contains(q) }
            ?: screen.nodes.firstOrNull { !it.isPassword && it.displayText.lowercase().contains(q) }
            ?: screen.nodes.firstOrNull { !it.isPassword && it.viewId.lowercase().contains(q) }
    }

    private suspend fun observeScreen(forceRefresh: Boolean): ScreenSnapshot {
        val cached = cachedScreen
        if (!forceRefresh && cached != null && System.currentTimeMillis() - cached.capturedAtMs < 2500L) {
            return cached
        }
        val acc = PhoneService.current.value
        if (acc != null) {
            val snap = acc.brainReadScreen()
            if (snap != null) {
                cachedScreen = snap
                return snap
            }
        }
        // Fallback screen shell info if Accessibility is unavailable
        val metrics = context.resources.displayMetrics
        return ScreenSnapshot(
            packageName = "unknown",
            windowTitle = "",
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            nodes = emptyList(),
            source = if (shizuku.isConnected()) ControlBackend.SHIZUKU else ControlBackend.NONE
        )
    }

    private suspend fun requestUserConfirmation(
        reason: String,
        actionLabel: String,
        appName: String,
        lang: BrainLanguage.DetectedLang
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        confirmationDeferred = deferred
        val req = ConfirmationRequest(UUID.randomUUID().toString(), reason, actionLabel, appName)
        stateFlow.update {
            it.copy(
                phase = AgentPhase.AWAITING_CONFIRM,
                confirmation = req,
                liveMessage = reason
            )
        }
        if (configStore.current().voiceReplies) {
            voice.speak(
                BrainLanguage.fastReply(
                    lang,
                    "कृपया पुष्टि करें: $reason",
                    "Please confirm karo: $reason",
                    "Please confirm: $reason"
                ),
                lang
            )
        }
        return try {
            withTimeoutOrNull(60_000L) { deferred.await() } ?: false
        } finally {
            confirmationDeferred = null
            stateFlow.update { it.copy(confirmation = null) }
        }
    }

    fun respondConfirmation(approved: Boolean) {
        confirmationDeferred?.complete(approved)
    }

    private fun updateLive(phase: AgentPhase, message: String) {
        stateFlow.update { it.copy(phase = phase, liveMessage = message, backend = currentBackend()) }
    }

    private fun markAllDone(steps: MutableList<BrainStep>) {
        for (i in steps.indices) {
            if (steps[i].status != StepStatus.FAILED) {
                steps[i] = steps[i].copy(status = StepStatus.DONE)
            }
        }
    }

    private fun finishTask(
        command: String,
        expandedPrompt: String,
        phase: AgentPhase,
        summary: String,
        steps: List<BrainStep>,
        backend: ControlBackend,
        startedAt: Long,
        lang: BrainLanguage.DetectedLang,
        config: BrainConfig,
        speak: Boolean = true
    ) {
        val record = TaskRecord(
            id = UUID.randomUUID().toString(),
            command = command,
            expandedPrompt = expandedPrompt,
            status = phase,
            summary = summary,
            steps = steps.toList(),
            backend = backend,
            timestampMs = System.currentTimeMillis(),
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
        )
        historyStore.add(record)
        stateFlow.value = AgentUiState(
            running = false,
            phase = phase,
            command = command,
            expandedPrompt = expandedPrompt,
            currentStep = steps.count { it.status == StepStatus.DONE },
            totalSteps = steps.size,
            liveMessage = summary,
            steps = steps.toList(),
            backend = backend,
            lastError = if (phase == AgentPhase.ERROR) summary else null
        )
        if (speak && config.voiceReplies) voice.speak(summary, lang)
    }

    private fun showStopOverlay(text: String) {
        val acc = PhoneService.current.value
        if (cachedOverlay == null) {
            cachedOverlay = BrainStopOverlay(acc ?: context, useAccessibilityOverlay = acc != null)
        }
        cachedOverlay?.show(text) { stop() }
    }

    private fun hideStopOverlay() {
        cachedOverlay?.hide()
        cachedOverlay = null
    }

    private fun stopInternal() {
        activeRunId = ""
        confirmationDeferred?.complete(false)
        confirmationDeferred = null
        job?.cancel()
        job = null
        voice.stopSpeaking()
        hideStopOverlay()
        cachedScreen = null
    }

    fun stop(reason: String = "Stopped / रोका गया") {
        stopInternal()
        BrainForegroundService.stop(context)
        stateFlow.update {
            it.copy(
                running = false,
                phase = AgentPhase.STOPPED,
                confirmation = null,
                liveMessage = reason
            )
        }
    }

    private fun actionLabel(action: BrainAction): String = when (action) {
        is BrainAction.OpenApp -> "Open ${action.appName}"
        is BrainAction.TapText -> "Tap \"${action.text.take(26)}\""
        is BrainAction.TapDesc -> "Tap \"${action.desc.take(26)}\""
        is BrainAction.TapCoords -> "Tap (${action.x},${action.y})"
        is BrainAction.LongPress -> "Long press ${action.text.ifBlank { "(${action.x},${action.y})" }}"
        is BrainAction.TypeText -> "Type \"${if (BrainSafety.isSensitiveText(action.thought)) "***" else action.text.take(26)}\""
        is BrainAction.ClearText -> "Clear text"
        is BrainAction.Scroll -> "Scroll ${action.direction}"
        is BrainAction.Swipe -> "Swipe screen"
        is BrainAction.PressKey -> "Press ${action.key}"
        is BrainAction.Wait -> "Wait ${action.ms}ms"
        is BrainAction.Screenshot -> "Screenshot"
        is BrainAction.ReadScreen -> "Read screen"
        is BrainAction.FindElement -> "Find \"${action.query.take(24)}\""
        is BrainAction.Done -> action.message.take(40)
        is BrainAction.AskUser -> action.question.take(40)
        is BrainAction.NeedsConfirm -> "Confirm: ${action.reason.take(32)}"
    }
}
