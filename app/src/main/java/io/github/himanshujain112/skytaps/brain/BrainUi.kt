// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.himanshujain112.skytaps.R
import io.github.himanshujain112.skytaps.Skytaps
import io.github.himanshujain112.skytaps.control.PhoneService
import io.github.himanshujain112.skytaps.ui.Glyph
import io.github.himanshujain112.skytaps.ui.OpenSourceLicenses
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BgDark = Color(0xFF0B0D14)
private val CardDark = Color(0xFF151926)
private val CardAlt = Color(0xFF1D2233)
private val BorderDark = Color(0xFF283047)
private val Accent = Color(0xFF7C5CFF)
private val GreenOk = Color(0xFF22C55E)
private val RedStop = Color(0xFFEF4444)
private val AmberWarn = Color(0xFFF59E0B)
private val TextMain = Color(0xFFF3F4F8)
private val TextDim = Color(0xFF9CA3B8)

private enum class BrainTab(val title: String) {
    HOME("Home"),
    LIVE("Live"),
    HISTORY("History"),
    SETTINGS("Settings")
}

@Composable
fun BrainRoot(
    onRequestMic: () -> Boolean,
    onOpenClassic: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as Skytaps
    val brain = app.brain

    val config by brain.configStore.config.collectAsStateWithLifecycle()
    val agentState by brain.state.collectAsStateWithLifecycle()
    val history by brain.historyStore.records.collectAsStateWithLifecycle()
    val shizukuStatus by brain.shizuku.status.collectAsStateWithLifecycle()
    val service by PhoneService.current.collectAsStateWithLifecycle()
    val listening by brain.voice.listening.collectAsStateWithLifecycle()
    val partial by brain.voice.partialText.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(BrainTab.HOME) }
    var commandText by rememberSaveable { mutableStateOf("") }
    var showShizukuGuide by rememberSaveable { mutableStateOf(false) }
    var batteryIgnored by remember { mutableStateOf(isBatteryIgnored(context)) }

    LifecycleResumeEffect(Unit) {
        brain.shizuku.refreshStatus()
        batteryIgnored = isBatteryIgnored(context)
        onPauseOrDispose { }
    }

    LaunchedEffect(agentState.running) {
        if (agentState.running) tab = BrainTab.LIVE
    }

    LaunchedEffect(partial) {
        if (listening && partial.isNotBlank()) commandText = partial
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = BgDark,
            surface = CardDark,
            onPrimary = Color.White,
            onBackground = TextMain,
            onSurface = TextMain,
            outline = BorderDark,
            error = RedStop
        )
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(BgDark)
                .safeDrawingPadding()
        ) {
            // Top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Accent),
                    contentAlignment = Alignment.Center
                ) {
                    Glyph(R.drawable.ic_spark, Color.White, 20)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Skytaps Brain", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (agentState.running) agentState.phase.label else "AI Phone Agent · HI / EN",
                        color = if (agentState.running) AmberWarn else TextDim,
                        fontSize = 11.sp
                    )
                }
                TextButton(onClick = onOpenClassic) {
                    Text("Skydive", color = TextDim, fontSize = 12.sp)
                }
            }

            // Main content
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    BrainTab.HOME -> BrainHomeTab(
                        config = config,
                        agentState = agentState,
                        shizukuStatus = shizukuStatus,
                        accessibilityOn = service != null,
                        batteryIgnored = batteryIgnored,
                        listening = listening,
                        commandText = commandText,
                        onCommandChange = { commandText = it },
                        onRun = { cmd ->
                            val c = cmd.trim()
                            if (c.isNotBlank()) {
                                brain.startCommand(c)
                                tab = BrainTab.LIVE
                            }
                        },
                        onMic = {
                            if (!onRequestMic()) return@BrainHomeTab
                            if (listening) {
                                brain.voice.stopListening()
                            } else {
                                val tag = if (config.languageMode == BrainLanguageMode.ENGLISH) "en-IN" else "hi-IN"
                                brain.voice.startListening(
                                    languageTag = tag,
                                    onResult = { spoken ->
                                        commandText = spoken
                                        brain.startCommand(spoken)
                                        tab = BrainTab.LIVE
                                    },
                                    onError = { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                        },
                        onStop = { brain.stop() },
                        onBatteryClick = { requestBatteryExemption(context) },
                        onOpenSettings = { tab = BrainTab.SETTINGS },
                        onOpenShizukuGuide = { showShizukuGuide = true },
                        onTogglePromptWriter = {
                            brain.configStore.save(config.copy(promptWriterMode = !config.promptWriterMode))
                        },
                        onToggleHandsFree = {
                            brain.configStore.save(config.copy(handsFree = !config.handsFree))
                        }
                    )

                    BrainTab.LIVE -> BrainLiveTab(
                        state = agentState,
                        onStop = { brain.stop() },
                        onApprove = { brain.respondConfirmation(true) },
                        onDeny = { brain.respondConfirmation(false) },
                        onNewCommand = { tab = BrainTab.HOME }
                    )

                    BrainTab.HISTORY -> BrainHistoryTab(
                        records = history,
                        onRunAgain = { cmd ->
                            commandText = cmd
                            brain.startCommand(cmd)
                            tab = BrainTab.LIVE
                        },
                        onClear = { brain.historyStore.clear() }
                    )

                    BrainTab.SETTINGS -> BrainSettingsTab(
                        context = context,
                        config = config,
                        shizukuStatus = shizukuStatus,
                        accessibilityOn = service != null,
                        batteryIgnored = batteryIgnored,
                        onSaveConfig = { brain.configStore.save(it) },
                        onTestConnection = { testCfg -> brain.apiClient.testConnection(testCfg) },
                        onConnectShizuku = {
                            val ok = brain.shizuku.requestPermission()
                            if (!ok) showShizukuGuide = true
                        },
                        onOpenShizukuGuide = { showShizukuGuide = true },
                        onOpenAccessibility = { openAccessibilitySettings(context) },
                        onRequestBattery = { requestBatteryExemption(context) }
                    )
                }
            }

            // Bottom Navigation Bar
            NavigationBar(containerColor = CardDark, tonalElevation = 0.dp) {
                BrainTab.entries.forEach { item ->
                    val icon = when (item) {
                        BrainTab.HOME -> R.drawable.ic_spark
                        BrainTab.LIVE -> R.drawable.ic_cursor
                        BrainTab.HISTORY -> R.drawable.ic_layers
                        BrainTab.SETTINGS -> R.drawable.ic_tune
                    }
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tab = item },
                        icon = { Glyph(icon, if (tab == item) Accent else TextDim, 20) },
                        label = { Text(item.title, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = Accent.copy(alpha = 0.2f),
                            selectedTextColor = TextMain,
                            unselectedTextColor = TextDim
                        )
                    )
                }
            }
        }

        if (showShizukuGuide) {
            ShizukuSetupDialog(context = context, onDismiss = { showShizukuGuide = false })
        }
    }
}

