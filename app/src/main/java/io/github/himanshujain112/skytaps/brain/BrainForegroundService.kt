// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.himanshujain112.skytaps.MainActivity
import io.github.himanshujain112.skytaps.R
import io.github.himanshujain112.skytaps.Skytaps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persistent foreground service keeping Skytaps Brain alive even if the user closes
 * the app from Recents. Shows live progress and an instant STOP notification action.
 */
class BrainForegroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "skytaps_brain_agent"
        private const val NOTIFICATION_ID = 8201
        private const val ACTION_START = "io.github.himanshujain112.skytaps.brain.START"
        private const val ACTION_UPDATE = "io.github.himanshujain112.skytaps.brain.UPDATE"
        private const val ACTION_DISMISS = "io.github.himanshujain112.skytaps.brain.DISMISS"
        private const val ACTION_USER_STOP = "io.github.himanshujain112.skytaps.brain.USER_STOP"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_STEP = "step"

        private val runningFlow = MutableStateFlow(false)
        val running = runningFlow.asStateFlow()

        fun start(context: Context, statusText: String = "Skytaps Brain active") {
            val intent = Intent(context, BrainForegroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_TEXT, statusText)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun update(context: Context, statusText: String, stepLabel: String = "") {
            if (!runningFlow.value) return
            val intent = Intent(context, BrainForegroundService::class.java)
                .setAction(ACTION_UPDATE)
                .putExtra(EXTRA_TEXT, statusText)
                .putExtra(EXTRA_STEP, stepLabel)
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, BrainForegroundService::class.java).setAction(ACTION_DISMISS)
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_USER_STOP -> {
                (application as? Skytaps)?.brain?.stop()
                runningFlow.value = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DISMISS -> {
                // Only remove the foreground notification; never cancel a newly-started agent job.
                if ((application as? Skytaps)?.brain?.state?.value?.running != true) {
                    runningFlow.value = false
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                val step = intent.getStringExtra(EXTRA_STEP).orEmpty()
                val title = if (step.isNotBlank()) "Skytaps Brain · $step" else "Skytaps Brain"
                getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIFICATION_ID, buildNotification(title, text))
                return START_STICKY
            }
            else -> {
                val text = intent?.getStringExtra(EXTRA_TEXT).orEmpty().ifBlank { "Agent ready / एजेंट तैयार" }
                runCatching {
                    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    } else 0
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification("Skytaps Brain", text), fgsType)
                    runningFlow.value = true
                }.onFailure {
                    stopSelf()
                }
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep running if the user swipes Skytaps Brain from Recents!
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        runningFlow.value = false
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Skytaps Brain Agent", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows live status and STOP button while Skytaps Brain controls your phone."
                }
            )
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, BrainForegroundService::class.java).setAction(ACTION_USER_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_spark)
            .setContentTitle(title)
            .setContentText(text.take(120))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_stop, "STOP", stopIntent)
            .build()
    }
}
