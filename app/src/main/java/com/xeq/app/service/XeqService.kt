package com.xeq.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.xeq.app.MainActivity
import com.xeq.app.R
import com.xeq.app.XeqApp
import com.xeq.app.audio.DeviceInfo
import com.xeq.app.audio.EngineMode
import com.xeq.app.audio.DeviceMonitor
import com.xeq.app.model.OutputKinds

/**
 * Keeps the effect alive on the global session. Without a foreground service the effect is
 * released as soon as the UI process is gone.
 */
class XeqService : Service() {

    companion object {
        const val ACTION_TOGGLE = "com.xeq.app.action.TOGGLE"

        private const val CHANNEL = "xeq"
        private const val NOTIF_ID = 42

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var app: XeqApp
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        app = applicationContext as XeqApp
        createChannel()
        app.engine.onChanged = { handler.post { refreshNotification() } }
        app.monitor.start { device -> handler.post { onDevice(device) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isRunning = true
        startForeground(NOTIF_ID, buildNotification())

        if (intent?.action == ACTION_TOGGLE) {
            app.update { it.copy(enabled = !it.enabled) }
        }
        applyCurrent()
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        app.monitor.stop()
        app.engine.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun onDevice(device: DeviceInfo) {
        val state = app.state.value
        if (state.autoApply) {
            val binding = app.monitor.resolve(state, device)
            if (binding != null && state.presets.any { it.id == binding.presetId }) {
                app.update { it.copy(activePresetId = binding.presetId) }
            }
        }
        applyCurrent()
        refreshNotification()
    }

    fun applyCurrent() {
        val state = app.state.value
        if (!state.enabled) {
            // Keep the handle: releasing it would give control to another client.
            if (app.engine.isRunning) app.engine.setEnabled(false) else app.engine.stop()
            return
        }
        if (!app.engine.isRunning) {
            app.engine.start(0)
        }
        app.engine.setEnabled(true)
        val preset = state.presets.firstOrNull { it.id == state.activePresetId } ?: return
        app.engine.apply(preset, state.limiter, state.autoGain)
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) != null) return
        val channel = NotificationChannel(
            CHANNEL,
            getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val state = app.state.value
        val preset = state.presets.firstOrNull { it.id == state.activePresetId }
        val device = app.monitor.current()
        val presetName = preset?.name ?: "no preset"
        val text = when {
            !state.enabled -> "Equalizer off"
            app.engine.mode == EngineMode.NO_CONTROL -> "Effect owned by another app"
            app.engine.mode == EngineMode.UNSUPPORTED -> "Global effect not available"
            else -> "$presetName -> ${OutputKinds.label(device.kind)} ${device.name}"
        }

        val intent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_eq)
            .setContentTitle("Xeq")
            .setContentText(text)
            .setContentIntent(intent)
            .setOngoing(state.enabled)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun refreshNotification() {
        if (!isRunning) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }
}
