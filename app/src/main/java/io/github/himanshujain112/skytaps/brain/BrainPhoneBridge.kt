// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import io.github.himanshujain112.skytaps.control.AppName
import io.github.himanshujain112.skytaps.control.PhoneService
import io.github.himanshujain112.skytaps.control.resolveApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

private val brainHardBlockedPackages = setOf(
    "com.android.permissioncontroller",
    "com.google.android.permissioncontroller",
    "com.android.packageinstaller",
    "com.google.android.packageinstaller",
    "com.android.vending.billing"
)

private val appFallbackPackages = mapOf(
    "settings" to "com.android.settings",
    "setting" to "com.android.settings",
    "सेटिंग्स" to "com.android.settings",
    "सेटिंग" to "com.android.settings",
    "chrome" to "com.android.chrome",
    "क्रोम" to "com.android.chrome",
    "youtube" to "com.google.android.youtube",
    "यूट्यूब" to "com.google.android.youtube",
    "whatsapp" to "com.whatsapp",
    "gmail" to "com.google.android.gm",
    "maps" to "com.google.android.apps.maps",
    "play store" to "com.android.vending",
    "camera" to "com.android.camera",
    "clock" to "com.google.android.deskclock"
)

/**
 * Reads the current active screen safely for Skytaps Brain.
 * Allows reading Settings app (so "Settings kholo" works), while STILL hiding
 * every password field's text and never exposing credential values.
 */
fun PhoneService.brainReadScreen(): ScreenSnapshot? {
    val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
    val pkg = root.packageName?.toString().orEmpty()
    val metrics = resources.displayMetrics
    if (pkg in brainHardBlockedPackages) {
        return ScreenSnapshot(
            packageName = pkg,
            windowTitle = "Protected system dialog",
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            nodes = emptyList(),
            hasPasswordField = false,
            source = ControlBackend.ACCESSIBILITY
        )
    }

    val nodes = mutableListOf<UiNodeSnapshot>()
    var hasPassword = false
    var visited = 0

    fun walk(node: AccessibilityNodeInfo, depth: Int) {
        if (++visited > 1100 || depth > 40 || nodes.size >= 110) return
        if (!node.isVisibleToUser) return
        val isPwd = node.isPassword
        if (isPwd) hasPassword = true

        val rect = Rect().also { runCatching { node.getBoundsInScreen(it) } }
        val text = if (isPwd) "" else node.text?.toString()?.trim()?.take(100).orEmpty()
        val desc = if (isPwd) "" else node.contentDescription?.toString()?.trim()?.take(100).orEmpty()
        val hint = if (isPwd) "" else node.hintText?.toString()?.trim()?.take(80).orEmpty()
        val clickable = node.isClickable && node.isEnabled
        val editable = node.isEditable && node.isEnabled
        val scrollable = node.isScrollable && node.isEnabled
        val longClickable = node.isLongClickable && node.isEnabled

        val useful = !rect.isEmpty && (clickable || editable || scrollable || longClickable || isPwd || text.isNotBlank() || desc.isNotBlank())
        if (useful) {
            @Suppress("DEPRECATION")
            val checked = node.isCheckable && node.isChecked
            nodes.add(
                UiNodeSnapshot(
                    index = nodes.size,
                    label = hint,
                    description = desc,
                    text = text,
                    viewId = node.viewIdResourceName.orEmpty(),
                    className = node.className?.toString().orEmpty(),
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                    clickable = clickable,
                    longClickable = longClickable,
                    editable = editable,
                    scrollable = scrollable,
                    checkable = node.isCheckable,
                    checked = checked,
                    focused = node.isFocused,
                    isPassword = isPwd
                )
            )
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            walk(child, depth + 1)
        }
    }

    runCatching { walk(root, 0) }
    val title = runCatching {
        windows.firstOrNull { it.isActive }?.title?.toString().orEmpty()
    }.getOrDefault("")
    return ScreenSnapshot(
        packageName = pkg,
        windowTitle = title,
        width = metrics.widthPixels,
        height = metrics.heightPixels,
        nodes = nodes,
        hasPasswordField = hasPassword,
        source = ControlBackend.ACCESSIBILITY
    )
}

private fun PhoneService.findLiveNodeByBounds(target: UiNodeSnapshot): AccessibilityNodeInfo? {
    val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
    val r = Rect()
    var best: AccessibilityNodeInfo? = null
    var visited = 0
    fun walk(node: AccessibilityNodeInfo, depth: Int) {
        if (best != null || ++visited > 1100 || depth > 40) return
        if (!node.isVisibleToUser) return
        runCatching { node.getBoundsInScreen(r) }
        if (r.left == target.left && r.top == target.top && r.right == target.right && r.bottom == target.bottom) {
            best = node
            return
        }
        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            walk(child, depth + 1)
        }
    }
    runCatching { walk(root, 0) }
    return best
}

fun PhoneService.brainTapNode(target: UiNodeSnapshot): Boolean {
    var node: AccessibilityNodeInfo? = findLiveNodeByBounds(target) ?: return false
    repeat(4) {
        val current = node ?: return false
        if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        node = current.parent
    }
    return false
}

suspend fun PhoneService.brainTapCoords(x: Int, y: Int): Boolean =
    dispatchGestureWait(Path().apply { moveTo(x.toFloat().coerceAtLeast(1f), y.toFloat().coerceAtLeast(1f)) }, 60L)

