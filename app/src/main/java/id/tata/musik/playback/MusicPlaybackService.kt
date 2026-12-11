package id.tata.musik.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.content.SharedPreferences
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class MusicPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var preferences: SharedPreferences? = null
    private var activeAudioSessionId: Int = 0

    private val audioSessionListener = object : AnalyticsListener {
        override fun onAudioSessionIdChanged(
            eventTime: AnalyticsListener.EventTime,
            audioSessionId: Int
        ) {
            attachAudioEffects(audioSessionId)
        }
    }

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        applyAudioEffects()
    }

    override fun onCreate() {
        super.onCreate()
        val exoPlayer = ExoPlayer.Builder(this).build()
        player = exoPlayer
        mediaSession = MediaSession.Builder(this, exoPlayer).build()
        exoPlayer.addAnalyticsListener(audioSessionListener)
        preferences = getSharedPreferences("tata_musik_preferences", MODE_PRIVATE).also {
            it.registerOnSharedPreferenceChangeListener(settingsListener)
        }
        if (exoPlayer.audioSessionId != 0) attachAudioEffects(exoPlayer.audioSessionId)
    }

    private fun attachAudioEffects(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == activeAudioSessionId) return
        releaseAudioEffects()
        activeAudioSessionId = audioSessionId
        try {
            equalizer = Equalizer(0, audioSessionId)
            bassBoost = BassBoost(0, audioSessionId)
            virtualizer = Virtualizer(0, audioSessionId)
            applyAudioEffects()
        } catch (_: Exception) {
            releaseAudioEffects()
        }
    }

    private fun applyAudioEffects() {
        val prefs = preferences ?: return
        try {
            equalizer?.let { effect ->
                val range = effect.bandLevelRange
                val bandCount = effect.numberOfBands.toInt()
                for (band in 0 until bandCount) {
                    val sourceIndex = if (bandCount <= 1) 0 else
                        (band.toFloat() * 4f / (bandCount - 1)).toInt().coerceIn(0, 4)
                    val requested = prefs.getInt("eq_band_$sourceIndex", 0)
                    val level = requested.coerceIn(range[0].toInt(), range[1].toInt())
                    effect.setBandLevel(band.toShort(), level.toShort())
                }
                effect.enabled = prefs.getBoolean("eq_enabled", false)
            }
            bassBoost?.let { effect ->
                effect.setStrength(prefs.getInt("bass_strength", 500).coerceIn(0, 1000).toShort())
                effect.enabled = prefs.getBoolean("bass_enabled", false)
            }
            virtualizer?.let { effect ->
                val supported = effect.strengthSupported
                effect.setStrength(prefs.getInt("spatial_strength", 450).coerceIn(0, 1000).toShort())
                effect.enabled = prefs.getBoolean("spatial_enabled", false) && supported
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseAudioEffects() {
        try { equalizer?.release() } catch (_: Exception) { }
        try { bassBoost?.release() } catch (_: Exception) { }
        try { virtualizer?.release() } catch (_: Exception) { }
        equalizer = null
        bassBoost = null
        virtualizer = null
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        preferences?.unregisterOnSharedPreferenceChangeListener(settingsListener)
        player?.removeAnalyticsListener(audioSessionListener)
        releaseAudioEffects()
        mediaSession?.release()
        player?.release()
        mediaSession = null
        player = null
        preferences = null
        activeAudioSessionId = 0
        super.onDestroy()
    }
}