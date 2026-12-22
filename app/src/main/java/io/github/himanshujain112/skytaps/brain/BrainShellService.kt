// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService running in shell/root privilege context.
 * Executes bounded shell actions for tap/swipe/keyevent/launch/screencap fallback.
 */
class BrainShellService : IBrainShellService.Stub() {
    override fun exec(command: String): String {
        return try {
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(8, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return "ERR:TIMEOUT"
            }
            val output = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use {
                it.readText().take(4096)
            }
            if (process.exitValue() == 0) output else "ERR:${process.exitValue()}:$output"
        } catch (e: Exception) {
            "ERR:${e.javaClass.simpleName}:${e.message}"
        }
    }

    override fun isAlive(): Boolean = true

    override fun destroy() {
        exitProcess(0)
    }
}
