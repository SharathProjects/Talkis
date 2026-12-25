package com.sharathcm17.talkies

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState

/** Keeps playback alive in the background and shows the controls in the notification shade. */
class PlaybackService : Service() {
    private lateinit var session: MediaSession

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "Talkies").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { if (!Engine.playing) Engine.toggle() }
                override fun onPause() = Engine.pause()
                override fun onSkipToNext() = Engine.skip(1)
                override fun onSkipToPrevious() = Engine.skip(-1)
                override fun onSeekTo(pos: Long) = Engine.seek(pos)
                override fun onStop() = Engine.stop()
            })
            isActive = true
        }
        Engine.onChange = ::update
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        startForeground(1, notification())
        when (i?.action) {
            "prev" -> Engine.skip(-1); "toggle" -> Engine.toggle(); "next" -> Engine.skip(1); "stop" -> Engine.stop()
        }
        update()
        return START_NOT_STICKY
    }

    private fun update() {
        if (Engine.current == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        getSystemService(NotificationManager::class.java).notify(1, notification())
    }

    private fun title() = Engine.current?.let { if (Vault.owns(it)) "Private video" else it.name.substringBeforeLast('.') }.orEmpty()

    private fun notification(): Notification {
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title())
            .putString(MediaMetadata.METADATA_KEY_ARTIST, Engine.current?.artist.orEmpty())
            .putLong(MediaMetadata.METADATA_KEY_DURATION, Engine.duration).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
            .setState(if (Engine.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, Engine.position, Engine.speed).build())
        val target = if (Engine.current?.isVideo == false) MainActivity::class.java else PlayerActivity::class.java
        return Notification.Builder(this, "play")
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(title())
            .setContentText(Engine.tv?.let { "Playing on ${it.displayName}" } ?: Engine.current?.artist)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(Engine.playing)
            .addAction(action("prev", "Previous", android.R.drawable.ic_media_previous))
            .addAction(if (Engine.playing) action("toggle", "Pause", android.R.drawable.ic_media_pause) else action("toggle", "Play", android.R.drawable.ic_media_play))
            .addAction(action("next", "Next", android.R.drawable.ic_media_next))
            .addAction(action("stop", "Close", android.R.drawable.ic_menu_close_clear_cancel))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun action(name: String, label: String, icon: Int) = Notification.Action.Builder(
        Icon.createWithResource(this, icon), label,
        PendingIntent.getService(this, 0, Intent(this, PlaybackService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE),
    ).build()

    override fun onTaskRemoved(i: Intent?) { if (!Engine.playing) Engine.stop() }

    override fun onDestroy() { Engine.onChange = {}; session.release(); super.onDestroy() }
}
