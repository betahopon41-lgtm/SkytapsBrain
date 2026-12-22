// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * Manages permanent Shizuku detection, permission flow, UserService binding,
 * auto-reconnect when Shizuku restarts, and safe shell-level input injection.
 */
class BrainShizuku(private val context: Context) {
    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE = 7410
    }

    private val statusFlow = MutableStateFlow(ShizukuStatus.NOT_INSTALLED)
    val status = statusFlow.asStateFlow()

    private val permissionGrantedPref = context.applicationContext
        .getSharedPreferences("brain_shizuku", Context.MODE_PRIVATE)

    @Volatile
    private var shell: IBrainShellService? = null
    @Volatile
    private var binding = false
    private var initialized = false

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(context.packageName, BrainShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("brain_shell")
            .debuggable(false)
            .version(2)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            binding = false
            shell = IBrainShellService.Stub.asInterface(service)
            refreshStatus()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binding = false
            shell = null
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
        if (hasPermission()) ensureBound()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        binding = false
        shell = null
        refreshStatus()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            permissionGrantedPref.edit().putBoolean("granted_once", granted).apply()
            refreshStatus()
            if (granted) ensureBound()
        }
    }

    fun init() {
        if (initialized) {
            refreshStatus()
            if (hasPermission()) ensureBound()
            return
        }
        initialized = true
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderReceivedListener) }
        runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }
        runCatching { Shizuku.addRequestPermissionResultListener(permissionResultListener) }
        refreshStatus()
        if (hasPermission()) ensureBound()
    }

    fun isInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    fun isBinderAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean {
        if (!isBinderAlive()) return false
        return runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun isConnected(): Boolean = isBinderAlive() && hasPermission()

    fun refreshStatus(): ShizukuStatus {
        val next = when {
            !isInstalled() && !isBinderAlive() -> ShizukuStatus.NOT_INSTALLED
            !isBinderAlive() -> ShizukuStatus.STOPPED
            !hasPermission() -> ShizukuStatus.NEEDS_PERMISSION
            else -> ShizukuStatus.CONNECTED
        }
        statusFlow.value = next
        if (next == ShizukuStatus.CONNECTED) {
            permissionGrantedPref.edit().putBoolean("granted_once", true).apply()
            ensureBound()
        }
        return next
    }

    fun requestPermission(): Boolean {
        if (!isBinderAlive()) {
            refreshStatus()
            return false
        }
        if (hasPermission()) {
            ensureBound()
            refreshStatus()
            return true
        }
        return runCatching {
            Shizuku.requestPermission(REQUEST_CODE)
            true
        }.getOrDefault(false)
    }

    fun ensureBound() {
        if (shell?.isAlive == true || binding || !isConnected()) return
        binding = true
        runCatching {
            Shizuku.bindUserService(userServiceArgs, connection)
        }.onFailure {
            binding = false
        }
    }

    suspend fun exec(command: String): String? = withContext(Dispatchers.IO) {
        if (!isConnected()) return@withContext null
        ensureBound()
        val svc = shell ?: run {
            // Brief wait if UserService is binding for the first time.
            repeat(6) {
                kotlinx.coroutines.delay(150)
                if (shell != null) return@run shell
            }
            null
        } ?: return@withContext null
        runCatching {
            val out = svc.exec(command)
            if (out.startsWith("ERR:")) null else out
        }.getOrNull()
    }

    suspend fun tap(x: Int, y: Int): Boolean =
        exec("input tap ${x.coerceAtLeast(0)} ${y.coerceAtLeast(0)}") != null

    suspend fun longPress(x: Int, y: Int, durationMs: Long = 650L): Boolean {
        val cx = x.coerceAtLeast(0)
        val cy = y.coerceAtLeast(0)
        return exec("input swipe $cx $cy $cx $cy ${durationMs.coerceIn(450L, 1500L)}") != null
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 350L): Boolean =
        exec("input swipe $x1 $y1 $x2 $y2 ${durationMs.coerceIn(120L, 1500L)}") != null

    suspend fun keyEvent(keyCode: Int): Boolean = exec("input keyevent $keyCode") != null

    suspend fun typeText(text: String): Boolean {
        // Strictly escape for POSIX shell and Android input text (%s for space).
        val safe = text
            .replace("\r", "")
            .replace("\n", "")
            .take(300)
        if (safe.any { it.code > 126 }) {
            // Android `input text` only reliably types ASCII; let Accessibility handle Hindi/Unicode.
            return false
        }
        val escaped = safe
            .replace(" ", "%s")
            .replace("'", "'\"'\"'")
        return exec("input text '$escaped'") != null
    }

    suspend fun launchPackage(packageName: String): Boolean {
        val safePkg = packageName.trim()
        if (!safePkg.matches(Regex("^[a-zA-Z0-9._]+$"))) return false
        return exec("monkey -p $safePkg -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1") != null
    }

    suspend fun dumpUiXml(): String? = exec("uiautomator dump /dev/tty 2>/dev/null")

    fun release() {
        runCatching { Shizuku.removeBinderReceivedListener(binderReceivedListener) }
        runCatching { Shizuku.removeBinderDeadListener(binderDeadListener) }
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionResultListener) }
        runCatching {
            if (shell != null) Shizuku.unbindUserService(userServiceArgs, connection, true)
        }
        shell = null
        binding = false
        initialized = false
    }
}
