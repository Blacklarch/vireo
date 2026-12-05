// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps Vireo's process in the foreground while sessions are open, so Android is less likely to
 * stop the shells when the app is in the background. Android can still stop the process under
 * memory pressure, on force stop or on reboot; shells that end that way cannot be recovered.
 */
class TerminalService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(Channel, "Running sessions", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Vireo keeps terminal sessions open in the background"
                setShowBadge(false)
            },
        )
        val workspace = vireo.workspace
        promote(notification(workspace.sessionCount.value))
        scope.launch {
            combine(workspace.sessionCount, workspace.keepAlive) { count, keep -> count to keep }.collect { (count, keep) ->
                if (count == 0 || !keep) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    manager.notify(NotificationId, notification(count))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ActionExit) {
            vireo.workspace.exitAll()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        promote(notification(vireo.workspace.sessionCount.value))
        // Shells cannot be recreated after the process dies, so Android should not restart the service empty.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun promote(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NotificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NotificationId, notification)
        }
    }

    private fun notification(count: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val exit = PendingIntent.getService(
            this, 1, Intent(this, TerminalService::class.java).setAction(ActionExit),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, Channel)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentTitle(if (count == 1) "1 session running" else "$count sessions running")
            .setContentText("Tap to return to Vireo")
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(null, "Exit", exit).build())
            .build()
    }

    internal companion object {
        private const val Channel = "sessions"
        private const val NotificationId = 1
        private const val ActionExit = "org.blacklarch.vireo.EXIT"

        /** Starts the service when it should run. Call only while a Vireo window is visible. */
        fun sync(context: Context) {
            val workspace = context.vireo.workspace
            if (workspace.keepAlive.value && workspace.sessionCount.value > 0) {
                runCatching { context.startForegroundService(Intent(context, TerminalService::class.java)) }
            }
        }
    }
}
