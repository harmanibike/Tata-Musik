package id.tata.musik.playback

import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.media.audiofx.Visualizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import java.io.File
import java.util.concurrent.Executors
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.Context
import android.media.AudioManager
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
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private val replayGainExecutor = Executors.newSingleThreadExecutor()
    private var smoothedSpectrum = List(48) { 0f }
    private var preferences: SharedPreferences? = null
    private var activeAudioSessionId: Int = 0
    private val transitionHandler = Handler(Looper.getMainLooper())
    private var transitionAnimator: ValueAnimator? = null
    private var transitionInProgress = false
    private var audioRouteReceiverRegistered = false
    private val audioRouteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && preferences?.getBoolean("pause_on_audio_disconnect", true) == true) player?.pause()
        }
    }
    private val transitionMonitor = object : Runnable {
        override fun run() {
            val prefs = preferences
            val exo = player
            if (prefs != null && exo != null && !transitionInProgress && prefs.getBoolean("crossfade_enabled", false) && exo.isPlaying && exo.hasNextMediaItem() && exo.duration > 0L && exo.duration != androidx.media3.common.C.TIME_UNSET) {
                val fadeMs = prefs.getInt("crossfade_duration_ms", 3000).coerceIn(1000, 8000).toLong()
                val remaining = exo.duration - exo.currentPosition
                if (remaining in 1..fadeMs) startSoftTransition(exo, fadeMs)
            }
            transitionHandler.postDelayed(this, 150L)
        }
    }

    private fun startSoftTransition(exo: ExoPlayer, fadeMs: Long) {
        transitionInProgress = true
        val originalVolume = exo.volume
        val fadeOut = ValueAnimator.ofFloat(originalVolume, 0f).apply {
            duration = (fadeMs / 2L).coerceAtLeast(300L)
            addUpdateListener { if (player === exo) exo.volume = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (player !== exo) { transitionInProgress = false; return }
                    if (exo.isPlaying && exo.hasNextMediaItem()) exo.seekToNextMediaItem()
                    val fadeIn = ValueAnimator.ofFloat(0f, originalVolume).apply {
                        duration = (fadeMs / 2L).coerceAtLeast(300L)
                        addUpdateListener { if (player === exo) exo.volume = it.animatedValue as Float }
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: android.animation.Animator) {
                                if (player === exo) exo.volume = originalVolume
                                transitionInProgress = false
                            }
                        })
                    }
                    transitionAnimator = fadeIn
                    fadeIn.start()
                }
            })
        }
        transitionAnimator = fadeOut
        fadeOut.start()
    }

    private val replayGainListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem?.localConfiguration?.uri?.let { readAndApplyReplayGain(it) }
        }
    }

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
        player?.currentMediaItem?.localConfiguration?.uri?.let { readAndApplyReplayGain(it) }
    }

    override fun onCreate() {
        super.onCreate()
        val exoPlayer = ExoPlayer.Builder(this).build()
        player = exoPlayer
        val routeFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(audioRouteReceiver, routeFilter, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(audioRouteReceiver, routeFilter)
        audioRouteReceiverRegistered = true
        exoPlayer.setAudioAttributes(AudioAttributes.DEFAULT, true)
        val openAppIntent = Intent(this, id.tata.musik.MainActivity::class.java).apply {
            action = "id.tata.musik.OPEN_PLAYER"
            putExtra("open_player", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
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
        exoPlayer.addListener(replayGainListener)
        preferences = getSharedPreferences("tata_musik_preferences", MODE_PRIVATE).also {
            it.registerOnSharedPreferenceChangeListener(settingsListener)
        }
        if (exoPlayer.audioSessionId != 0) attachAudioEffects(exoPlayer.audioSessionId)
        transitionHandler.post(transitionMonitor)
    }

    private fun attachAudioEffects(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == activeAudioSessionId) return
        releaseAudioEffects()
        activeAudioSessionId = audioSessionId
        try {
            equalizer = Equalizer(0, audioSessionId)
            bassBoost = BassBoost(0, audioSessionId)
            virtualizer = Virtualizer(0, audioSessionId)
            loudnessEnhancer = LoudnessEnhancer(audioSessionId)
            attachSpectrumVisualizer(audioSessionId)
            applyAudioEffects()
            player?.currentMediaItem?.localConfiguration?.uri?.let { readAndApplyReplayGain(it) }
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
            loudnessEnhancer?.let { effect ->
                effect.setTargetGain(0)
                effect.enabled = prefs.getBoolean("replaygain_enabled", false)
            }
            virtualizer?.let { effect ->
                val supported = effect.strengthSupported
                effect.setStrength(prefs.getInt("spatial_strength", 450).coerceIn(0, 1000).toShort())
                effect.enabled = prefs.getBoolean("spatial_enabled", false) && supported
            }
        } catch (_: Exception) {
        }
    }

    private fun readAndApplyReplayGain(uri: Uri) {
        val prefs = preferences ?: return
        if (!prefs.getBoolean("replaygain_enabled", false)) {
            try { loudnessEnhancer?.setTargetGain(0) } catch (_: Exception) { }
            return
        }
        val mode = prefs.getString("replaygain_mode", "Track") ?: "Track"
        replayGainExecutor.execute {
            var gainDb = 0f
            var found = false
            var temp: File? = null
            try {
                val mime = contentResolver.getType(uri).orEmpty()
                val extension = when {
                    mime.contains("mpeg") -> "mp3"
                    mime.contains("flac") -> "flac"
                    mime.contains("ogg") || mime.contains("opus") -> "ogg"
                    mime.contains("mp4") || mime.contains("m4a") -> "m4a"
                    mime.contains("wav") -> "wav"
                    else -> uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
                }
                if (extension.isNotBlank()) {
                    val tempFile = File.createTempFile("tata_replaygain_", ".$extension", cacheDir)
                    temp = tempFile
                    contentResolver.openInputStream(uri)?.use { input -> tempFile.outputStream().use { output -> input.copyTo(output) } }
                    val audioFile = org.jaudiotagger.audio.AudioFileIO.read(tempFile)
                    val tag = audioFile.tag
                    val key = if (mode.equals("Album", true)) "REPLAYGAIN_ALBUM_GAIN" else "REPLAYGAIN_TRACK_GAIN"
                    val raw = tag?.getFirst(key)?.ifBlank {
                        if (mode.equals("Album", true)) tag.getFirst("REPLAYGAIN_TRACK_GAIN") else ""
                    }.orEmpty()
                    val match = Regex("([+-]?\\d+(?:\\.\\d+)?)\\s*dB", RegexOption.IGNORE_CASE).find(raw)
                    if (match != null) {
                        gainDb = match.groupValues[1].toFloat()
                        val preamp = prefs.getFloat("replaygain_preamp_db", 0f)
                        val maxBoost = prefs.getFloat("replaygain_max_boost_db", 6f).coerceIn(0f, 6f)
                        gainDb = (gainDb + preamp).coerceIn(-12f, maxBoost)
                        found = true
                    }
                }
            } catch (_: Exception) {
            } finally {
                temp?.delete()
            }
            android.os.Handler(Looper.getMainLooper()).post {
                try {
                    val millibels = if (found) (gainDb * 100f).toInt().coerceIn(-1200, 600) else 0
                    loudnessEnhancer?.setTargetGain(millibels)
                    loudnessEnhancer?.enabled = prefs.getBoolean("replaygain_enabled", false)
                } catch (_: Exception) { }
            }
        }
    }

    private fun releaseAudioEffects() {
        try { equalizer?.release() } catch (_: Exception) { }
        try { bassBoost?.release() } catch (_: Exception) { }
        try { virtualizer?.release() } catch (_: Exception) { }
        try { loudnessEnhancer?.release() } catch (_: Exception) { }
        loudnessEnhancer = null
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
        transitionHandler.removeCallbacks(transitionMonitor)
        if (audioRouteReceiverRegistered) { try { unregisterReceiver(audioRouteReceiver) } catch (_: Exception) { }; audioRouteReceiverRegistered = false }
        transitionAnimator?.cancel()
        player?.volume = 1f
        player?.removeAnalyticsListener(audioSessionListener)
        player?.removeListener(replayGainListener)
        replayGainExecutor.shutdownNow()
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