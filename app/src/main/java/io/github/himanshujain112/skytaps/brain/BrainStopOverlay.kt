// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Always-visible compact floating STOP pill shown while Skytaps Brain executes a task.
 * Uses TYPE_ACCESSIBILITY_OVERLAY when AccessibilityService context is provided, or
 * TYPE_APPLICATION_OVERLAY if overlay permission is granted.
 */
class BrainStopOverlay(
    private val context: Context,
    private val useAccessibilityOverlay: Boolean
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private var statusView: TextView? = null
    private var onStopCallback: (() -> Unit)? = null

    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()

    fun show(statusText: String, onStop: () -> Unit) {
        onStopCallback = onStop
        mainHandler.post {
            if (!useAccessibilityOverlay && !Settings.canDrawOverlays(context)) return@post
            if (root == null) {
                val container = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(8), dp(8), dp(8))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(24).toFloat()
                        setColor(Color.rgb(19, 22, 34))
                        setStroke(dp(1), Color.rgb(124, 92, 255))
                    }
                    elevation = dp(8).toFloat()
                }
                val text = TextView(context).apply {
                    setTextColor(Color.WHITE)
                    textSize = 13f
                    maxLines = 1
                    setPadding(0, 0, dp(10), 0)
                }
                val stopBtn = TextView(context).apply {
                    this.text = "STOP"
                    setTextColor(Color.WHITE)
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(Color.rgb(217, 45, 70))
                    }
                    setOnClickListener { onStopCallback?.invoke() }
                }
                container.addView(text, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                container.addView(stopBtn)

                val type = if (useAccessibilityOverlay) {
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                } else {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                }
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = dp(46)
                }
                runCatching {
                    wm.addView(container, params)
                    root = container
                    statusView = text
                }
            }
            statusView?.text = statusText.take(28)
        }
    }

    fun hide() {
        mainHandler.post {
            root?.let { view ->
                runCatching {
                    if (view.parent != null) wm.removeViewImmediate(view)
                }
            }
            root = null
            statusView = null
        }
    }
}
