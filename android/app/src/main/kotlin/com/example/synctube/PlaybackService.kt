package com.example.synctube

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager

class PlaybackService : Service() {
    companion object {
        private const val CHANNEL = "playback"
        private const val PLAY = "play"
        private const val PAUSE = "pause"
        private const val TAKE_LEADER = "takeLeader"
        private const val RELEASE_LEADER = "releaseLeader"
        var onControl: ((String, Any) -> Unit)? = null
    }

    private data class Card(val title: String, val playing: Boolean, val leader: Boolean?)
    private var card: Card? = null
    private var duration = 0L
    private lateinit var session: MediaSession
    private lateinit var wakeLock: PowerManager.WakeLock

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW))
        }
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SyncTube:Playback")
        session = MediaSession(this, "SyncTube")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { dispatch(PLAY) }
            override fun onPause() { dispatch(PAUSE) }
            override fun onSeekTo(pos: Long) {
                if (duration > 0) onControl?.invoke("seekTo", pos.coerceIn(0L, duration))
            }
            override fun onCustomAction(action: String, extras: Bundle?) { dispatch(action) }
        })
        val openApp = packageManager.getLaunchIntentForPackage(packageName)
        session.setSessionActivity(PendingIntent.getActivity(this, 0, openApp, PendingIntent.FLAG_IMMUTABLE))
        session.isActive = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra("title")
        if (title == null) {
            if (card == null) stopSelf(startId) else intent?.action?.let(::dispatch)
            return START_NOT_STICKY
        }
        val playing = intent.getBooleanExtra("playing", false)
        val leader = if (intent.hasExtra("leader")) intent.getBooleanExtra("leader", false) else null
        val nextCard = Card(title, playing, leader)
        val nextDuration = intent.getLongExtra("duration", 0L)
        if (card?.title != title || duration != nextDuration) {
            duration = nextDuration
            val metadata = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
            if (duration > 0) metadata.putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
            session.setMetadata(metadata.build())
        }
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
        if (duration > 0) actions = actions or PlaybackState.ACTION_SEEK_TO
        val position = intent.getLongExtra("position", 0L).coerceAtLeast(0L)
        val playback = PlaybackState.Builder().setActions(actions)
            .setState(state, position, intent.getFloatExtra("speed", 0f))
        val leaderAction = if (leader == true) RELEASE_LEADER else TAKE_LEADER
        val leaderIcon = if (leader == true) R.drawable.ic_leader_active else R.drawable.ic_leader
        val leaderLabel = if (leader == true) "Release leadership" else "Take leadership"
        if (leader != null) playback.addCustomAction(leaderAction, leaderLabel, leaderIcon)
        session.setPlaybackState(playback.build())

        if (card != nextCard) {
            card = nextCard
            @Suppress("DEPRECATION")
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL)
                else Notification.Builder(this)
            val style = Notification.MediaStyle().setMediaSession(session.sessionToken)
            builder.addAction(if (playing) button(PAUSE, "Pause", android.R.drawable.ic_media_pause)
                else button(PLAY, "Play", android.R.drawable.ic_media_play))
            if (leader != null) {
                builder.addAction(button(leaderAction, leaderLabel, leaderIcon))
                style.setShowActionsInCompactView(0, 1)
            } else {
                style.setShowActionsInCompactView(0)
            }
            val notification = builder.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText("SyncTube")
                .setContentIntent(session.controller.sessionActivity)
                .setStyle(style)
                .setOnlyAlertOnce(true)
                .setOngoing(playing)
                .build()
            startForeground(1, notification)
        }
        // The room WebSocket needs CPU time to answer heartbeats with the screen off.
        if (playing && !wakeLock.isHeld) wakeLock.acquire()
        if (!playing && wakeLock.isHeld) wakeLock.release()
        return START_NOT_STICKY
    }

    private fun button(action: String, label: String, icon: Int): Notification.Action {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        val pending = PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pending).build()
    }

    private fun dispatch(action: String) {
        when (action) {
            PLAY, PAUSE -> onControl?.invoke("setPlaying", action == PLAY)
            TAKE_LEADER, RELEASE_LEADER -> onControl?.invoke("setLeader", action == TAKE_LEADER)
        }
    }

    override fun onDestroy() {
        if (wakeLock.isHeld) wakeLock.release()
        session.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