@Composable
private fun StatusPill(label: String, ok: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (ok) GreenOk.copy(alpha = 0.14f) else RedStop.copy(alpha = 0.14f))
            .border(1.dp, if (ok) GreenOk.copy(alpha = 0.5f) else RedStop.copy(alpha = 0.5f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp).background(if (ok) GreenOk else RedStop, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(label, color = TextMain, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun BrainHomeTab(
    config: BrainConfig,
    agentState: AgentUiState,
    shizukuStatus: ShizukuStatus,
    accessibilityOn: Boolean,
    batteryIgnored: Boolean,
    listening: Boolean,
    commandText: String,
    onCommandChange: (String) -> Unit,
    onRun: (String) -> Unit,
    onMic: () -> Unit,
    onStop: () -> Unit,
    onBatteryClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onTogglePromptWriter: () -> Unit,
    onToggleHandsFree: () -> Unit
) {
    val examples = listOf(
        "Settings kholo",
        "Chrome me YouTube kholo aur Sidhu Kanhu search karo",
        "Scroll down",
        "Notifications kholo"
    )
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Status strip
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusPill(
                label = if (config.hasApiConfigured) "Brain Ready" else "Brain: Add Key",
                ok = config.hasApiConfigured,
                onClick = onOpenSettings
            )
            StatusPill(
                label = if (shizukuStatus == ShizukuStatus.CONNECTED) "Shizuku ON" else "Shizuku OFF",
                ok = shizukuStatus == ShizukuStatus.CONNECTED,
                onClick = onOpenShizukuGuide
            )
            StatusPill(
                label = if (accessibilityOn) "Accessibility ON" else "Accessibility OFF",
                ok = accessibilityOn,
                onClick = onOpenSettings
            )
        }

        if (!batteryIgnored) {
            Card(
                colors = CardDefaults.cardColors(containerColor = AmberWarn.copy(alpha = 0.14f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().clickable(onClick = onBatteryClick)
            ) {
                Text(
                    "Battery Optimization ON hai — app close hone par disconnect rokne ke liye tap karke Unrestricted karein.",
                    color = AmberWarn, fontSize = 12.sp, modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Command box
        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Apna command likho ya bolo (HI / EN)",
                    color = TextDim, fontSize = 12.sp, fontWeight = FontWeight.Medium
                )
                OutlinedTextField(
                    value = commandText,
                    onValueChange = onCommandChange,
                    placeholder = { Text("Jaise: Settings kholo ya Chrome me YouTube kholo…", color = TextDim, fontSize = 14.sp) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    shape = RoundedCornerShape(14.dp),
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Accent,
                        unfocusedBorderColor = BorderDark,
                        focusedTextColor = TextMain,
                        unfocusedTextColor = TextMain
                    )
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onMic,
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (listening) RedStop else CardAlt)
                    ) {
                        Glyph(R.drawable.ic_mic, Color.White, 20)
                        Spacer(Modifier.width(6.dp))
                        Text(if (listening) "Listening…" else "Bolkar / Mic", fontSize = 14.sp)
                    }
                    Button(
                        onClick = { onRun(commandText) },
                        enabled = commandText.isNotBlank() && !agentState.running,
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent)
                    ) {
                        Glyph(R.drawable.ic_arrow, Color.White, 18)
                        Spacer(Modifier.width(6.dp))
                        Text("Run / चलाओ", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (agentState.running) {
                    Button(
                        onClick = onStop,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = RedStop)
                    ) {
                        Text("EMERGENCY STOP / तुरंत रोकें", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Mode toggles
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(
                selected = config.promptWriterMode,
                onClick = onTogglePromptWriter,
                label = { Text("Prompt-Writer Mode", fontSize = 12.sp) },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = config.handsFree,
                onClick = onToggleHandsFree,
                label = { Text("Hands-Free Voice", fontSize = 12.sp) },
                modifier = Modifier.weight(1f)
            )
        }

        Text("Quick Examples / उदाहरण", color = TextDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        examples.forEach { sample ->
            Card(
                colors = CardDefaults.cardColors(containerColor = CardAlt),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().clickable {
                    onCommandChange(sample)
                    onRun(sample)
                }
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(sample, color = TextMain, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Glyph(R.drawable.ic_arrow, Accent, 18)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun BrainLiveTab(
    state: AgentUiState,
    onStop: () -> Unit,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onNewCommand: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Confirmation card (Safety non-removable gate)
        state.confirmation?.let { req ->
            Card(
                colors = CardDefaults.cardColors(containerColor = AmberWarn.copy(alpha = 0.16f)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, AmberWarn, RoundedCornerShape(16.dp))
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SAFETY CHECK / सुरक्षा पुष्टि", color = AmberWarn, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(req.reason, color = TextMain, fontSize = 14.sp)
                    Text("Action: ${req.actionLabel} (${req.appName})", color = TextDim, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onDeny,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = RedStop)
                        ) { Text("Cancel / रोकें") }
                        Button(
                            onClick = onApprove,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = GreenOk)
                        ) { Text("Allow / अनुमति") }
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(state.phase.label, color = Accent, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(
                        if (state.totalSteps > 0) "Step ${state.currentStep}/${state.totalSteps}" else state.backend.label,
                        color = TextDim, fontSize = 12.sp
                    )
                }
                if (state.totalSteps > 0) {
                    LinearProgressIndicator(
                        progress = { (state.currentStep.toFloat() / state.totalSteps.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                        color = if (state.phase == AgentPhase.ERROR) RedStop else Accent
                    )
                }
                if (state.command.isNotBlank()) {
                    Text("Command: ${state.command}", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                if (state.expandedPrompt.isNotBlank()) {
                    Text("Prompt: ${state.expandedPrompt}", color = TextDim, fontSize = 12.sp)
                }
                Text(state.liveMessage, color = if (state.phase == AgentPhase.ERROR) RedStop else TextDim, fontSize = 13.sp)
                if (state.thinkingPreview.isNotBlank() && state.running) {
                    Text(
                        state.thinkingPreview,
                        color = TextDim.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.steps) { step ->
                val (badge, badgeColor) = when (step.status) {
                    StepStatus.DONE -> "✓" to GreenOk
                    StepStatus.RUNNING -> "⟳" to Accent
                    StepStatus.RETRYING -> "↻" to AmberWarn
                    StepStatus.FAILED -> "✕" to RedStop
                    StepStatus.SKIPPED -> "–" to TextDim
                    StepStatus.PENDING -> "•" to TextDim
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardAlt),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(badge, color = badgeColor, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${step.index}. ${step.title}", color = TextMain, fontSize = 14.sp)
                            if (step.detail.isNotBlank()) {
                                Text(step.detail, color = TextDim, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        if (state.running) {
            Button(
                onClick = onStop,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).height(54.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = RedStop)
            ) {
                Text("STOP / तुरंत रोकें", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Button(
                onClick = onNewCommand,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent)
            ) {
                Text("New Command / नया कमांड", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun BrainHistoryTab(
    records: List<TaskRecord>,
    onRunAgain: (String) -> Unit,
    onClear: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Task History / इतिहास", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (records.isNotEmpty()) {
                TextButton(onClick = onClear) { Text("Clear", color = RedStop) }
            }
        }
        if (records.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Abhi koi task history nahi hai.", color = TextDim, fontSize = 14.sp)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(records, key = { it.id }) { rec ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CardDark),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    rec.status.name,
                                    color = when (rec.status) {
                                        AgentPhase.DONE -> GreenOk
                                        AgentPhase.ERROR -> RedStop
                                        else -> AmberWarn
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${fmt.format(Date(rec.timestampMs))} · ${rec.durationMs / 1000}s · ${rec.backend.label}",
                                    color = TextDim, fontSize = 11.sp
                                )
                            }
                            Text(rec.command, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(rec.summary, color = TextDim, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { onRunAgain(rec.command) }, contentPadding = PaddingValues(0.dp)) {
                                Text("Run again / फिर से चलाएं", color = Accent, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrainSettingsTab(
    context: Context,
    config: BrainConfig,
    shizukuStatus: ShizukuStatus,
    accessibilityOn: Boolean,
    batteryIgnored: Boolean,
    onSaveConfig: (BrainConfig) -> Unit,
    onTestConnection: suspend (BrainConfig) -> ConnectionTestResult,
    onConnectShizuku: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onRequestBattery: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var apiKey by remember(config.apiKey) { mutableStateOf(config.apiKey) }
    var baseUrl by remember(config.baseUrl) { mutableStateOf(config.baseUrl) }
    var model by remember(config.model) { mutableStateOf(config.model) }
    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<ConnectionTestResult?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // API Settings Card
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("AI API Setup (Encrypted / सुरक्षित)", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("Preset chunein / Choose Provider:", color = TextDim, fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BrainConfig.PRESETS.forEach { preset ->
                        AssistChip(
                            onClick = {
                                baseUrl = preset.baseUrl
                                model = preset.suggestedModel
                            },
                            label = { Text(preset.name, fontSize = 12.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = BrainConfig.sanitizeApiKey(it) },
                    label = { Text("API Key (paste — spaces auto-trimmed)") },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showKey = !showKey }) {
                            Text(if (showKey) "Hide" else "Show", fontSize = 11.sp)
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model name (default: ${BrainConfig.DEFAULT_MODEL})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val updated = config.copy(apiKey = apiKey, baseUrl = baseUrl, model = model)
                            onSaveConfig(updated)
                            Toast.makeText(context, "Saved securely (encrypted)", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = CardAlt)
                    ) { Text("Save") }
                    Button(
                        onClick = {
                            val updated = config.copy(apiKey = apiKey, baseUrl = baseUrl, model = model)
                            onSaveConfig(updated)
                            testing = true
                            testResult = null
                            scope.launch {
                                testResult = onTestConnection(updated)
                                testing = false
                            }
                        },
                        enabled = !testing,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent)
                    ) { Text(if (testing) "Testing…" else "Test Connection") }
                }
                testResult?.let { res ->
                    Text(
                        res.message,
                        color = if (res.ok) GreenOk else RedStop,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Shizuku Card
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Shizuku Connection", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "Status: ${shizukuStatus.label}",
                    color = if (shizukuStatus == ShizukuStatus.CONNECTED) GreenOk else AmberWarn,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onConnectShizuku,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent)
                    ) { Text("Connect Shizuku") }
                    OutlinedButton(onClick = onOpenShizukuGuide, modifier = Modifier.weight(1f)) {
                        Text("Setup Guide")
                    }
                }
            }
        }

        // Accessibility & Battery Card
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Accessibility & Battery", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "Accessibility: ${if (accessibilityOn) "ON / चालू" else "OFF / बंद"}",
                    color = if (accessibilityOn) GreenOk else RedStop,
                    fontSize = 13.sp
                )
                Button(onClick = onOpenAccessibility, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Accessibility Settings")
                }
                Text(
                    "Battery Optimization: ${if (batteryIgnored) "Unrestricted (Safe)" else "Restricted (May kill app!)"}",
                    color = if (batteryIgnored) GreenOk else AmberWarn,
                    fontSize = 13.sp
                )
                if (!batteryIgnored) {
                    OutlinedButton(onClick = onRequestBattery, modifier = Modifier.fillMaxWidth()) {
                        Text("Disable Battery Optimization / छूट दें")
                    }
                }
            }
        }

        // Feature toggles
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Agent Options / सेटिंग्स", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                SettingSwitch("Voice Replies (Hindi/English TTS)", config.voiceReplies) {
                    onSaveConfig(config.copy(voiceReplies = it))
                }
                SettingSwitch("Fast Mode (UI Cache + Fast Loop)", config.fastMode) {
                    onSaveConfig(config.copy(fastMode = it))
                }
                SettingSwitch("Vision Fallback (Screenshot AI)", config.visionEnabled) {
                    onSaveConfig(config.copy(visionEnabled = it))
                }
                SettingSwitch("Prefer Shizuku over Accessibility", config.shizukuPreferred) {
                    onSaveConfig(config.copy(shizukuPreferred = it))
                }
                SettingSwitch("Prompt-Writer Mode (Topic → Prompt)", config.promptWriterMode) {
                    onSaveConfig(config.copy(promptWriterMode = it))
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
            Box(Modifier.padding(14.dp)) {
                OpenSourceLicenses()
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextMain, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ShizukuSetupDialog(context: Context, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardDark,
        title = { Text("Shizuku Setup Guide (HI + EN)", color = TextMain, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Shizuku app kholo (installed hai). / Open the Shizuku app.", color = TextMain, fontSize = 13.sp)
                Text("2. Settings → Developer Options → Wireless Debugging ON karo.", color = TextMain, fontSize = 13.sp)
                Text("3. Shizuku mein 'Start via Wireless Debugging' tap karo aur Pair code daalo.", color = TextMain, fontSize = 13.sp)
                Text("4. Root phone hai to seedha 'Start (Root)' dabao.", color = TextMain, fontSize = 13.sp)
                Text("5. Wapas Skytaps Brain mein aakar 'Connect Shizuku' dabao aur Allow karo.", color = TextMain, fontSize = 13.sp)
                Text("Note: Shizuku band ho to bhi Accessibility fallback se app chalta rahega!", color = TextDim, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                val launch = context.packageManager.getLaunchIntentForPackage(BrainShizuku.SHIZUKU_PACKAGE)
                if (launch != null) {
                    runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                } else {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, "https://shizuku.rikka.app/".toUri())
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
                onDismiss()
            }) { Text("Open Shizuku") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

private fun isBatteryIgnored(context: Context): Boolean = runCatching {
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
}.getOrDefault(false)

private fun requestBatteryExemption(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private fun openAccessibilitySettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
