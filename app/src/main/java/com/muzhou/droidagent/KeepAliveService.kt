package com.muzhou.droidagent

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.muzhou.droidagent.data.AppLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class KeepAliveService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_EXIT -> exitApplication(startId)
            else -> {
                when (intent?.action) {
                    ACTION_KEEP_AWAKE -> acquireWakeLock()
                    ACTION_ALLOW_SLEEP -> releaseWakeLock()
                }
                try {
                    showNotification()
                } catch (error: IllegalStateException) {
                    Log.w(TAG, "Foreground service promotion was rejected", error)
                    stopSelf(startId)
                } catch (error: SecurityException) {
                    Log.w(TAG, "Foreground service permission is unavailable", error)
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun showNotification() {
        val strings = AppLocale.wrap(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, strings.getString(R.string.keep_alive_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent.makeMainActivity(ComponentName(this, MainActivity::class.java)),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val awake = wakeLock?.isHeld == true
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(strings.getString(R.string.app_name))
            .setContentText(strings.getString(if (awake) R.string.keep_alive_awake else R.string.keep_alive_running))
            .setContentIntent(openApp)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, strings.getString(R.string.keep_alive_exit), notificationAction(ACTION_EXIT))
            .addAction(
                0,
                strings.getString(if (awake) R.string.keep_alive_allow_sleep else R.string.keep_alive_keep_awake),
                notificationAction(if (awake) ACTION_ALLOW_SLEEP else ACTION_KEEP_AWAKE),
            )
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun notificationAction(action: String): PendingIntent = PendingIntent.getService(
        this, 0, Intent(this, KeepAliveService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
    )

    // Acquired explicitly from the ongoing notification and released by its action or on service exit.
    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:keep-awake")
            .apply { acquire() }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun exitApplication(startId: Int) {
        releaseWakeLock()
        getSystemService(ActivityManager::class.java).appTasks.forEach { task ->
            // A task can be removed by the user while handling the notification action.
            runCatching { task.finishAndRemoveTask() }
        }
        val container = (application as DroidAgentApp).container
        container.appScope.launch(Dispatchers.Main.immediate) {
            try {
                withContext(Dispatchers.IO) { container.jobs.killAll() }
            } finally {
                if (stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE)
            }
        }
    }

    companion object {
        private const val TAG = "KeepAliveService"
        private const val CHANNEL_ID = "keep_alive"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_EXIT = "keep_alive.exit"
        private const val ACTION_KEEP_AWAKE = "keep_alive.keep_awake"
        private const val ACTION_ALLOW_SLEEP = "keep_alive.allow_sleep"

        fun syncWhileVisible(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val intent = Intent(context, KeepAliveService::class.java)
            if (!manager.areNotificationsEnabled() ||
                manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
            ) {
                context.stopService(intent)
                return
            }
            try {
                context.startForegroundService(intent)
            } catch (error: IllegalStateException) {
                Log.w(TAG, "Foreground service start was rejected", error)
            } catch (error: SecurityException) {
                Log.w(TAG, "Foreground service permission is unavailable", error)
            }
        }
    }
}