suspend fun PhoneService.brainLongPress(x: Int, y: Int, durationMs: Long = 650L): Boolean =
    dispatchGestureWait(
        Path().apply { moveTo(x.toFloat().coerceAtLeast(1f), y.toFloat().coerceAtLeast(1f)) },
        durationMs.coerceIn(500L, 1500L)
    )

suspend fun PhoneService.brainSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 350L): Boolean =
    dispatchGestureWait(
        Path().apply {
            moveTo(x1.toFloat().coerceAtLeast(1f), y1.toFloat().coerceAtLeast(1f))
            lineTo(x2.toFloat().coerceAtLeast(1f), y2.toFloat().coerceAtLeast(1f))
        },
        durationMs.coerceIn(120L, 1500L)
    )

private suspend fun PhoneService.dispatchGestureWait(path: Path, durationMs: Long): Boolean =
    suspendCancellableCoroutine { cont ->
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val accepted = runCatching {
            dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            }, null)
        }.getOrDefault(false)
        if (!accepted && cont.isActive) cont.resume(false)
    }

private fun PhoneService.findEditableNode(hint: String): AccessibilityNodeInfo? {
    val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
    val q = hint.trim().lowercase()
    var focusedEdit: AccessibilityNodeInfo? = null
    var matchEdit: AccessibilityNodeInfo? = null
    var anyEdit: AccessibilityNodeInfo? = null
    var visited = 0

    fun walk(node: AccessibilityNodeInfo, depth: Int) {
        if (++visited > 1100 || depth > 40) return
        if (!node.isVisibleToUser) return
        if (node.isEditable && node.isEnabled && !node.isPassword) {
            if (anyEdit == null) anyEdit = node
            if (node.isFocused) focusedEdit = node
            if (q.isNotBlank()) {
                val combined = "${node.viewIdResourceName.orEmpty()} ${node.hintText?.toString().orEmpty()} ${node.contentDescription?.toString().orEmpty()} ${node.text?.toString().orEmpty()}".lowercase()
                if (combined.contains(q)) matchEdit = node
            }
        }
        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            walk(child, depth + 1)
        }
    }
    runCatching { walk(root, 0) }
    return matchEdit ?: focusedEdit ?: anyEdit
}

fun PhoneService.brainTypeText(text: String, targetHint: String, submit: Boolean): Boolean {
    val node = findEditableNode(targetHint) ?: return false
    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    val args = Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
    }
    val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    if (ok && submit) {
        node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }
    return ok
}

fun PhoneService.brainClearText(targetHint: String): Boolean {
    val node = findEditableNode(targetHint) ?: return false
    val args = Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
    }
    return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
}

fun PhoneService.brainPressEnter(): Boolean {
    val node = findEditableNode("") ?: runCatching {
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    }.getOrNull() ?: return false
    return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
}

fun PhoneService.brainScroll(down: Boolean): Boolean {
    val root = runCatching { rootInActiveWindow }.getOrNull() ?: return false
    val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
    var target: AccessibilityNodeInfo? = null
    var visited = 0
    fun walk(node: AccessibilityNodeInfo, depth: Int) {
        if (target != null || ++visited > 900 || depth > 35) return
        if (node.isVisibleToUser && node.isScrollable && node.isEnabled) {
            target = node
            return
        }
        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            walk(child, depth + 1)
        }
    }
    runCatching { walk(root, 0) }
    return target?.performAction(action) ?: false
}

fun PhoneService.brainGlobalAction(key: String): Boolean {
    val action = when (key.lowercase()) {
        "back" -> AccessibilityService.GLOBAL_ACTION_BACK
        "home" -> AccessibilityService.GLOBAL_ACTION_HOME
        "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
        "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        else -> return false
    }
    return runCatching { performGlobalAction(action) }.getOrDefault(false)
}

fun PhoneService.brainTakeSystemScreenshot(): Boolean =
    runCatching { performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }.getOrDefault(false)

suspend fun PhoneService.brainCaptureVisionJpeg(): String? = withContext(Dispatchers.Default) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext null
    val bitmap = suspendCancellableCoroutine<Bitmap?> { cont ->
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val bmp = runCatching {
                        Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                            .also { screenshot.hardwareBuffer.close() }
                    }.getOrNull()
                    if (cont.isActive) cont.resume(bmp)
                }

                override fun onFailure(errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }
            })
        }.onFailure {
            if (cont.isActive) cont.resume(null)
        }
    } ?: return@withContext null

    return@withContext runCatching {
        val maxSide = 960
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
        } else bitmap
        ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }.getOrNull().also {
        runCatching { bitmap.recycle() }
    }
}

fun PhoneService.brainFindAppPackage(name: String): String? {
    val clean = name.trim().lowercase()
    if (clean.isBlank()) return null
    appFallbackPackages[clean]?.let { pkg ->
        if (runCatching { packageManager.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)) {
            return pkg
        }
    }
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    @Suppress("DEPRECATION")
    val resolved = runCatching { packageManager.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    val apps = resolved
        .filter { it.activityInfo.packageName != packageName }
        .map { AppName(it.loadLabel(packageManager).toString(), it.activityInfo.packageName) }
    val match = resolveApp(name, apps, spoken = true)
        ?: apps.firstOrNull { it.label.lowercase().contains(clean) }
    return match?.packageName ?: appFallbackPackages[clean]
}

fun PhoneService.brainOpenApp(name: String): Boolean {
    val clean = name.trim().lowercase()
    if (clean in setOf("settings", "setting", "सेटिंग्स", "सेटिंग")) {
        return runCatching {
            startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }
    val pkg = brainFindAppPackage(name) ?: return false
    val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return false
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching {
        startActivity(launch)
        true
    }.getOrDefault(false)
}
