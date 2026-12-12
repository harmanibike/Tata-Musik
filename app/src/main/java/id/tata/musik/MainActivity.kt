package id.tata.musik

import android.Manifest
import android.content.pm.PackageManager
import android.content.ContentValues
import android.widget.Toast
import android.os.Build
import android.os.Bundle
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import id.tata.musik.playback.MusicPlaybackService
import id.tata.musik.playback.AudioSpectrum
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.palette.graphics.Palette
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.tata.musik.data.LibraryScanResult
import id.tata.musik.data.LocalMusicRepository
import id.tata.musik.data.Track

private val Background = Color(0xFF101210)
private val SurfaceDark = Color(0xFF1B201C)
private val Accent = Color(0xFFB8F34A)

class MainActivity : ComponentActivity() {
    private data class PendingMetadataEdit(val track: Track, val title: String, val artist: String, val album: String)
    private var pendingMetadataEdit: PendingMetadataEdit? = null
    private var refreshLibrary by mutableIntStateOf(0)
    private var openPlayerRequest by mutableIntStateOf(0)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController by mutableStateOf<MediaController?>(null)
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshLibrary++ }
    private val metadataWriteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val edit = pendingMetadataEdit
        pendingMetadataEdit = null
        if (result.resultCode == RESULT_OK && edit != null) applyMetadataEdit(edit)
        else if (edit != null) Toast.makeText(this, "Izin mengubah metadata dibatalkan", Toast.LENGTH_SHORT).show()
    }
    private fun requestMetadataEdit(track: Track, title: String, artist: String, album: String) {
        val edit = PendingMetadataEdit(track, title.trim(), artist.trim(), album.trim())
        if (edit.title.isBlank()) { Toast.makeText(this, "Judul lagu tidak boleh kosong", Toast.LENGTH_SHORT).show(); return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                pendingMetadataEdit = edit
                val request = android.provider.MediaStore.createWriteRequest(contentResolver, listOf(track.uri))
                metadataWriteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (error: Exception) { pendingMetadataEdit = null; Toast.makeText(this, "Tidak dapat meminta izin edit", Toast.LENGTH_LONG).show() }
        } else applyMetadataEdit(edit)
    }
    private fun applyMetadataEdit(edit: PendingMetadataEdit) {
        try {
            val values = ContentValues().apply {
                put(android.provider.MediaStore.Audio.Media.TITLE, edit.title)
                put(android.provider.MediaStore.Audio.Media.ARTIST, edit.artist.ifBlank { "Unknown artist" })
                put(android.provider.MediaStore.Audio.Media.ALBUM, edit.album.ifBlank { "Unknown album" })
            }
            if (contentResolver.update(edit.track.uri, values, null, null) > 0) {
                Toast.makeText(this, "Metadata lagu berhasil diperbarui", Toast.LENGTH_SHORT).show()
                refreshLibrary++
            } else Toast.makeText(this, "Metadata tidak berubah. Periksa izin file.", Toast.LENGTH_LONG).show()
        } catch (error: Exception) { Toast.makeText(this, "Gagal mengubah metadata lagu", Toast.LENGTH_LONG).show() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra("open_player", false) == true) openPlayerRequest++
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(permission)
        }
        val token = SessionToken(this, android.content.ComponentName(this, MusicPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync().also { future ->
            future.addListener({
                try { mediaController = future.get() } catch (_: Exception) { }
            }, Executor { it.run() })
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = Background,
                    surface = SurfaceDark,
                    onPrimary = Color.Black,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                val libraryPrefs = getSharedPreferences("tata_musik_preferences", MODE_PRIVATE)
                var onlyMusicFiles by remember { mutableStateOf(libraryPrefs.getBoolean("only_music_files", true)) }
                var minimumSizeKB by remember { mutableIntStateOf(libraryPrefs.getInt("minimum_size_kb", 500)) }
                var minimumDurationMinutes by remember { mutableIntStateOf(libraryPrefs.getInt("minimum_duration_minutes", 2)) }
                var tracks by remember { mutableStateOf(emptyList<Track>()) }
                var scanSummary by remember { mutableStateOf(LibraryScanResult()) }
                LaunchedEffect(refreshLibrary, onlyMusicFiles, minimumSizeKB, minimumDurationMinutes) {
                    if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                        val result = LocalMusicRepository(this@MainActivity).scanLibrary(onlyMusicFiles, minimumSizeKB, minimumDurationMinutes)
                        tracks = result.tracks
                        scanSummary = result
                    }
                }
                HomeScreen(tracks, scanSummary, mediaController, openPlayerRequest, onlyMusicFiles, { enabled ->
                    onlyMusicFiles = enabled
                    libraryPrefs.edit().putBoolean("only_music_files", enabled).apply()
                    refreshLibrary++
                }, minimumSizeKB, minimumDurationMinutes, { sizeKB, durationMinutes ->
                    minimumSizeKB = sizeKB
                    minimumDurationMinutes = durationMinutes
                    libraryPrefs.edit().putInt("minimum_size_kb", sizeKB).putInt("minimum_duration_minutes", durationMinutes).apply()
                    refreshLibrary++
                }, { track, title, artist, album -> requestMetadataEdit(track, title, artist, album) }) { refreshLibrary++ }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_player", false)) openPlayerRequest++
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
        super.onDestroy()
    }
}

