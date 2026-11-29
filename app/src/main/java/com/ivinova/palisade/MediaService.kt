package com.ivinova.palisade

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import org.mozilla.geckoview.MediaSession

/**
 * Foreground "now playing" service: keeps Palisade alive while audio/video plays in the background
 * and shows play/pause controls in the notification shade and on the lock screen.
 */
class MediaService : Service() {
    companion object {
        private const val CHANNEL = "media"
        private const val ID = 7
        private const val ACTION_PLAY = "play"
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_STOP = "stop"

        var media: MediaSession? = null
        var title: String = ""
        var artist: String = ""
        var playing = false
        private var running = false

        /** Called whenever playback state changes. Starts, updates or stops the service. */
        fun update(ctx: Context) {
            val app = ctx.applicationContext
            if (media == null) {
                if (running) app.stopService(Intent(app, MediaService::class.java))
                return
            }
            if (!running && !playing) return
            try {
                app.startForegroundService(Intent(app, MediaService::class.java))
            } catch (e: Exception) {
                // Android may refuse to start it while we're in the background; playback still works in front.
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Media playback", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> media?.play()
            ACTION_PAUSE -> media?.pause()
            ACTION_STOP -> { media?.stop(); media = null; playing = false }
        }
        if (media == null) {
            running = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        ServiceCompat.startForeground(this, ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun action(a: String) = PendingIntent.getService(
        this, a.hashCode(), Intent(this, MediaService::class.java).setAction(a),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(if (playing) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
        .setContentTitle(title.ifEmpty { "Playing in Palisade" })
        .setContentText(artist)
        .setOngoing(playing)
        .setSilent(true)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (playing) "Pause" else "Play",
            action(if (playing) ACTION_PAUSE else ACTION_PLAY)
        )
        .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", action(ACTION_STOP))
        .build()
}
