package com.yagay.yplugs.hosted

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
import android.os.PowerManager
import com.yagay.yplugs.MainActivity
import com.yagay.yplugs.R
import java.util.LinkedHashMap

/** Host-owned foreground service for plugins that need a durable active lifetime. */
class HostedForegroundService : Service() {
    companion object {
        const val ACTION_START = "com.yagay.yplugs.action.FOREGROUND_START"
        const val ACTION_STOP = "com.yagay.yplugs.action.FOREGROUND_STOP"
        const val EXTRA_PLUGIN = "plugin_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        private const val CHANNEL = "yplugs_hosted_active"
        private const val NOTIFICATION_ID = 10901
        private val active = LinkedHashMap<String, Pair<String, String>>()

        fun start(context: Context, pluginId: String, title: String, text: String) {
            val intent = Intent(context, HostedForegroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PLUGIN, pluginId)
                .putExtra(EXTRA_TITLE, title.take(120))
                .putExtra(EXTRA_TEXT, text.take(240))
            runCatching { context.startForegroundService(intent) }
        }

        fun stop(context: Context, pluginId: String) {
            val intent = Intent(context, HostedForegroundService::class.java)
                .setAction(ACTION_STOP)
                .putExtra(EXTRA_PLUGIN, pluginId)
            runCatching { context.startService(intent) }
        }

        @Synchronized
        fun isActive(pluginId: String): Boolean = active.containsKey(pluginId)
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager?.createNotificationChannel(NotificationChannel(CHANNEL, "YPlugs hosted activity", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Keeps enabled plugins running while they perform user-requested work"
                setShowBadge(false)
            })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pluginId = intent?.getStringExtra(EXTRA_PLUGIN)?.takeIf { it.matches(Regex("[a-z][a-z0-9_-]{0,63}")) }
        val action = intent?.action
        if (pluginId != null && action == ACTION_STOP) {
            synchronized(this) { active.remove(pluginId) }
        } else if (pluginId != null) {
            val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "YPlugs" }
            val text = intent?.getStringExtra(EXTRA_TEXT).orEmpty().ifBlank { getString(R.string.app_name) }
            synchronized(this) { active[pluginId] = title to text }
        }
        val snapshot = synchronized(this) { active.entries.map { it.key to it.value } }
        if (snapshot.isEmpty()) {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = buildNotification(snapshot)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            acquireWakeLock()
        } catch (_: RuntimeException) {
            releaseWakeLock()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(snapshot: List<Pair<String, Pair<String, String>>>): Notification {
        val first = snapshot.first()
        val title = if (snapshot.size == 1) first.second.first else "YPlugs · ${snapshot.size} plugins active"
        val text = if (snapshot.size == 1) first.second.second else snapshot.joinToString(" · ") { it.second.first }.take(200)
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("plugin_id", first.first)
        val pending = PendingIntent.getActivity(this, 10901, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder
            .setSmallIcon(R.drawable.ic_manager)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(pending)
            .build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val manager = getSystemService(PowerManager::class.java) ?: return
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "yplugs:hosted").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock
        wakeLock = null
        if (lock != null) runCatching { if (lock.isHeld) lock.release() }
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