@Composable
private fun HomeScreen(tracks: List<Track>, scanSummary: LibraryScanResult, player: MediaController?, openPlayerRequest: Int, onlyMusicFiles: Boolean, onOnlyMusicFilesChange: (Boolean) -> Unit, minimumSizeKB: Int, minimumDurationMinutes: Int, onApplyFilters: (Int, Int) -> Unit, onEditTrack: (Track, String, String, String) -> Unit, onRescan: () -> Unit) {
    val context = LocalContext.current
    val compactPlayer = LocalConfiguration.current.screenHeightDp < 760
    val playerDiscSize = if (compactPlayer) 168.dp else 210.dp
    val playerAiDiscSize = if (compactPlayer) 178.dp else 220.dp
    val preferences = remember { context.getSharedPreferences("tata_musik_preferences", android.content.Context.MODE_PRIVATE) }
    var draftMinimumSizeKB by remember(minimumSizeKB) { mutableIntStateOf(minimumSizeKB) }
    var draftMinimumDurationMinutes by remember(minimumDurationMinutes) { mutableIntStateOf(minimumDurationMinutes) }
    var favorites by remember {
        mutableStateOf(preferences.getStringSet("favorite_track_ids", emptySet()).orEmpty().toSet())
    }
    var editingTrack by remember { mutableStateOf<Track?>(null) }
    var customArtworkUris by remember {
        mutableStateOf(
            try {
                val json = org.json.JSONObject(preferences.getString("custom_artwork_uris", "{}") ?: "{}")
                buildMap<String, String> {
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        put(key, json.optString(key))
                    }
                }
            } catch (_: Exception) {
                emptyMap()
            }
        )
    }
    var showFavorites by remember { mutableStateOf(false) }
    var showRecent by remember { mutableStateOf(false) }
    var showMostPlayed by remember { mutableStateOf(false) }
    var recentTrackIds by remember {
        mutableStateOf(preferences.getString("recent_track_ids", "").orEmpty().split(",").filter { it.isNotBlank() })
    }
    var playCounts by remember {
        mutableStateOf(try {
            val json = org.json.JSONObject(preferences.getString("play_counts", "{}") ?: "{}")
            buildMap<String, Int> {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, json.optInt(key, 0))
                }
            }
        } catch (_: Exception) { emptyMap() })
    }
    var librarySection by remember { mutableStateOf("Lagu") }
    var selectedGroup by remember { mutableStateOf<String?>(null) }
    var sortMode by remember { mutableStateOf(preferences.getString("sort_mode", "Judul") ?: "Judul") }
    var searchQuery by remember { mutableStateOf("") }
    var playlists by remember { mutableStateOf(loadPlaylists(preferences.getString("playlists_json", "{}"))) }
    var selectedPlaylist by remember { mutableStateOf<String?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var showDeletePlaylist by remember { mutableStateOf(false) }
    var showRenamePlaylist by remember { mutableStateOf(false) }
    var playlistNameDraft by remember { mutableStateOf("") }
    var newPlaylistName by remember { mutableStateOf("") }
    var trackToAdd by remember { mutableStateOf<Track?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editArtist by remember { mutableStateOf("") }
    var editAlbum by remember { mutableStateOf("") }
    val artworkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            editingTrack?.let { track ->
                customArtworkUris = customArtworkUris + (track.id.toString() to uri.toString())
                val json = org.json.JSONObject().apply {
                    customArtworkUris.forEach { (id, value) -> put(id, value) }
                }
                preferences.edit().putString("custom_artwork_uris", json.toString()).apply()
            }
        }
    }
    fun artworkFor(track: Track): android.net.Uri? {
        return customArtworkUris[track.id.toString()]?.let { android.net.Uri.parse(it) } ?: track.albumArtUri
    }
    val visibleTracks = remember(tracks, searchQuery, showFavorites, showRecent, showMostPlayed, playCounts, recentTrackIds, favorites, playlists, selectedPlaylist, selectedGroup, librarySection) {
        tracks.filter { track ->
            val matchesSearch = searchQuery.isBlank() ||
                track.title.contains(searchQuery, ignoreCase = true) ||
                track.artist.contains(searchQuery, ignoreCase = true) ||
                track.album.contains(searchQuery, ignoreCase = true)
            val matchesFavorite = !showFavorites || track.id.toString() in favorites
            val matchesRecent = !showRecent || track.id.toString() in recentTrackIds
            val matchesMostPlayed = !showMostPlayed || (playCounts[track.id.toString()] ?: 0) > 0
            val matchesPlaylist = selectedPlaylist == null ||
                track.id.toString() in playlists[selectedPlaylist].orEmpty()
            val matchesGroup = selectedGroup == null || when (librarySection) {
                "Artis" -> track.artist == selectedGroup
                "Album" -> track.album == selectedGroup
                "Folder" -> track.folderPath == selectedGroup
                else -> true
            }
            matchesSearch && matchesFavorite && matchesRecent && matchesMostPlayed && matchesPlaylist && matchesGroup
        }
    }

    val sortedTracks = remember(visibleTracks, sortMode, showMostPlayed, playCounts) {
        if (showMostPlayed) {
            visibleTracks.sortedWith(
                compareByDescending<Track> { playCounts[it.id.toString()] ?: 0 }
                    .thenBy { it.title.lowercase() }
            )
        } else when (sortMode) {
            "Artis" -> visibleTracks.sortedBy { it.artist.lowercase() + it.title.lowercase() }
            "Album" -> visibleTracks.sortedBy { it.album.lowercase() + it.title.lowercase() }
            "Durasi" -> visibleTracks.sortedByDescending { it.durationMs }
            else -> visibleTracks.sortedBy { it.title.lowercase() }
        }
    }

    fun toggleFavorite(track: Track) {
        val id = track.id.toString()
        val updated = favorites.toMutableSet()
        if (!updated.add(id)) updated.remove(id)
        favorites = updated
        preferences.edit().putStringSet("favorite_track_ids", updated).apply()
    }
    var currentTrack by remember { mutableStateOf<Track?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var showFullPlayer by remember { mutableStateOf(false) }
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest > 0) showFullPlayer = true
    }
    var visualizerMode by remember { mutableStateOf(preferences.getString("visualizer_mode", "Vinyl") ?: "Vinyl") }
    var showVisualizerSettings by remember { mutableStateOf(false) }
    var showAppSettings by remember { mutableStateOf(false) }
    var showSkinSettings by remember { mutableStateOf(false) }
    var selectedSkin by remember { mutableStateOf(preferences.getString("app_skin", "Midnight Lime") ?: "Midnight Lime") }
    var selectedTheme by remember { mutableStateOf(preferences.getString("app_theme", "Gelap") ?: "Gelap") }
    val systemDarkTheme = isSystemInDarkTheme()
    val isLightTheme = selectedTheme == "Terang" || (selectedTheme == "Sistem" && !systemDarkTheme)
    val textPrimary = if (isLightTheme) Color(0xFF17212B) else Color.White
    val textSecondary = if (isLightTheme) Color(0xFF526170) else Color(0xFFB8C0B8)
    val textMuted = if (isLightTheme) Color(0xFF718096) else Color(0xFF849084)
    val skinBackground = if (isLightTheme) Color(0xFFF3F6FA) else when (selectedSkin) { "Ocean Blue" -> Color(0xFF081521); "Graphite Gold" -> Color(0xFF171513); "Violet Pulse" -> Color(0xFF160F20); else -> Background }
    val skinSurface = if (isLightTheme) Color(0xFFFFFFFF) else when (selectedSkin) { "Ocean Blue" -> Color(0xFF132638); "Graphite Gold" -> Color(0xFF25211C); "Violet Pulse" -> Color(0xFF281B35); else -> SurfaceDark }
    val skinAccent = when (selectedSkin) { "Ocean Blue" -> Color(0xFF1686B5); "Graphite Gold" -> Color(0xFFB17B16); "Violet Pulse" -> Color(0xFF8051B5); else -> Accent }.let { if (!isLightTheme) when (selectedSkin) { "Ocean Blue" -> Color(0xFF55C8F5); "Graphite Gold" -> Color(0xFFE7BC68); "Violet Pulse" -> Color(0xFFC69BFF); else -> Accent } else it }
    var dynamicAlbumColorEnabled by remember { mutableStateOf(preferences.getBoolean("dynamic_album_color", true)) }
    var albumDominantColor by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(currentTrack?.id, customArtworkUris, dynamicAlbumColorEnabled) {
        val artworkUri = currentTrack?.let { artworkFor(it) }
        albumDominantColor = if (!dynamicAlbumColorEnabled || artworkUri == null) null else withContext(Dispatchers.IO) {
            try {
                val bitmap = context.contentResolver.openInputStream(artworkUri)?.use { stream ->
                    val options = BitmapFactory.Options().apply { inSampleSize = 8 }
                    BitmapFactory.decodeStream(stream, null, options)
                }
                if (bitmap == null) null else try {
                    val palette = Palette.from(bitmap).generate()
                    val swatch = palette.darkMutedSwatch ?: palette.mutedSwatch ?: palette.darkVibrantSwatch ?: palette.vibrantSwatch ?: palette.dominantSwatch
                    swatch?.rgb?.let { Color(it) }
                } finally {
                    bitmap.recycle()
                }
            } catch (_: Exception) {
                null
            }
        }
    }
    val dynamicPlayerSurface = albumDominantColor?.let { lerp(skinSurface, it, 0.38f) } ?: skinSurface
    var showQueue by remember { mutableStateOf(false) }
    var showSaveQueuePlaylist by remember { mutableStateOf(false) }
    var queuePlaylistName by remember { mutableStateOf("") }
    var queueRefresh by remember { mutableIntStateOf(0) }
    var showLyrics by remember { mutableStateOf(false) }
    var savedLyrics by remember {
        mutableStateOf<Map<String, String>>(try {
            val json = org.json.JSONObject(preferences.getString("lyrics_by_track", "{}") ?: "{}")
            buildMap<String, String> {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, json.optString(key))
                }
            }
        } catch (_: Exception) { emptyMap<String, String>() })
    }
    val lyricPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val track = currentTrack
        if (uri != null && track != null) {
            try {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (raw.isNotBlank()) {
                    val updated = savedLyrics + (track.id.toString() to raw)
                    savedLyrics = updated
                    val json = org.json.JSONObject()
                    updated.forEach { (key, value) -> json.put(key, value) }
                    preferences.edit().putString("lyrics_by_track", json.toString()).apply()
                }
            } catch (_: Exception) { }
        }
    }
    var showEqualizer by remember { mutableStateOf(false) }
    var showSpatialAudio by remember { mutableStateOf(false) }
    var showSleepTimer by remember { mutableStateOf(false) }
    var showPlaybackSpeed by remember { mutableStateOf(false) }
    var showCrossfade by remember { mutableStateOf(false) }
    var showReplayGain by remember { mutableStateOf(false) }
    var replayGainEnabled by remember { mutableStateOf(preferences.getBoolean("replaygain_enabled", false)) }
    var replayGainMode by remember { mutableStateOf(preferences.getString("replaygain_mode", "Track") ?: "Track") }
    var replayGainMaxBoost by remember { mutableFloatStateOf(preferences.getFloat("replaygain_max_boost_db", 6f)) }
    var replayGainPreamp by remember { mutableFloatStateOf(preferences.getFloat("replaygain_preamp_db", 0f)) }
    var showDuplicateSongs by remember { mutableStateOf(false) }
    var showHeadsetSettings by remember { mutableStateOf(false) }
    var pauseOnAudioDisconnect by remember { mutableStateOf(preferences.getBoolean("pause_on_audio_disconnect", true)) }
    var crossfadeEnabled by remember { mutableStateOf(preferences.getBoolean("crossfade_enabled", false)) }
    var crossfadeDurationMs by remember { mutableIntStateOf(preferences.getInt("crossfade_duration_ms", 3000)) }
    var playbackSpeed by remember { mutableFloatStateOf(preferences.getFloat("playback_speed", 1f)) }
    var sleepTimerSecondsLeft by remember { mutableLongStateOf(0L) }
    var spatialEnabled by remember { mutableStateOf(preferences.getBoolean("spatial_enabled", false)) }
    var spatialStrength by remember { mutableFloatStateOf(preferences.getInt("spatial_strength", 450).toFloat()) }
    var spatialProfile by remember { mutableStateOf(preferences.getString("spatial_profile", "Music") ?: "Music") }
    var equalizerEnabled by remember { mutableStateOf(preferences.getBoolean("eq_enabled", false)) }
    var bassEnabled by remember { mutableStateOf(preferences.getBoolean("bass_enabled", false)) }
    var bassStrength by remember { mutableFloatStateOf(preferences.getInt("bass_strength", 500).toFloat()) }
    var selectedAudioPreset by remember { mutableStateOf(preferences.getString("audio_preset", "Manual") ?: "Manual") }
    var showSaveAudioPreset by remember { mutableStateOf(false) }
    var customAudioPresetName by remember { mutableStateOf("") }
    var presetToRename by remember { mutableStateOf<String?>(null) }
    var renamedPresetName by remember { mutableStateOf("") }
    var presetToDelete by remember { mutableStateOf<String?>(null) }
    val customAudioPresets = remember {
        mutableStateListOf<Triple<String, List<Int>, Int>>().apply {
            try {
                val saved = org.json.JSONArray(preferences.getString("custom_audio_presets", "[]") ?: "[]")
                for (i in 0 until saved.length()) {
                    val item = saved.getJSONObject(i)
                    val bandsJson = item.getJSONArray("bands")
                    val bands = (0 until bandsJson.length()).map { bandsJson.getInt(it) }
                    if (bands.size == 5) add(Triple(item.getString("name"), bands, item.optInt("bass", 0)))
                }
            } catch (_: Exception) { }
        }
    }
    val audioPresets = listOf(
        Triple("Seimbang", listOf(0, 0, 0, 0, 0), 0),
        Triple("Bass", listOf(700, 400, 100, -100, 100), 750),
        Triple("Pop", listOf(300, 200, 500, 200, -100), 450),
        Triple("Rock", listOf(500, 250, -100, 350, 600), 550),
        Triple("Vokal", listOf(-300, -100, 500, 650, 300), 250),
        Triple("Treble", listOf(-300, -100, 0, 500, 700), 200)
    )
    val equalizerBands = remember {
        mutableStateListOf<Float>().apply {
            repeat(5) { index -> add(preferences.getInt("eq_band_$index", 0).toFloat()) }
        }
    }
    var playbackPosition by remember { mutableLongStateOf(0L) }
    var playbackDuration by remember { mutableLongStateOf(0L) }

    LaunchedEffect(sleepTimerSecondsLeft, player) {
        if (sleepTimerSecondsLeft > 0L) {
            kotlinx.coroutines.delay(1000L)
            if (sleepTimerSecondsLeft <= 1L) {
                player?.pause()
                sleepTimerSecondsLeft = 0L
            } else {
                sleepTimerSecondsLeft -= 1L
            }
        }
    }

    LaunchedEffect(player) {
        player?.setPlaybackSpeed(playbackSpeed)
    }

    LaunchedEffect(player, currentTrack) {
        while (true) {
            playbackPosition = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
            val playerDuration = player?.duration ?: 0L
            playbackDuration = if (playerDuration > 0L && playerDuration != androidx.media3.common.C.TIME_UNSET) playerDuration else currentTrack?.durationMs ?: 0L
            kotlinx.coroutines.delay(500L)
        }
    }

    DisposableEffect(player, tracks) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { shuffleEnabled = shuffleModeEnabled }
            override fun onRepeatModeChanged(newRepeatMode: Int) { repeatMode = newRepeatMode }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) { queueRefresh++ }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val uri = mediaItem?.localConfiguration?.uri
                currentTrack = tracks.firstOrNull { it.uri == uri }
            }
        }
        player?.let {
            shuffleEnabled = it.shuffleModeEnabled
            repeatMode = it.repeatMode
            isPlaying = it.isPlaying
            it.addListener(listener)
        }
        onDispose { player?.removeListener(listener) }
    }

    fun playTrackList(trackList: List<Track>, startTrack: Track = trackList.first()) {
        if (trackList.isEmpty()) return
        val queue = trackList.map { item ->
            MediaItem.Builder()
                .setUri(item.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(item.title)
                        .setArtist(item.artist)
                        .setAlbumTitle(item.album)
                        .setArtworkUri(item.albumArtUri)
                        .build()
                )
                .build()
        }
        val startIndex = trackList.indexOfFirst { it.id == startTrack.id }.coerceAtLeast(0)
        player?.setMediaItems(queue, startIndex, 0L)
        player?.prepare()
        player?.play()
        currentTrack = startTrack
        recentTrackIds = (listOf(startTrack.id.toString()) + recentTrackIds.filterNot { it == startTrack.id.toString() }).take(30)
        preferences.edit().putString("recent_track_ids", recentTrackIds.joinToString(",")).apply()
        val startedId = startTrack.id.toString()
        playCounts = playCounts.toMutableMap().apply { put(startedId, (get(startedId) ?: 0) + 1) }
        val playCountsJson = org.json.JSONObject().apply {
            playCounts.forEach { (id, count) -> put(id, count) }
        }
        preferences.edit().putString("play_counts", playCountsJson.toString()).apply()
        // Open the full Now Playing screen immediately when playback starts.
        showFullPlayer = true
    }

    fun playTrack(track: Track) {
        // Play only the currently displayed set (playlist, favorites, recent, group, or search results).
        playTrackList(sortedTracks, track)
    }
    Surface(modifier = Modifier.fillMaxSize(), color = skinBackground) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.MusicNote, null, tint = skinAccent, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(8.dp))
                Text("Tata Musik", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("LOCAL PLAYER", color = skinAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = { showAppSettings = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "Pengaturan aplikasi", tint = skinAccent)
                }
                IconButton(onClick = onRescan) {
                    Icon(Icons.Default.Refresh, contentDescription = "Pindai ulang musik", tint = skinAccent)
                }
            }
            Spacer(Modifier.height(24.dp))
            Text("Musik di perangkat", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("${tracks.size} lagu ditemukan", color = textSecondary, fontSize = 13.sp)
            val excludedCount = scanSummary.excludedNonMusic + scanSummary.excludedBySize + scanSummary.excludedByDuration
            if (excludedCount > 0) {
                Text(
                    "Tidak ditampilkan: " + listOfNotNull(
                        scanSummary.excludedNonMusic.takeIf { it > 0 }?.let { "$it bukan file musik" },
                        scanSummary.excludedBySize.takeIf { it > 0 }?.let { "$it ukuran terlalu kecil" },
                        scanSummary.excludedByDuration.takeIf { it > 0 }?.let { "$it durasi terlalu pendek" }
                    ).joinToString(" • "),
                    color = Color(0xFFB8B8B8),
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Cari judul, artis, atau album") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = skinAccent,
                    unfocusedBorderColor = Color(0xFF424842),
                    focusedTextColor = textPrimary,
                    unfocusedTextColor = textPrimary
                )
            )
            Spacer(Modifier.height(10.dp))
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("Lagu", "Artis", "Album", "Folder")) { section ->
                    FilterChip(
                        selected = librarySection == section,
                        onClick = { librarySection = section; selectedGroup = null },
                        label = { Text(section) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                item {
                    FilterChip(
                        selected = !showFavorites && !showRecent && !showMostPlayed && selectedPlaylist == null,
                        onClick = { showFavorites = false; showRecent = false; showMostPlayed = false; selectedPlaylist = null },
                        label = { Text("Semua") }
                    )
                }
                item {
                    FilterChip(
                        selected = showFavorites,
                        onClick = { showFavorites = true; showRecent = false; showMostPlayed = false; selectedPlaylist = null },
                        label = { Text("Favorit") },
                        leadingIcon = { Icon(Icons.Default.Favorite, null) }
                    )
                }
                item {
                    FilterChip(
                        selected = showRecent,
                        onClick = { showRecent = true; showFavorites = false; showMostPlayed = false; selectedPlaylist = null },
                        label = { Text("Terakhir diputar") }
                    )
                }
                item {
                    FilterChip(
                        selected = showMostPlayed,
                        onClick = { showMostPlayed = true; showFavorites = false; showRecent = false; selectedPlaylist = null },
                        label = { Text("Sering diputar") }
                    )
                }
                item {
                    IconButton(onClick = { newPlaylistName = ""; showCreatePlaylist = true }) {
                        Icon(Icons.Default.PlaylistAdd, "Buat playlist", tint = skinAccent)
                    }
                }
            }
            if (playlists.isNotEmpty()) {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(playlists.keys.toList(), key = { it }) { name ->
                        FilterChip(selected = selectedPlaylist == name,
                            onClick = { selectedPlaylist = if (selectedPlaylist == name) null else name; showFavorites = false; showRecent = false },
                            label = { Text("$name (${playlists[name]?.size ?: 0})", maxLines = 1) })
                    }
                }
            }
            if (selectedPlaylist != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { sortedTracks.firstOrNull()?.let { playTrackList(sortedTracks, it) } },
                        enabled = sortedTracks.isNotEmpty()
                    ) { Icon(Icons.Default.PlayArrow, null, tint = skinAccent); Text("Putar") }
                    TextButton(onClick = {
                        playlistNameDraft = selectedPlaylist.orEmpty()
                        showRenamePlaylist = true
                    }) { Text("Ubah nama", color = skinAccent) }
                    TextButton(onClick = { showDeletePlaylist = true }) { Text("Hapus", color = Color(0xFFFF7777)) }
                }
            }
            if (librarySection == "Lagu" || selectedGroup != null) {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf("Judul", "Artis", "Album", "Durasi")) { mode ->
                        FilterChip(
                            selected = sortMode == mode,
                            onClick = {
                                sortMode = mode
                                preferences.edit().putString("sort_mode", mode).apply()
                            },
                            label = { Text(mode, fontSize = 11.sp) }
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (selectedGroup != null) {
                TextButton(onClick = { selectedGroup = null }) { Text("← Kembali ke ${librarySection.lowercase()}", color = skinAccent) }
            }
            if (tracks.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.MusicNote, null, tint = skinAccent, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("Belum ada lagu yang cocok", fontWeight = FontWeight.SemiBold)
                        Text("Coba longgarkan batas ukuran atau durasi lagu.", color = textSecondary, fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { onApplyFilters(0, 0) }) {
                            Text("Tampilkan semua ukuran dan durasi", color = skinAccent)
                        }
                    }
                }
            } else if (visibleTracks.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(if (showFavorites && searchQuery.isBlank()) "Belum ada lagu favorit" else "Lagu tidak ditemukan", color = textSecondary)
                }
            } else if (librarySection != "Lagu" && selectedGroup == null) {
                val groups = visibleTracks.groupBy { track ->
                    when (librarySection) {
                        "Artis" -> track.artist
                        "Album" -> track.album
                        else -> track.folderPath.ifBlank { "Folder tidak diketahui" }
                    }
                }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups.keys.toList(), key = { it }) { groupName ->
                        val groupTracks = groups[groupName].orEmpty()
                        Row(
                            Modifier.fillMaxWidth().background(skinSurface, RoundedCornerShape(12.dp))
                                .clickable { selectedGroup = groupName }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TrackArtwork(groupTracks.firstOrNull()?.let { artworkFor(it) }, Modifier.size(48.dp), RoundedCornerShape(8.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(groupName, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                val totalDuration = groupTracks.sumOf { it.durationMs }
                                Text(
                                    "${groupTracks.size} lagu • ${formatTime(totalDuration)}",
                                    color = textSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            IconButton(
                                onClick = { groupTracks.firstOrNull()?.let { playTrackList(groupTracks, it) } },
                                enabled = groupTracks.isNotEmpty()
                            ) {
                                Icon(Icons.Default.PlayArrow, "Putar grup", tint = skinAccent)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sortedTracks, key = { it.id }) { track ->
                        Row(
                            Modifier.fillMaxWidth().background(skinSurface, RoundedCornerShape(12.dp))
                                .clickable { playTrack(track) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TrackArtwork(artworkFor(track), Modifier.size(44.dp), RoundedCornerShape(8.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(track.title, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                Text(track.artist, maxLines = 1, color = textSecondary, fontSize = 12.sp)
                            }
                            if (selectedPlaylist != null) {
                                IconButton(onClick = {
                                    val name = selectedPlaylist
                                    if (name != null) {
                                        val updated = playlists.toMutableMap()
                                        updated[name] = updated[name].orEmpty() - track.id.toString()
                                        playlists = updated
                                        preferences.edit().putString("playlists_json", savePlaylists(playlists)).apply()
                                    }
                                }) {
                                    Icon(Icons.Default.Delete, "Hapus lagu dari playlist", tint = Color(0xFFFF7777))
                                }
                            } else {
                                IconButton(onClick = { editingTrack = track; editTitle = track.title; editArtist = track.artist; editAlbum = track.album }) {
                                    Icon(Icons.Default.Edit, "Edit metadata", tint = skinAccent)
                                }
                                IconButton(onClick = { trackToAdd = track }) {
                                    Icon(Icons.Default.PlaylistAdd, "Tambah ke playlist", tint = skinAccent)
                                }
                            }
                            IconButton(onClick = { toggleFavorite(track) }) {
                                Icon(
                                    if (track.id.toString() in favorites) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    contentDescription = "Favorit",
                                    tint = if (track.id.toString() in favorites) skinAccent else textSecondary
                                )
                            }
                            Icon(Icons.Default.PlayArrow, null, tint = skinAccent)
                        }
                    }
                }
            }
            currentTrack?.let { track ->
                Row(
                    Modifier.fillMaxWidth()
                        .padding(top = 8.dp, bottom = 10.dp)
                        .background(Color(0xFF293128), RoundedCornerShape(16.dp))
                        .clickable { showFullPlayer = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrackArtwork(artworkFor(track), Modifier.size(48.dp), RoundedCornerShape(10.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("PLAY NOW", color = skinAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Text(track.title, maxLines = 1, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(track.artist, maxLines = 1, color = textSecondary, fontSize = 11.sp)
                    }
                    IconButton(onClick = {
                        if (player?.isPlaying == true) player.pause() else player?.play()
                    }) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Jeda" else "Putar",
                            tint = skinAccent,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    IconButton(onClick = { showFullPlayer = true }) {
                        Icon(Icons.Default.OpenInFull, contentDescription = "Buka pemutar penuh", tint = textPrimary)
                    }
                }
            }
        }
        if (showFullPlayer && currentTrack != null) {
            Dialog(onDismissRequest = { showFullPlayer = false }) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    color = dynamicPlayerSurface
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 680.dp).windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("SEDANG DIPUTAR", color = skinAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { showAppSettings = true }) {
                                Icon(Icons.Default.Settings, "Pengaturan", tint = skinAccent)
                            }
                            IconButton(onClick = { showFullPlayer = false }) {
                                Icon(Icons.Default.Close, "Tutup", tint = textPrimary)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        when (visualizerMode) {
                            "Spektrum Lingkaran" -> AudioVisualizer(mode = "circle", isPlaying = isPlaying, artworkUri = currentTrack?.let { artworkFor(it) }, modifier = Modifier.size(playerDiscSize))
                            "Tata AI Circular Wave" -> AudioVisualizer(mode = "ai_wave", isPlaying = isPlaying, artworkUri = currentTrack?.albumArtUri, modifier = Modifier.size(playerAiDiscSize))
                            "Spektrum Baris" -> AudioVisualizer(mode = "bars", isPlaying = isPlaying, artworkUri = currentTrack?.albumArtUri, modifier = Modifier.fillMaxWidth().height(150.dp))
                            "Otomatis" -> if (isPlaying) AudioVisualizer(mode = "circle", isPlaying = true, artworkUri = currentTrack?.albumArtUri, modifier = Modifier.size(playerDiscSize)) else VinylDisc(artworkUri = currentTrack?.albumArtUri, isPlaying = false, modifier = Modifier.size(210.dp))
                            else -> VinylDisc(artworkUri = currentTrack?.albumArtUri, isPlaying = isPlaying, modifier = Modifier.size(playerDiscSize))
                        }
                        TextButton(onClick = { showVisualizerSettings = true }) {
                            Text("Tampilan: $visualizerMode  •  Ubah", color = skinAccent)
                        }
                        Spacer(Modifier.height(if (compactPlayer) 12.dp else 24.dp))
                        Text(currentTrack?.title.orEmpty(), fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(currentTrack?.artist.orEmpty(), color = textSecondary, fontSize = 14.sp, maxLines = 1)
                        Spacer(Modifier.height(18.dp))
                        Slider(
                            value = playbackPosition.coerceIn(0L, playbackDuration.coerceAtLeast(1L)).toFloat(),
                            onValueChange = { playbackPosition = it.toLong() },
                            onValueChangeFinished = { player?.seekTo(playbackPosition) },
                            valueRange = 0f..playbackDuration.coerceAtLeast(1L).toFloat(),
                            colors = SliderDefaults.colors(thumbColor = skinAccent, activeTrackColor = skinAccent)
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatTime(playbackPosition), color = textSecondary, fontSize = 12.sp)
                            Text(formatTime(playbackDuration), color = textSecondary, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { player?.shuffleModeEnabled = !(player?.shuffleModeEnabled ?: false) }) {
                                Icon(Icons.Default.Shuffle, "Acak", tint = if (shuffleEnabled) skinAccent else textSecondary)
                            }
                            IconButton(onClick = { player?.seekToPreviousMediaItem() }) {
                                Icon(Icons.Default.SkipPrevious, "Sebelumnya", tint = textPrimary, modifier = Modifier.size(34.dp))
                            }
                            FilledIconButton(
                                onClick = { if (player?.isPlaying == true) player.pause() else player?.play() },
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = skinAccent, contentColor = Color.Black),
                                modifier = Modifier.size(62.dp)
                            ) {
                                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (isPlaying) "Jeda" else "Putar", modifier = Modifier.size(34.dp))
                            }
                            IconButton(onClick = { player?.seekToNextMediaItem() }) {
                                Icon(Icons.Default.SkipNext, "Berikutnya", tint = textPrimary, modifier = Modifier.size(34.dp))
                            }
                            IconButton(onClick = {
                                player?.repeatMode = when (player?.repeatMode) {
                                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                    else -> Player.REPEAT_MODE_OFF
                                }
                            }) {
                                Icon(Icons.Default.Repeat, "Ulangi", tint = if (repeatMode == Player.REPEAT_MODE_OFF) textSecondary else skinAccent)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { showQueue = true }) {
                            Text("Antrean lagu (${player?.mediaItemCount ?: 0})", color = skinAccent)
                        }
                        TextButton(onClick = { showPlaybackSpeed = true }) {
                            Text("Kecepatan • ${"%.2f".format(playbackSpeed).trimEnd('0').trimEnd('.') }×", color = skinAccent)
                        }
                        TextButton(onClick = { showEqualizer = true }) {
                            Text("Equalizer & Bass Booster", color = skinAccent)
                        }
                        TextButton(onClick = { showSpatialAudio = true }) {
                            Text("Tata 3D Audio", color = skinAccent)
                        }
                        TextButton(onClick = { showSleepTimer = true }) {
                            Text(if (sleepTimerSecondsLeft > 0L) "Timer • ${formatTime(sleepTimerSecondsLeft * 1000L)}" else "Sleep Timer", color = skinAccent)
                        }
                        TextButton(onClick = { showLyrics = true }) {
                            Text("Lirik lagu", color = skinAccent)
                        }
                    }
                }
            }
        }
        if (showCrossfade) {
            AlertDialog(
                onDismissRequest = { showCrossfade = false },
                title = { Text("Transisi antar lagu") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Aktifkan transisi halus", fontWeight = FontWeight.SemiBold)
                                Text("Volume lagu lama turun, lalu lagu berikutnya naik.", color = textSecondary, fontSize = 11.sp)
                            }
                            Switch(checked = crossfadeEnabled, onCheckedChange = { crossfadeEnabled = it })
                        }
                        Text("Durasi transisi: ${crossfadeDurationMs / 1000f} detik", color = textPrimary)
                        Slider(value = crossfadeDurationMs.toFloat(), onValueChange = { crossfadeDurationMs = it.toInt() }, valueRange = 1000f..8000f, steps = 6, enabled = crossfadeEnabled)
                        Text("Catatan: fade-out/fade-in berurutan, belum overlap dua lagu bersamaan.", color = textMuted, fontSize = 11.sp)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { preferences.edit().putBoolean("crossfade_enabled", crossfadeEnabled).putInt("crossfade_duration_ms", crossfadeDurationMs).apply(); showCrossfade = false }) { Text("Simpan", color = skinAccent) }
                },
                dismissButton = { TextButton(onClick = { crossfadeEnabled = preferences.getBoolean("crossfade_enabled", false); crossfadeDurationMs = preferences.getInt("crossfade_duration_ms", 3000); showCrossfade = false }) { Text("Batal") } }
            )
        }
        if (showPlaybackSpeed) {
            AlertDialog(
                onDismissRequest = { showPlaybackSpeed = false },
                title = { Text("Kecepatan pemutaran") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Atur cepat atau lambat lagu tanpa mengubah file asli.", color = textSecondary, fontSize = 12.sp)
                        Text("${"%.2f".format(playbackSpeed)}×", color = skinAccent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Slider(
                            value = playbackSpeed,
                            onValueChange = { playbackSpeed = it },
                            valueRange = 0.5f..2f,
                            steps = 5
                        )
                        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).chunked(3).forEach { speedRow ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                speedRow.forEach { speed ->
                                    FilterChip(
                                        selected = kotlin.math.abs(playbackSpeed - speed) < 0.01f,
                                        onClick = { playbackSpeed = speed },
                                        label = { Text("${speed}×", fontSize = 10.sp) }
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        player?.setPlaybackSpeed(playbackSpeed)
                        preferences.edit().putFloat("playback_speed", playbackSpeed).apply()
                        showPlaybackSpeed = false
                    }) { Text("Terapkan", color = skinAccent) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        playbackSpeed = preferences.getFloat("playback_speed", 1f)
                        showPlaybackSpeed = false
                    }) { Text("Batal") }
                }
            )
        }
        if (showAppSettings) {
            AlertDialog(
                onDismissRequest = { showAppSettings = false },
                title = { Text("Pengaturan Tata Musik") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Hanya tampilkan file lagu", fontWeight = FontWeight.SemiBold)
                                Text("Sembunyikan rekaman suara dan audio non-musik", color = textMuted, fontSize = 12.sp)
                            }
                            Switch(
                                checked = onlyMusicFiles,
                                onCheckedChange = { enabled ->
                                    onOnlyMusicFilesChange(enabled)
                                    onRescan()
                                }
                            )
                        }
                        Text("Ukuran file minimum: ${if (draftMinimumSizeKB == 0) "Bebas" else "$draftMinimumSizeKB KB"}", color = textPrimary, fontSize = 13.sp)
                        androidx.compose.material3.Slider(value = draftMinimumSizeKB.toFloat(), onValueChange = { draftMinimumSizeKB = (it / 100f).toInt() * 100 }, valueRange = 0f..2000f, steps = 19)
                        Text("Durasi minimum: ${if (draftMinimumDurationMinutes == 0) "Bebas" else "$draftMinimumDurationMinutes menit"}", color = textPrimary, fontSize = 13.sp)
                        androidx.compose.material3.Slider(value = draftMinimumDurationMinutes.toFloat(), onValueChange = { draftMinimumDurationMinutes = it.toInt() }, valueRange = 0f..5f, steps = 4)
                        Text("Perubahan diterapkan saat pemindaian ulang. File asli tidak dihapus.", color = textMuted, fontSize = 11.sp)
                        listOf(
                            Triple("Tema & Skin", "Pilih tampilan profesional Tata Musik", "skin"),
                            Triple("Tampilan visualizer", "Pilih Vinyl, spektrum, atau Tata AI Circular Wave", "visualizer"),
                            Triple("Equalizer & Bass Booster", "Atur karakter suara dan bass", "equalizer"),
                            Triple("Tata 3D Audio", "Atur efek ruang suara virtual", "spatial"),
                            Triple("Sleep Timer", "Atur waktu musik berhenti otomatis", "timer"),
                            Triple("Transisi lagu", "Fade-out dan fade-in antar lagu", "crossfade"),
                            Triple("Kontrol headset & Bluetooth", "Tombol media dan jeda saat koneksi audio terputus", "headset"),
                            Triple("Pendeteksi lagu duplikat", "Cari judul dan artis yang sama", "duplicates"),
                            Triple("ReplayGain • Normalisasi volume", "Samakan volume berdasarkan tag ReplayGain lagu", "replaygain")
                        ).forEach { item ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    showAppSettings = false
                                    when (item.third) {
                                        "skin" -> showSkinSettings = true
                                        "visualizer" -> showVisualizerSettings = true
                                        "equalizer" -> showEqualizer = true
                                        "spatial" -> showSpatialAudio = true
                                        "timer" -> showSleepTimer = true
                                        "crossfade" -> showCrossfade = true
                                        "headset" -> showHeadsetSettings = true
                                        "duplicates" -> showDuplicateSongs = true
                                        "replaygain" -> showReplayGain = true
                                    }
                                }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.first, fontWeight = FontWeight.SemiBold)
                                    Text(item.second, color = textSecondary, fontSize = 11.sp)
                                }
                                Text("›", color = skinAccent, fontSize = 24.sp)
                            }
                        }
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { draftMinimumSizeKB = minimumSizeKB; draftMinimumDurationMinutes = minimumDurationMinutes; showAppSettings = false }) { Text("Tutup", color = textSecondary) }
                        TextButton(onClick = { onApplyFilters(draftMinimumSizeKB, draftMinimumDurationMinutes); showAppSettings = false }) { Text("Terapkan Filter", color = skinAccent) }
                    }
                }
            )
        }
        if (showSkinSettings) {
            AlertDialog(
                onDismissRequest = { showSkinSettings = false },
                title = { Text("Tema & Skin") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Pilih mode terang/gelap dan aksen warna aplikasi. Pengaturan langsung diterapkan dan tersimpan.", color = textSecondary, fontSize = 12.sp)
                        Text("Mode tampilan", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Gelap", "Terang", "Sistem").forEach { mode ->
                                FilterChip(selected = selectedTheme == mode, onClick = {
                                    selectedTheme = mode
                                    preferences.edit().putString("app_theme", mode).apply()
                                }, label = { Text(mode) })
                            }
                        }
                        listOf("Midnight Lime", "Ocean Blue", "Graphite Gold", "Violet Pulse").forEach { skin ->
                            val swatch = when (skin) {
                                "Ocean Blue" -> Color(0xFF55C8F5)
                                "Graphite Gold" -> Color(0xFFE7BC68)
                                "Violet Pulse" -> Color(0xFFC69BFF)
                                else -> Color(0xFFB8F34A)
                            }
                            Row(
                                Modifier.fillMaxWidth().background(if (selectedSkin == skin) swatch.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(14.dp))
                                    .clickable {
                                        selectedSkin = skin
                                        preferences.edit().putString("app_skin", skin).apply()
                                    }.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.size(34.dp).background(swatch, RoundedCornerShape(10.dp)))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(skin, fontWeight = FontWeight.SemiBold)
                                    Text(when (skin) {
                                        "Ocean Blue" -> "Biru modern • clean"
                                        "Graphite Gold" -> "Grafit elegan • emas"
                                        "Violet Pulse" -> "Ungu premium • modern"
                                        else -> "Gelap minimalis • lime"
                                    }, color = textSecondary, fontSize = 11.sp)
                                }
                                if (selectedSkin == skin) Text("✓", color = swatch, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showSkinSettings = false }) { Text("Selesai", color = skinAccent) } }
            )
        }
        if (showHeadsetSettings) {
            AlertDialog(
                onDismissRequest = { showHeadsetSettings = false },
                title = { Text("Kontrol headset & Bluetooth") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Tombol headset/Bluetooth mendukung Play, Pause, Next, dan Previous melalui kontrol media Android.", color = textSecondary, fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Jeda saat headset dilepas", fontWeight = FontWeight.SemiBold)
                                Text("Termasuk saat koneksi audio Bluetooth terputus.", color = textMuted, fontSize = 11.sp)
                            }
                            Switch(checked = pauseOnAudioDisconnect, onCheckedChange = { pauseOnAudioDisconnect = it })
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { preferences.edit().putBoolean("pause_on_audio_disconnect", pauseOnAudioDisconnect).apply(); showHeadsetSettings = false }) { Text("Simpan", color = skinAccent) } },
                dismissButton = { TextButton(onClick = { pauseOnAudioDisconnect = preferences.getBoolean("pause_on_audio_disconnect", true); showHeadsetSettings = false }) { Text("Batal") } }
            )
        }
        if (showDuplicateSongs) {
            val duplicateGroups = remember(tracks) {
                tracks.groupBy { track -> track.title.trim().lowercase().replace(Regex("\\s+"), " ") + "|" + track.artist.trim().lowercase().replace(Regex("\\s+"), " ") }
                    .filter { it.value.size > 1 }.values.sortedByDescending { it.size }
            }
            AlertDialog(
                onDismissRequest = { showDuplicateSongs = false },
                title = { Text("Lagu duplikat (${duplicateGroups.sumOf { it.size }})") },
                text = {
                    Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${duplicateGroups.size} kelompok ditemukan berdasarkan judul dan artis. File tidak akan dihapus.", color = textSecondary, fontSize = 12.sp)
                        if (duplicateGroups.isEmpty()) Text("Tidak ditemukan lagu duplikat.", color = skinAccent)
                        else duplicateGroups.forEach { group ->
                            Column(Modifier.fillMaxWidth().background(skinBackground, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(group.first().title, fontWeight = FontWeight.SemiBold)
                                Text("${group.first().artist} • ${group.size} salinan", color = skinAccent, fontSize = 11.sp)
                                group.forEachIndexed { index, track -> Text("${index + 1}. ${track.album} • ${track.folderPath}", color = textSecondary, fontSize = 11.sp) }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showDuplicateSongs = false }) { Text("Tutup", color = skinAccent) } }
            )
        }
        if (showReplayGain) {
            AlertDialog(
                onDismissRequest = { showReplayGain = false },
                title = { Text("ReplayGain • Normalisasi volume") },
                text = {
                    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Membaca tag ReplayGain yang tertanam pada file. Volume disesuaikan saat lagu berganti; file asli tidak diubah.", color = textSecondary, fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Aktifkan ReplayGain", fontWeight = FontWeight.SemiBold)
                                Text("Jika lagu tidak memiliki tag, gain netral digunakan.", color = textMuted, fontSize = 11.sp)
                            }
                            Switch(checked = replayGainEnabled, onCheckedChange = { replayGainEnabled = it })
                        }
                        Text("Mode normalisasi", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = replayGainMode == "Track", onClick = { replayGainMode = "Track" }, label = { Text("Track Gain") })
                            FilterChip(selected = replayGainMode == "Album", onClick = { replayGainMode = "Album" }, label = { Text("Album Gain") })
                        }
                        Text("Preamp: ${"%.1f".format(replayGainPreamp)} dB", color = textPrimary)
                        Slider(value = replayGainPreamp, onValueChange = { replayGainPreamp = it }, valueRange = -6f..6f, steps = 23, enabled = replayGainEnabled)
                        Text("Batas penguatan maksimum: ${"%.1f".format(replayGainMaxBoost)} dB", color = textPrimary)
                        Slider(value = replayGainMaxBoost, onValueChange = { replayGainMaxBoost = it }, valueRange = 0f..6f, steps = 11, enabled = replayGainEnabled)
                        Text("Perlindungan clipping membatasi penguatan positif. Tag yang belum tersedia tidak akan ditebak atau mengubah volume.", color = textMuted, fontSize = 11.sp)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        preferences.edit()
                            .putBoolean("replaygain_enabled", replayGainEnabled)
                            .putString("replaygain_mode", replayGainMode)
                            .putFloat("replaygain_preamp_db", replayGainPreamp)
                            .putFloat("replaygain_max_boost_db", replayGainMaxBoost)
                            .apply()
                        showReplayGain = false
                    }) { Text("Simpan", color = skinAccent) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        replayGainEnabled = preferences.getBoolean("replaygain_enabled", false)
                        replayGainMode = preferences.getString("replaygain_mode", "Track") ?: "Track"
                        replayGainPreamp = preferences.getFloat("replaygain_preamp_db", 0f)
                        replayGainMaxBoost = preferences.getFloat("replaygain_max_boost_db", 6f)
                        showReplayGain = false
                    }) { Text("Batal") }
                }
            )
        }
        if (showVisualizerSettings) {
            AlertDialog(
                onDismissRequest = { showVisualizerSettings = false },
                title = { Text("Tampilan visualizer") },
                text = {
                    Column {
                        listOf("Vinyl", "Spektrum Lingkaran", "Spektrum Baris", "Tata AI Circular Wave", "Otomatis").forEach { mode ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    visualizerMode = mode
                                    preferences.edit().putString("visualizer_mode", mode).apply()
                                    showVisualizerSettings = false
                                }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = visualizerMode == mode, onClick = {
                                    visualizerMode = mode
                                    preferences.edit().putString("visualizer_mode", mode).apply()
                                    showVisualizerSettings = false
                                })
                                Spacer(Modifier.width(8.dp))
                                Text(mode)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showVisualizerSettings = false }) { Text("Tutup") } }
            )
        }
        if (showQueue) {
            val queuedTracks = remember(player, tracks, queueRefresh) {
                val activePlayer = player
                if (activePlayer == null) emptyList()
                else (0 until activePlayer.mediaItemCount).mapNotNull { index ->
                    val uri = activePlayer.getMediaItemAt(index).localConfiguration?.uri
                    tracks.firstOrNull { it.uri == uri }?.let { index to it }
                }
            }
            AlertDialog(
                onDismissRequest = { showQueue = false },
                title = { Text("Antrean pemutaran") },
                text = {
                    Column(Modifier.fillMaxWidth()) {
                        Text("${queuedTracks.size} lagu dalam antrean", color = textSecondary, fontSize = 12.sp)
                        if (queuedTracks.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    queuePlaylistName = ""
                                    showSaveQueuePlaylist = true
                                },
                                modifier = Modifier.align(Alignment.End)
                            ) { Text("Simpan sebagai playlist", color = skinAccent) }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (queuedTracks.isEmpty()) {
                            Text("Antrean masih kosong.", color = textSecondary)
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(queuedTracks, key = { it.first }) { (index, track) ->
                                    val isCurrent = index == (player?.currentMediaItemIndex ?: -1)
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .background(if (isCurrent) Color(0xFF293128) else skinBackground, RoundedCornerShape(10.dp))
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TrackArtwork(artworkFor(track), Modifier.size(38.dp), RoundedCornerShape(7.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(track.title, maxLines = 1, color = if (isCurrent) skinAccent else textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text(if (isCurrent) "Sedang diputar" else track.artist, maxLines = 1, color = textSecondary, fontSize = 11.sp)
                                        }
                                        IconButton(
                                            onClick = { if (index > 0) player?.moveMediaItem(index, index - 1) },
                                            enabled = index > 0
                                        ) { Icon(Icons.Default.ArrowUpward, "Naik", tint = if (index > 0) textPrimary else Color.DarkGray) }
                                        IconButton(
                                            onClick = { if (index < (player?.mediaItemCount ?: 0) - 1) player?.moveMediaItem(index, index + 1) },
                                            enabled = index < (player?.mediaItemCount ?: 0) - 1
                                        ) { Icon(Icons.Default.ArrowDownward, "Turun", tint = if (index < (player?.mediaItemCount ?: 0) - 1) textPrimary else Color.DarkGray) }
                                        IconButton(onClick = { player?.removeMediaItem(index) }) {
                                            Icon(Icons.Default.Delete, "Hapus dari antrean", tint = Color(0xFFFF7777))
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showQueue = false }) { Text("Selesai", color = skinAccent) }
                },
                dismissButton = {
                    TextButton(onClick = { player?.clearMediaItems() }) { Text("Kosongkan antrean", color = Color(0xFFFF7777)) }
                }
            )
        }

        if (showSaveQueuePlaylist) {
            val queuedIds = (0 until (player?.mediaItemCount ?: 0)).mapNotNull { index ->
                val uri = player?.getMediaItemAt(index)?.localConfiguration?.uri
                tracks.firstOrNull { it.uri == uri }?.id?.toString()
            }.toSet()
            AlertDialog(
                onDismissRequest = { showSaveQueuePlaylist = false },
                title = { Text("Simpan antrean sebagai playlist") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${queuedIds.size} lagu akan disimpan ke playlist baru.", color = textSecondary)
                        OutlinedTextField(
                            value = queuePlaylistName,
                            onValueChange = { queuePlaylistName = it },
                            singleLine = true,
                            label = { Text("Nama playlist") }
                        )
                        if (playlists.keys.any { it.equals(queuePlaylistName.trim(), ignoreCase = true) } && queuePlaylistName.isNotBlank()) {
                            Text("Nama playlist sudah digunakan.", color = Color(0xFFFF7777), fontSize = 12.sp)
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = queuedIds.isNotEmpty() && queuePlaylistName.isNotBlank() &&
                            playlists.keys.none { it.equals(queuePlaylistName.trim(), ignoreCase = true) },
                        onClick = {
                            val name = queuePlaylistName.trim()
                            playlists = playlists + (name to queuedIds)
                            preferences.edit().putString("playlists_json", savePlaylists(playlists)).apply()
                            selectedPlaylist = name
                            showSaveQueuePlaylist = false
                            showQueue = false
                        }
                    ) { Text("Simpan", color = skinAccent) }
                },
                dismissButton = {
                    TextButton(onClick = { showSaveQueuePlaylist = false }) { Text("Batal") }
                }
            )
        }

        if (showLyrics && currentTrack != null) {
            val rawLyrics = savedLyrics[currentTrack!!.id.toString()]
            val lyricLines = remember(rawLyrics) { parseLrc(rawLyrics.orEmpty()) }
            val activeLine = lyricLines.indexOfLast { it.timeMs <= playbackPosition }.coerceAtLeast(0)
            AlertDialog(
                onDismissRequest = { showLyrics = false },
                title = { Text("Lirik • ${currentTrack?.title.orEmpty()}", maxLines = 1) },
                text = {
                    Column(Modifier.fillMaxWidth()) {
                        if (lyricLines.isEmpty()) {
                            Text(
                                if (rawLyrics.isNullOrBlank()) "Belum ada lirik untuk lagu ini. Pilih file .LRC dari penyimpanan." else "Format lirik belum berisi baris bertanda waktu.",
                                color = textSecondary
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(lyricLines.size) { index ->
                                    Text(
                                        lyricLines[index].text,
                                        color = if (index == activeLine) skinAccent else textSecondary,
                                        fontSize = if (index == activeLine) 17.sp else 14.sp,
                                        fontWeight = if (index == activeLine) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { lyricPicker.launch(arrayOf("text/*", "application/octet-stream")) }) {
                            Text(if (rawLyrics.isNullOrBlank()) "Pilih file LRC" else "Ganti file LRC", color = skinAccent)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showLyrics = false }) { Text("Selesai", color = skinAccent) }
                }
            )
        }

        if (showSleepTimer) {
            AlertDialog(
                onDismissRequest = { showSleepTimer = false },
                title = { Text("Sleep Timer") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (sleepTimerSecondsLeft > 0L) "Musik akan berhenti dalam ${formatTime(sleepTimerSecondsLeft * 1000L)}."
                            else "Pilih waktu sebelum musik berhenti otomatis.",
                            color = textSecondary
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(15, 30, 45, 60).forEach { minutes ->
                                FilterChip(
                                    selected = sleepTimerSecondsLeft == minutes * 60L,
                                    onClick = { sleepTimerSecondsLeft = minutes * 60L },
                                    label = { Text("${minutes}m") }
                                )
                            }
                        }
                        if (sleepTimerSecondsLeft > 0L) {
                            TextButton(onClick = { sleepTimerSecondsLeft = 0L }) {
                                Text("Batalkan timer", color = skinAccent)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSleepTimer = false }) { Text("Selesai", color = skinAccent) }
                }
            )
        }

        if (showSpatialAudio) {
            AlertDialog(
                onDismissRequest = { showSpatialAudio = false },
                title = { Text("Tata 3D Audio") },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Virtual surround untuk memberi kesan ruang suara lebih luas.", color = textSecondary, fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("3D Virtual Surround", fontWeight = FontWeight.SemiBold)
                                Text("Efek bergantung dukungan perangkat", color = textSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = spatialEnabled,
                                onCheckedChange = {
                                    spatialEnabled = it
                                    preferences.edit().putBoolean("spatial_enabled", it).apply()
                                }
                            )
                        }
                        Text("Profil suara", fontWeight = FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Music", "Cinema", "Wide", "Vocal").forEach { profile ->
                                FilterChip(
                                    selected = spatialProfile == profile,
                                    onClick = {
                                        spatialProfile = profile
                                        val strength = when (profile) {
                                            "Cinema" -> 700
                                            "Wide" -> 900
                                            "Vocal" -> 250
                                            else -> 450
                                        }
                                        spatialStrength = strength.toFloat()
                                        preferences.edit()
                                            .putString("spatial_profile", profile)
                                            .putInt("spatial_strength", strength)
                                            .apply()
                                    },
                                    label = { Text(profile, fontSize = 11.sp) }
                                )
                            }
                        }
                        Text("Lebar ruang: ${spatialStrength.toInt()} / 1000", fontSize = 12.sp)
                        Slider(
                            value = spatialStrength,
                            onValueChange = {
                                spatialStrength = it
                                preferences.edit().putInt("spatial_strength", it.toInt()).apply()
                            },
                            valueRange = 0f..1000f,
                            enabled = spatialEnabled
                        )
                        Text(
                            "Tata 3D Audio memakai efek Virtualizer Android. Hasilnya berbeda menurut HP dan headset; efek dapat tidak tersedia pada perangkat tertentu.",
                            color = textSecondary,
                            fontSize = 11.sp
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSpatialAudio = false }) { Text("Selesai", color = skinAccent) }
                }
            )
        }
        if (showEqualizer) {
            AlertDialog(
                onDismissRequest = { showEqualizer = false },
                title = { Text("Equalizer & Bass Booster") },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Preset suara", fontWeight = FontWeight.SemiBold)
                        Text("Pilih contoh suara, lalu sesuaikan slider sesuai headset atau speaker.", color = textSecondary, fontSize = 11.sp)
                        audioPresets.chunked(3).forEach { presetRow ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                presetRow.forEach { preset ->
                                    FilterChip(
                                        selected = selectedAudioPreset == preset.first,
                                        onClick = {
                                            selectedAudioPreset = preset.first
                                            equalizerEnabled = true
                                            bassEnabled = preset.third > 0
                                            bassStrength = preset.third.toFloat()
                                            preset.second.forEachIndexed { index, value ->
                                                equalizerBands[index] = value.toFloat()
                                                preferences.edit().putInt("eq_band_$index", value).apply()
                                            }
                                            preferences.edit()
                                                .putBoolean("eq_enabled", true)
                                                .putBoolean("bass_enabled", bassEnabled)
                                                .putInt("bass_strength", preset.third)
                                                .putString("audio_preset", preset.first)
                                                .apply()
                                        },
                                        label = { Text(preset.first, fontSize = 11.sp) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - presetRow.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        if (customAudioPresets.isNotEmpty()) {
                            Text("Preset Saya", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            customAudioPresets.forEach { preset ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilterChip(
                                        selected = selectedAudioPreset == preset.first,
                                        onClick = {
                                            selectedAudioPreset = preset.first
                                            equalizerEnabled = true
                                            bassEnabled = preset.third > 0
                                            bassStrength = preset.third.toFloat()
                                            preset.second.forEachIndexed { index, value ->
                                                equalizerBands[index] = value.toFloat()
                                                preferences.edit().putInt("eq_band_$index", value).apply()
                                            }
                                            preferences.edit().putBoolean("eq_enabled", true)
                                                .putBoolean("bass_enabled", bassEnabled)
                                                .putInt("bass_strength", preset.third)
                                                .putString("audio_preset", preset.first).apply()
                                        },
                                        label = { Text(preset.first, fontSize = 11.sp, maxLines = 1) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = {
                                        presetToRename = preset.first
                                        renamedPresetName = preset.first
                                    }) { Text("Ubah", color = skinAccent, fontSize = 11.sp) }
                                    TextButton(onClick = { presetToDelete = preset.first }) {
                                        Text("Hapus", color = Color(0xFFFF7777), fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                        Text("Aktif: $selectedAudioPreset", color = skinAccent, fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Equalizer 5-band", fontWeight = FontWeight.SemiBold)
                                Text("Atur karakter suara", color = textSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = equalizerEnabled,
                                onCheckedChange = {
                                    equalizerEnabled = it
                                    selectedAudioPreset = "Manual"
                                    preferences.edit().putBoolean("eq_enabled", it).putString("audio_preset", "Manual").apply()
                                }
                            )
                        }
                        val bandNames = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")
                        equalizerBands.forEachIndexed { index, gain ->
                            Column {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(bandNames[index], fontSize = 12.sp)
                                    Text("${"%.1f".format(gain / 100f)} dB", color = skinAccent, fontSize = 12.sp)
                                }
                                Slider(
                                    value = gain,
                                    onValueChange = { value ->
                                        equalizerBands[index] = value
                                        selectedAudioPreset = "Manual"
                                        preferences.edit().putInt("eq_band_$index", value.toInt()).putString("audio_preset", "Manual").apply()
                                    },
                                    valueRange = -1500f..1500f,
                                    enabled = equalizerEnabled
                                )
                            }
                        }
                        Divider(color = Color(0xFF424842))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Bass Booster", fontWeight = FontWeight.SemiBold)
                                Text("Penguatan frekuensi rendah", color = textSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = bassEnabled,
                                onCheckedChange = {
                                    bassEnabled = it
                                    selectedAudioPreset = "Manual"
                                    preferences.edit().putBoolean("bass_enabled", it).putString("audio_preset", "Manual").apply()
                                }
                            )
                        }
                        Text("Kekuatan bass: ${bassStrength.toInt()} / 1000", fontSize = 12.sp)
                        Slider(
                            value = bassStrength,
                            onValueChange = {
                                bassStrength = it
                                selectedAudioPreset = "Manual"
                                preferences.edit().putInt("bass_strength", it.toInt()).putString("audio_preset", "Manual").apply()
                            },
                            valueRange = 0f..1000f,
                            enabled = bassEnabled
                        )
                        OutlinedButton(
                            onClick = { showSaveAudioPreset = !showSaveAudioPreset },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (showSaveAudioPreset) "Batal simpan preset" else "Simpan setelan sebagai preset saya") }
                        if (showSaveAudioPreset) {
                            OutlinedTextField(
                                value = customAudioPresetName,
                                onValueChange = { customAudioPresetName = it },
                                singleLine = true,
                                label = { Text("Nama preset") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    val name = customAudioPresetName.trim()
                                    if (name.isNotEmpty() && customAudioPresets.none { it.first.equals(name, ignoreCase = true) } &&
                                        !audioPresets.any { it.first.equals(name, ignoreCase = true) }) {
                                        val preset = Triple(name, equalizerBands.map { it.toInt() }, if (bassEnabled) bassStrength.toInt() else 0)
                                        customAudioPresets.add(preset)
                                        val json = org.json.JSONArray()
                                        customAudioPresets.forEach { item ->
                                            val bandsJson = org.json.JSONArray()
                                            item.second.forEach { bandsJson.put(it) }
                                            json.put(org.json.JSONObject().put("name", item.first).put("bands", bandsJson).put("bass", item.third))
                                        }
                                        preferences.edit().putString("custom_audio_presets", json.toString()).putString("audio_preset", name).apply()
                                        selectedAudioPreset = name
                                        customAudioPresetName = ""
                                        showSaveAudioPreset = false
                                    }
                                },
                                enabled = customAudioPresetName.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Simpan preset") }
                        }
                        Text(
                            "Efek bergantung pada dukungan audio perangkat. Jika tidak didukung, musik tetap dapat diputar normal.",
                            color = textSecondary,
                            fontSize = 11.sp
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showEqualizer = false }) { Text("Selesai", color = skinAccent) }
                }
            )
        }
        if (presetToRename != null) {
            AlertDialog(
                onDismissRequest = { presetToRename = null },
                title = { Text("Ubah nama preset") },
                text = {
                    OutlinedTextField(
                        value = renamedPresetName,
                        onValueChange = { renamedPresetName = it },
                        singleLine = true,
                        label = { Text("Nama preset") }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val oldName = presetToRename
                        val newName = renamedPresetName.trim()
                        val duplicate = customAudioPresets.any {
                            !it.first.equals(oldName, ignoreCase = true) && it.first.equals(newName, ignoreCase = true)
                        } || audioPresets.any { it.first.equals(newName, ignoreCase = true) }
                        if (oldName != null && newName.isNotBlank() && !duplicate) {
                            val index = customAudioPresets.indexOfFirst { it.first == oldName }
                            if (index >= 0) {
                                val item = customAudioPresets[index]
                                customAudioPresets[index] = Triple(newName, item.second, item.third)
                                if (selectedAudioPreset == oldName) {
                                    selectedAudioPreset = newName
                                    preferences.edit().putString("audio_preset", newName).apply()
                                }
                                val json = org.json.JSONArray()
                                customAudioPresets.forEach { preset ->
                                    val bandsJson = org.json.JSONArray()
                                    preset.second.forEach { bandsJson.put(it) }
                                    json.put(org.json.JSONObject().put("name", preset.first).put("bands", bandsJson).put("bass", preset.third))
                                }
                                preferences.edit().putString("custom_audio_presets", json.toString()).apply()
                                presetToRename = null
                            }
                        }
                    }, enabled = renamedPresetName.isNotBlank()) { Text("Simpan", color = skinAccent) }
                },
                dismissButton = {
                    TextButton(onClick = { presetToRename = null }) { Text("Batal") }
                }
            )
        }
        if (presetToDelete != null) {
            AlertDialog(
                onDismissRequest = { presetToDelete = null },
                title = { Text("Hapus preset?") },
                text = { Text("Preset \"$presetToDelete\" akan dihapus dari daftar preset saya.") },
                confirmButton = {
                    TextButton(onClick = {
                        val removedName = presetToDelete
                        customAudioPresets.removeAll { it.first == removedName }
                        if (selectedAudioPreset == removedName) {
                            selectedAudioPreset = "Manual"
                            preferences.edit().putString("audio_preset", "Manual").apply()
                        }
                        val json = org.json.JSONArray()
                        customAudioPresets.forEach { preset ->
                            val bandsJson = org.json.JSONArray()
                            preset.second.forEach { bandsJson.put(it) }
                            json.put(org.json.JSONObject().put("name", preset.first).put("bands", bandsJson).put("bass", preset.third))
                        }
                        preferences.edit().putString("custom_audio_presets", json.toString()).apply()
                        presetToDelete = null
                    }) { Text("Hapus", color = Color(0xFFFF7777)) }
                },
                dismissButton = {
                    TextButton(onClick = { presetToDelete = null }) { Text("Batal") }
                }
            )
        }
        if (showRenamePlaylist && selectedPlaylist != null) {
            AlertDialog(
                onDismissRequest = { showRenamePlaylist = false },
                title = { Text("Ubah nama playlist") },
                text = {
                    OutlinedTextField(
                        value = playlistNameDraft,
                        onValueChange = { playlistNameDraft = it },
                        singleLine = true,
                        label = { Text("Nama baru") }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val oldName = selectedPlaylist
                        val newName = playlistNameDraft.trim()
                        val duplicate = playlists.keys.any { it != oldName && it.equals(newName, ignoreCase = true) }
                        if (oldName != null && newName.isNotBlank() && !duplicate) {
                            val updated = linkedMapOf<String, Set<String>>()
                            playlists.forEach { (name, ids) ->
                                updated[if (name == oldName) newName else name] = ids
                            }
                            playlists = updated
                            selectedPlaylist = newName
                            preferences.edit().putString("playlists_json", savePlaylists(playlists)).apply()
                        }
                        showRenamePlaylist = false
                    }) { Text("Simpan", color = skinAccent) }
                },
                dismissButton = {
                    TextButton(onClick = { showRenamePlaylist = false }) { Text("Batal") }
                }
            )
        }
        if (showDeletePlaylist && selectedPlaylist != null) {
            AlertDialog(
                onDismissRequest = { showDeletePlaylist = false },
                title = { Text("Hapus playlist?") },
                text = { Text("Playlist ${selectedPlaylist} dihapus, tetapi file lagu asli tetap aman.") },
                confirmButton = {
                    TextButton(onClick = {
                        playlists = playlists - selectedPlaylist!!
                        preferences.edit().putString("playlists_json", savePlaylists(playlists)).apply()
                        selectedPlaylist = null
                        showDeletePlaylist = false
                    }) { Text("Hapus", color = Color(0xFFFF7777)) }
                },
                dismissButton = { TextButton(onClick = { showDeletePlaylist = false }) { Text("Batal") } }
            )
        }
        if (showCreatePlaylist) {
            AlertDialog(
                onDismissRequest = { showCreatePlaylist = false },
                title = { Text("Buat playlist") },
                text = { OutlinedTextField(value = newPlaylistName, onValueChange = { newPlaylistName = it },
                    singleLine = true, label = { Text("Nama playlist") }) },
                confirmButton = {
                    TextButton(onClick = {
                        val name = newPlaylistName.trim()
                        if (name.isNotEmpty() && !playlists.keys.any { it.equals(name, true) }) {
                            playlists = playlists + (name to emptySet())
                            preferences.edit().putString("playlists_json", savePlaylists(playlists)).apply()
                        }
                        showCreatePlaylist = false
                    }) { Text("Simpan") }
                },
                dismissButton = { TextButton(onClick = { showCreatePlaylist = false }) { Text("Batal") } }
            )
        }
        editingTrack?.let { track ->
            AlertDialog(
                onDismissRequest = { editingTrack = null },
                title = { Text("Edit metadata lagu") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Perubahan disimpan ke metadata file musik. Android mungkin meminta izin akses.", color = textSecondary, fontSize = 12.sp)
                    TextButton(onClick = { artworkPicker.launch(arrayOf("image/*")) }) {
                        Icon(Icons.Default.Edit, null, tint = skinAccent)
                        Spacer(Modifier.width(6.dp))
                        Text(if (customArtworkUris.containsKey(track.id.toString())) "Ganti cover lagu" else "Pilih cover lagu", color = skinAccent)
                    }
                    OutlinedTextField(value = editTitle, onValueChange = { editTitle = it }, label = { Text("Judul") }, singleLine = true)
                    OutlinedTextField(value = editArtist, onValueChange = { editArtist = it }, label = { Text("Artis") }, singleLine = true)
                    OutlinedTextField(value = editAlbum, onValueChange = { editAlbum = it }, label = { Text("Album") }, singleLine = true)
                } },
                confirmButton = { TextButton(onClick = { onEditTrack(track, editTitle, editArtist, editAlbum); editingTrack = null }, enabled = editTitle.isNotBlank()) { Text("Simpan", color = skinAccent) } },
                dismissButton = { TextButton(onClick = { editingTrack = null }) { Text("Batal") } }
            )
        }
        trackToAdd?.let { track ->
            AlertDialog(
                onDismissRequest = { trackToAdd = null },
                title = { Text("Tambah ke playlist") },
                text = {
                    if (playlists.isEmpty()) Text("Belum ada playlist. Buat playlist melalui tombol +.")
                    else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        playlists.keys.forEach { name ->
                            TextButton(onClick = {
                                val updated = playlists.toMutableMap()
                                updated[name] = updated[name].orEmpty() + track.id.toString()
                                playlists = updated
                                preferences.edit().putString("playlists_json", savePlaylists(playlists)).apply()
                                trackToAdd = null
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text("$name (${playlists[name]?.size ?: 0} lagu)")
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { trackToAdd = null }) { Text("Tutup") } }
            )
        }
    }
}

@Composable
private fun AudioVisualizer(
    mode: String,
    isPlaying: Boolean,
    artworkUri: android.net.Uri? = null,
    modifier: Modifier = Modifier
) {
    val spectrum by AudioSpectrum.levels.collectAsState()
    val hasLiveSpectrum = spectrum.any { it > 0.025f }
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "audio_visualizer")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(
                durationMillis = if (isPlaying) 1100 else 2600,
                easing = androidx.compose.animation.core.LinearEasing
            )
        ),
        label = "visualizer_phase"
    )
    Box(modifier, contentAlignment = Alignment.Center) {
      androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
        if (mode == "ai_wave") {
            val baseRadius = size.minDimension * 0.29f
            drawCircle(Color(0xFF101B1B), radius = baseRadius * 0.88f, center = center)
            drawCircle(Color(0xFF20E6A0).copy(alpha = 0.35f), radius = baseRadius, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
            val count = 180
            val points = ArrayList<androidx.compose.ui.geometry.Offset>(count + 1)
            for (i in 0..count) {
                val angle = (i.toFloat() / count) * (2f * Math.PI.toFloat())
                val live = spectrum[i % spectrum.size]
                val pulse = if (isPlaying && hasLiveSpectrum) live else if (isPlaying) {
                    kotlin.math.abs(kotlin.math.sin(i * 0.31f + phase * 6.28f)) * 0.58f +
                        kotlin.math.abs(kotlin.math.sin(i * 0.13f - phase * 4.2f)) * 0.42f
                } else 0.12f
                val radius = baseRadius + size.minDimension * 0.13f * pulse
                points.add(androidx.compose.ui.geometry.Offset(center.x + kotlin.math.cos(angle) * radius, center.y + kotlin.math.sin(angle) * radius))
            }
            for (i in 0 until count) {
                val color = when (i % 3) {
                    0 -> Color(0xFF35F5A1)
                    1 -> Color(0xFF35D9F5)
                    else -> Color(0xFF658BFF)
                }
                drawLine(color.copy(alpha = 0.72f), points[i], points[i + 1], strokeWidth = 2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            drawCircle(Color(0xFF35F5A1).copy(alpha = 0.8f), radius = 3.dp.toPx(), center = center)
        } else if (mode == "circle") {
            val baseRadius = size.minDimension * 0.29f
            drawCircle(Color(0xFF202820), radius = baseRadius, center = center)
            drawCircle(Accent.copy(alpha = 0.65f), radius = baseRadius * 0.78f, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
            val count = 72
            for (i in 0 until count) {
                val angle = (i.toFloat() / count) * (2f * Math.PI.toFloat())
                val wave = if (isPlaying && hasLiveSpectrum) spectrum[i % spectrum.size] else if (isPlaying) (0.35f + 0.65f * kotlin.math.abs(kotlin.math.sin(i * 0.41f + phase * 6.28f))) else 0.18f
                val inner = baseRadius * 1.12f
                val outer = inner + size.minDimension * 0.12f * wave
                val start = androidx.compose.ui.geometry.Offset(center.x + kotlin.math.cos(angle) * inner, center.y + kotlin.math.sin(angle) * inner)
                val end = androidx.compose.ui.geometry.Offset(center.x + kotlin.math.cos(angle) * outer, center.y + kotlin.math.sin(angle) * outer)
                drawLine(Accent.copy(alpha = 0.45f + wave * 0.55f), start, end, strokeWidth = 2.dp.toPx())
            }
            drawCircle(Accent, radius = 4.dp.toPx(), center = center)
        } else {
            val count = 40
            val gap = 4.dp.toPx()
            val barWidth = (size.width - gap * (count - 1)) / count
            for (i in 0 until count) {
                val wave = if (isPlaying && hasLiveSpectrum) spectrum[(i * spectrum.size / count).coerceIn(0, spectrum.lastIndex)] else if (isPlaying) (0.12f + 0.88f * kotlin.math.abs(kotlin.math.sin(i * 0.57f + phase * 6.28f)) * (0.5f + 0.5f * kotlin.math.abs(kotlin.math.sin(i * 0.19f + phase * 3.14f)))) else 0.08f
                val height = size.height * (0.12f + wave * 0.78f)
                val left = i * (barWidth + gap)
                drawRoundRect(
                    color = Accent.copy(alpha = 0.45f + wave * 0.55f),
                    topLeft = androidx.compose.ui.geometry.Offset(left, (size.height - height) / 2f),
                    size = androidx.compose.ui.geometry.Size(barWidth, height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }
    }
      if ((mode == "ai_wave" || mode == "circle") && artworkUri != null) {
          AsyncImage(model = artworkUri, contentDescription = "Sampul album", contentScale = ContentScale.Crop, modifier = Modifier.size(82.dp).clip(androidx.compose.foundation.shape.CircleShape))
      } else if (mode == "ai_wave" || mode == "circle") {
          Icon(Icons.Default.MusicNote, contentDescription = "Musik", tint = Accent, modifier = Modifier.size(42.dp))
      }
    }

}

@Composable
private fun VinylDisc(
    artworkUri: android.net.Uri?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "vinyl_rotation")
    val animatedRotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(
                durationMillis = 7000,
                easing = androidx.compose.animation.core.LinearEasing
            )
        ),
        label = "vinyl_angle"
    )
    Box(
        modifier = modifier
            .graphicsLayer { rotationZ = if (isPlaying) animatedRotation else 0f }
            .background(Color(0xFF090B09), androidx.compose.foundation.shape.CircleShape)
            .padding(7.dp),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f
            drawCircle(Color(0xFF202420), radius = radius, center = center)
            for (index in 1..18) {
                val grooveRadius = radius * (0.42f + index * 0.027f)
                drawCircle(
                    color = if (index % 2 == 0) Color(0xFF343A34) else Color(0xFF151915),
                    radius = grooveRadius,
                    center = center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx())
                )
            }
            drawCircle(Color(0xFF080908), radius = radius * 0.405f, center = center)
        }
        Box(
            Modifier
                .fillMaxSize(0.43f)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color(0xFF303830)),
            contentAlignment = Alignment.Center
        ) {
            if (artworkUri != null) {
                AsyncImage(
                    model = artworkUri,
                    contentDescription = "Sampul album pada piringan",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Accent, modifier = Modifier.size(42.dp))
            }
            Box(
                Modifier
                    .size(9.dp)
                    .background(Color(0xFFE4E7E1), androidx.compose.foundation.shape.CircleShape)
            )
        }
    }
}

@Composable
private fun TrackArtwork(
    uri: android.net.Uri?,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(12.dp),
    fallbackIconSize: androidx.compose.ui.unit.Dp = 26.dp
) {
    Box(
        modifier = modifier.background(Color(0xFF293128), shape),
        contentAlignment = Alignment.Center
    ) {
        if (uri != null) {
            AsyncImage(
                model = uri,
                contentDescription = "Sampul album",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                tint = Accent,
                modifier = Modifier.size(fallbackIconSize)
            )
        }
    }
}

private data class LyricLine(val timeMs: Long, val text: String)

private fun parseLrc(raw: String): List<LyricLine> {
    val timestamp = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\]""")
    return raw.lineSequence().flatMap { line ->
        val matches = timestamp.findAll(line).toList()
        val text = timestamp.replace(line, "").trim()
        matches.map { match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: 0L
            val seconds = match.groupValues[2].toLongOrNull() ?: 0L
            val fraction = match.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            LyricLine((minutes * 60L + seconds) * 1000L + fraction, text)
        }
    }.filter { it.text.isNotBlank() }.sortedBy { it.timeMs }.toList()
}

private fun loadPlaylists(raw: String?): Map<String, Set<String>> {
    return try {
        val root = org.json.JSONObject(raw ?: "{}")
        buildMap {
            val names = root.keys()
            while (names.hasNext()) {
                val name = names.next()
                val ids = root.optJSONArray(name) ?: org.json.JSONArray()
                put(name, buildSet { for (i in 0 until ids.length()) add(ids.optString(i)) })
            }
        }
    } catch (_: Exception) { emptyMap() }
}

private fun savePlaylists(playlists: Map<String, Set<String>>): String {
    val root = org.json.JSONObject()
    playlists.forEach { (name, ids) -> root.put(name, org.json.JSONArray(ids.toList())) }
    return root.toString()
}

private fun formatTime(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
