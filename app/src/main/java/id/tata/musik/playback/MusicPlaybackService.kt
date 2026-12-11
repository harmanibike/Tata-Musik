package id.tata.musik.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.content.SharedPreferences
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class MusicPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var preferences: SharedPreferences? = null

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        applyAudioEffects()
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()
        mediaSession = MediaSession.Builder(this, player).build()
        preferences = getSharedPreferences("tata_musik_preferences", MODE_PRIVATE).also {
            it.registerOnSharedPreferenceChangeListener(settingsListener)
        }
        try {
            // Session 0 uses the device output mix when the player has not created an audio track yet.
            equalizer = Equalizer(0, player.audioSessionId)
            bassBoost = BassBoost(0, player.audioSessionId)
            virtualizer = Virtualizer(0, player.audioSessionId)
            applyAudioEffects()
        } catch (_: Exception) {
            releaseAudioEffects()
        }
    }

    private fun applyAudioEffects() {
        val prefs = preferences ?: return
        try {
            equalizer?.let { effect ->
                val enabled = prefs.getBoolean("eq_enabled", false)
                val range = effect.bandLevelRange
                val bandCount = effect.numberOfBands.toInt()
                for (band in 0 until bandCount) {
                    val sourceIndex = if (bandCount <= 1) 0 else
                        (band.toFloat() * 4f / (bandCount - 1)).toInt().coerceIn(0, 4)
                    val requested = prefs.getInt("eq_band_$sourceIndex", 0)
                    val level = requested.coerceIn(range[0].toInt(), range[1].toInt())
                    effect.setBandLevel(band.toShort(), level.toShort())
                }
                effect.enabled = enabled
            }
            bassBoost?.let { effect ->
                val enabled = prefs.getBoolean("bass_enabled", false)
                val strength = prefs.getInt("bass_strength", 500).coerceIn(0, 1000)
                effect.setStrength(strength.toShort())
                effect.enabled = enabled
            }
            virtualizer?.let { effect ->
                val enabled = prefs.getBoolean("spatial_enabled", false) && effect.strengthSupported
                val strength = prefs.getInt("spatial_strength", 450).coerceIn(0, 1000)
                effect.setStrength(strength.toShort())
                effect.enabled = enabled
            }
        } catch (_: Exception) {
            // Beberapa perangkat/ROM tidak menyediakan dukungan efek audio.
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
        releaseAudioEffects()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        preferences = null
        super.onDestroy()
    }
}
