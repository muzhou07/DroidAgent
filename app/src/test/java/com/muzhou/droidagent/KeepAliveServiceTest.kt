package com.muzhou.droidagent

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeepAliveServiceTest {
    @Test
    fun servicePostsOneOngoingNotificationAndSurvivesTaskRemoval() {
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        val service = controller.get()
        val shadow = shadowOf(service)
        val start = Intent(service, KeepAliveService::class.java)
        val manager = service.getSystemService(NotificationManager::class.java)
        try {
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(start, 0, 1))
            service.onStartCommand(start, 0, 2)
            val notification = shadow.lastForegroundNotification
            assertEquals(1, shadowOf(manager).allNotifications.size)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, service.foregroundServiceType)
            assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(notification.channelId).importance)
            assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertEquals(MainActivity::class.java.name, shadowOf(notification.contentIntent).savedIntent.component?.className)
            assertTrue(notification.actions.any { it.title == service.getString(R.string.keep_alive_exit) })
            assertNull(ShadowPowerManager.getLatestWakeLock())

            val info = service.packageManager.getServiceInfo(ComponentName(service, KeepAliveService::class.java), 0)
            assertFalse(info.exported)
            assertEquals(0, info.flags and ServiceInfo.FLAG_STOP_WITH_TASK)
        } finally {
            controller.destroy()
        }
        assertTrue(shadow.notificationShouldRemoved)
    }

    @Test
    fun notificationActionsToggleWakeLockAndDestructionReleasesIt() {
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        val service = controller.get()
        service.onStartCommand(Intent(service, KeepAliveService::class.java), 0, 1)
        fun action(title: Int, startId: Int) {
            val notification = shadowOf(service).lastForegroundNotification
            val selected = notification.actions.single { it.title == service.getString(title) }
            service.onStartCommand(shadowOf(selected.actionIntent).savedIntent, 0, startId)
        }

        try {
            action(R.string.keep_alive_keep_awake, 2)
            assertTrue(ShadowPowerManager.getLatestWakeLock().isHeld)
            action(R.string.keep_alive_allow_sleep, 3)
            assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
            action(R.string.keep_alive_keep_awake, 4)
            assertTrue(ShadowPowerManager.getLatestWakeLock().isHeld)
        } finally {
            controller.destroy()
        }
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
    }

    @Test
    fun disabledNotificationsDoNotStartTheService() {
        val context: Application = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(false)
        KeepAliveService.syncWhileVisible(context)
        assertNull(shadowOf(context).nextStartedService)
    }
}
