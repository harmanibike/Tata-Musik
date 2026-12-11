package id.tata.musik

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import id.tata.musik.playback.MusicPlaybackService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.tata.musik.data.LocalMusicRepository
import id.tata.musik.data.Track

private val Background = Color(0xFF101210)
private val SurfaceDark = Color(0xFF1B201C)
private val Accent = Color(0xFFB8F34A)

class MainActivity : ComponentActivity() {
    private var refreshLibrary by mutableIntStateOf(0)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController by mutableStateOf<MediaController?>(null)
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshLibrary++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                var tracks by remember { mutableStateOf(emptyList<Track>()) }
                LaunchedEffect(refreshLibrary) {
                    if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                        tracks = LocalMusicRepository(this@MainActivity).loadTracks()
                    }
                }
                HomeScreen(tracks, mediaController)
            }
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
        super.onDestroy()
    }
}

@Composable
private fun HomeScreen(tracks: List<Track>, player: MediaController?) {
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("tata_musik_preferences", android.content.Context.MODE_PRIVATE) }
    var favorites by remember {
        mutableStateOf(preferences.getStringSet("favorite_track_ids", emptySet()).orEmpty().toSet())
    }
    var showFavorites by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val visibleTracks = remember(tracks, searchQuery, showFavorites, favorites) {
        tracks.filter { track ->
            val matchesSearch = searchQuery.isBlank() ||
                track.title.contains(searchQuery, ignoreCase = true) ||
                track.artist.contains(searchQuery, ignoreCase = true) ||
                track.album.contains(searchQuery, ignoreCase = true)
            val matchesFavorite = !showFavorites || track.id.toString() in favorites
            matchesSearch && matchesFavorite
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

    DisposableEffect(player, tracks) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { shuffleEnabled = shuffleModeEnabled }
            override fun onRepeatModeChanged(newRepeatMode: Int) { repeatMode = newRepeatMode }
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

    fun playTrack(track: Track) {
        val index = tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        val queue = tracks.map { item ->
            MediaItem.Builder()
                .setUri(item.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(item.title)
                        .setArtist(item.artist)
                        .setAlbumTitle(item.album)
                        .build()
                )
                .build()
        }
        player?.setMediaItems(queue, index, 0L)
        player?.prepare()
        player?.play()
        currentTrack = track
    }
    Surface(modifier = Modifier.fillMaxSize(), color = Background) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.MusicNote, null, tint = Accent, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(8.dp))
                Text("Tata Musik", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("LOCAL PLAYER", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(24.dp))
            Text("Musik di perangkat", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("${tracks.size} lagu ditemukan", color = Color.LightGray, fontSize = 13.sp)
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
                    focusedBorderColor = Accent,
                    unfocusedBorderColor = Color(0xFF424842),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !showFavorites, onClick = { showFavorites = false }, label = { Text("Semua") })
                FilterChip(selected = showFavorites, onClick = { showFavorites = true }, label = { Text("Favorit") }, leadingIcon = { Icon(Icons.Default.Favorite, null) })
            }
            Spacer(Modifier.height(8.dp))
            if (tracks.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.MusicNote, null, tint = Accent, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("Belum ada lagu", fontWeight = FontWeight.SemiBold)
                        Text("Izinkan akses audio atau tambahkan musik ke perangkat.", color = Color.LightGray, fontSize = 12.sp)
                    }
                }
            } else if (visibleTracks.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(if (showFavorites && searchQuery.isBlank()) "Belum ada lagu favorit" else "Lagu tidak ditemukan", color = Color.LightGray)
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(visibleTracks, key = { it.id }) { track ->
                        Row(
                            Modifier.fillMaxWidth().background(SurfaceDark, RoundedCornerShape(12.dp))
                                .clickable { playTrack(track) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(44.dp).background(Color(0xFF293128), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.MusicNote, null, tint = Accent)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(track.title, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                Text(track.artist, maxLines = 1, color = Color.LightGray, fontSize = 12.sp)
                            }
                            IconButton(onClick = { toggleFavorite(track) }) {
                                Icon(
                                    if (track.id.toString() in favorites) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    contentDescription = "Favorit",
                                    tint = if (track.id.toString() in favorites) Accent else Color.LightGray
                                )
                            }
                            Icon(Icons.Default.PlayArrow, null, tint = Accent)
                        }
                    }
                }
            }
            currentTrack?.let { track ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp)
                        .background(Color(0xFF293128), RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.MusicNote, null, tint = Accent, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(track.title, maxLines = 1, fontWeight = FontWeight.SemiBold)
                        Text(track.artist, maxLines = 1, color = Color.LightGray, fontSize = 11.sp)
                    }
                    IconButton(onClick = { player?.shuffleModeEnabled = !(player?.shuffleModeEnabled ?: false) }) {\n                        Icon(Icons.Default.Shuffle, "Acak", tint = if (shuffleEnabled) Accent else Color.LightGray)\n                    }\n                    IconButton(onClick = { player?.repeatMode = when (player?.repeatMode) {\n                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL\n                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE\n                        else -> Player.REPEAT_MODE_OFF\n                    } }) {\n                        Icon(Icons.Default.Repeat, "Ulangi", tint = if (repeatMode == Player.REPEAT_MODE_OFF) Color.LightGray else Accent)\n                    }\n                    IconButton(onClick = { player?.seekToPreviousMediaItem() }) {
                        Icon(Icons.Default.SkipPrevious, "Sebelumnya", tint = Color.White)
                    }
                    IconButton(onClick = {
                        if (player?.isPlaying == true) player.pause() else player?.play()
                    }) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (isPlaying) "Jeda" else "Putar", tint = Accent
                        )
                    }
                    IconButton(onClick = { player?.seekToNextMediaItem() }) {
                        Icon(Icons.Default.SkipNext, "Berikutnya", tint = Color.White)
                    }
                }
            }
        }
    }
}
