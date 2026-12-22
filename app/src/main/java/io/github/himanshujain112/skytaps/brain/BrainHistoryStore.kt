// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Lightweight persistent task history & recent-task memory for Skytaps Brain. */
class BrainHistoryStore(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.filesDir, "brain_history.json"))
    private val state = MutableStateFlow(load())
    val records = state.asStateFlow()

    private fun load(): List<TaskRecord> = runCatching {
        if (!file.baseFile.exists()) return emptyList()
        val arr = JSONArray(String(file.readFully(), Charsets.UTF_8))
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val stepsArr = o.optJSONArray("steps") ?: JSONArray()
                val steps = buildList {
                    for (j in 0 until stepsArr.length()) {
                        val s = stepsArr.optJSONObject(j) ?: continue
                        add(
                            BrainStep(
                                index = s.optInt("index", j + 1),
                                title = s.optString("title"),
                                status = StepStatus.entries.firstOrNull { it.name == s.optString("status") } ?: StepStatus.DONE,
                                detail = s.optString("detail")
                            )
                        )
                    }
                }
                add(
                    TaskRecord(
                        id = o.optString("id"),
                        command = o.optString("command"),
                        expandedPrompt = o.optString("expandedPrompt"),
                        status = AgentPhase.entries.firstOrNull { it.name == o.optString("status") } ?: AgentPhase.DONE,
                        summary = o.optString("summary"),
                        steps = steps,
                        backend = ControlBackend.entries.firstOrNull { it.name == o.optString("backend") } ?: ControlBackend.ACCESSIBILITY,
                        timestampMs = o.optLong("timestampMs"),
                        durationMs = o.optLong("durationMs")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun add(record: TaskRecord) {
        val safeRecord = record.copy(
            command = BrainSafety.redactSecrets(record.command),
            expandedPrompt = BrainSafety.redactSecrets(record.expandedPrompt),
            summary = BrainSafety.redactSecrets(record.summary)
        )
        val next = (listOf(safeRecord) + state.value).take(50)
        state.value = next
        persist(next)
    }

    fun clear() {
        state.value = emptyList()
        runCatching { file.delete() }
    }

    fun recentMemorySummary(limit: Int = 3): String =
        state.value.take(limit).joinToString("\n") {
            "- ${it.command.take(60)} -> ${it.status.name}: ${it.summary.take(70)}"
        }

    private fun persist(list: List<TaskRecord>) = runCatching {
        val arr = JSONArray()
        list.forEach { r ->
            val stepsArr = JSONArray()
            r.steps.forEach { s ->
                stepsArr.put(
                    JSONObject()
                        .put("index", s.index)
                        .put("title", s.title)
                        .put("status", s.status.name)
                        .put("detail", s.detail)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("command", r.command)
                    .put("expandedPrompt", r.expandedPrompt)
                    .put("status", r.status.name)
                    .put("summary", r.summary)
                    .put("steps", stepsArr)
                    .put("backend", r.backend.name)
                    .put("timestampMs", r.timestampMs)
                    .put("durationMs", r.durationMs)
            )
        }
        val out = file.startWrite()
        try {
            out.write(arr.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}
