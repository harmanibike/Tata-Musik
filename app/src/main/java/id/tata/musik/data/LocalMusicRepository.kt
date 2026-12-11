package id.tata.musik.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

data class LibraryScanResult(
    val tracks: List<Track> = emptyList(),
    val scannedCount: Int = 0,
    val excludedNonMusic: Int = 0,
    val excludedBySize: Int = 0,
    val excludedByDuration: Int = 0
)

class LocalMusicRepository(private val context: Context) {
    fun scanLibrary(onlyMusicFiles: Boolean = true, minimumSizeKB: Int = 500, minimumDurationMinutes: Int = 2): LibraryScanResult {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val baseProjection = listOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.IS_MUSIC,
            MediaStore.MediaColumns.SIZE
        )
        val hasRelativePath = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
        val projection = (if (hasRelativePath) baseProjection + MediaStore.MediaColumns.RELATIVE_PATH else baseProjection).toTypedArray()
        val sort = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        val tracks = mutableListOf<Track>()
        var scannedCount = 0
        var excludedNonMusic = 0
        var excludedBySize = 0
        var excludedByDuration = 0
        context.contentResolver.query(collection, projection, null, null, sort)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val musicCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_MUSIC)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val folderCol = if (hasRelativePath) cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
            while (cursor.moveToNext()) {
                scannedCount++
                val isMusic = cursor.getInt(musicCol) != 0
                val sizeBytes = cursor.getLong(sizeCol)
                val durationMs = cursor.getLong(durationCol)
                when {
                    onlyMusicFiles && !isMusic -> { excludedNonMusic++; continue }
                    minimumSizeKB > 0 && sizeBytes < minimumSizeKB.toLong() * 1024L -> { excludedBySize++; continue }
                    minimumDurationMinutes > 0 && durationMs < minimumDurationMinutes.toLong() * 60_000L -> { excludedByDuration++; continue }
                }
                val id = cursor.getLong(idCol)
                tracks += Track(
                    id = id,
                    title = cursor.getString(titleCol) ?: "Unknown title",
                    artist = cursor.getString(artistCol) ?: "Unknown artist",
                    album = cursor.getString(albumCol) ?: "Unknown album",
                    albumArtUri = cursor.getLong(albumIdCol).takeIf { it > 0L }?.let { android.net.Uri.parse("content://media/external/audio/albumart/$it") },
                    durationMs = durationMs,
                    uri = ContentUris.withAppendedId(collection, id),
                    folderPath = if (folderCol >= 0) cursor.getString(folderCol).orEmpty().trimEnd('/').ifBlank { "Folder utama" } else "Folder tidak diketahui"
                )
            }
        }
        return LibraryScanResult(tracks, scannedCount, excludedNonMusic, excludedBySize, excludedByDuration)
    }

    fun loadTracks(onlyMusicFiles: Boolean = true, minimumSizeKB: Int = 500, minimumDurationMinutes: Int = 2): List<Track> =
        scanLibrary(onlyMusicFiles, minimumSizeKB, minimumDurationMinutes).tracks
}