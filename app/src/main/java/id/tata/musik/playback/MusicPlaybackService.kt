package id.tata.musik.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.media.audiofx.Visualizer
import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
import androidx.media3.common.AudioAttributes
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
    private var visualizer: Visualizer? = null
    private var smoothedSpectrum = List(48) { 0f }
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
        exoPlayer.setAudioAttributes(AudioAttributes.DEFAULT, true)
        val openAppIntent = Intent(this, id.tata.musik.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(sessionActivity)
            .build()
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
            attachSpectrumVisualizer(audioSessionId)
            applyAudioEffects()
        } catch (_: Exception) {
            releaseAudioEffects()
        }
    }

    private fun attachSpectrumVisualizer(audioSessionId: Int) {
        try {
            visualizer?.release()
            val effect = Visualizer(audioSessionId)
            effect.captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
            effect.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer,
                    waveform: ByteArray,
                    samplingRate: Int
                ) = Unit

                override fun onFftDataCapture(
                    visualizer: Visualizer,
                    fft: ByteArray,
                    samplingRate: Int
                ) {
                    val binCount = fft.size / 2
                    if (binCount < 4) return
                    val next = MutableList(48) { band ->
                        val start = (Math.pow((binCount - 1).toDouble(), band / 48.0).toInt())
                            .coerceAtLeast(1)
                        val end = Math.pow((binCount - 1).toDouble(), (band + 1) / 48.0)
                            .toInt().coerceAtLeast(start + 1)
                        var peak = 0.0
                        for (bin in start until end.coerceAtMost(binCount)) {
                            val real = fft[bin * 2].toInt()
                            val imaginary = fft[bin * 2 + 1].toInt()
                            val magnitude = kotlin.math.sqrt(
                                (real * real + imaginary * imaginary).toDouble()
                            )
                            if (magnitude > peak) peak = magnitude
                        }
                        val normalized = (
                            kotlin.math.ln(1.0 + peak) / kotlin.math.ln(181.0)
                        ).toFloat().coerceIn(0f, 1f)
                        (smoothedSpectrum[band] * 0.58f + normalized * 0.42f)
                            .coerceIn(0f, 1f)
                    }
                    smoothedSpectrum = next
                    AudioSpectrum.publish(next)
                }
            }, (Visualizer.getMaxCaptureRate() / 2).coerceAtLeast(1), false, true)
            effect.enabled = true
            visualizer = effect
        } catch (_: Exception) {
            AudioSpectrum.clear()
            try { visualizer?.release() } catch (_: Exception) { }
            visualizer = null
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
        try { visualizer?.enabled = false; visualizer?.release() } catch (_: Exception) { }
        visualizer = null
        smoothedSpectrum = List(48) { 0f }
        AudioSpectrum.clear()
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