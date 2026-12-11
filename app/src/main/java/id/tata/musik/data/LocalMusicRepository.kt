package id.tata.musik.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

class LocalMusicRepository(private val context: Context) {
    fun loadTracks(onlyMusicFiles: Boolean = true, minimumSizeKB: Int = 500, minimumDurationMinutes: Int = 2): List<Track> {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val baseProjection = listOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION
        )
        val hasRelativePath = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
        val projection = (if (hasRelativePath) baseProjection + MediaStore.MediaColumns.RELATIVE_PATH else baseProjection).toTypedArray()
        val selectionParts = mutableListOf<String>()
        if (onlyMusicFiles) selectionParts += "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        if (minimumSizeKB > 0) selectionParts += "${MediaStore.MediaColumns.SIZE} >= ${minimumSizeKB.toLong() * 1024L}"
        if (minimumDurationMinutes > 0) selectionParts += "${MediaStore.Audio.Media.DURATION} >= ${minimumDurationMinutes.toLong() * 60_000L}"
        val selection = selectionParts.takeIf { it.isNotEmpty() }?.joinToString(" AND ")
        val sort = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        val tracks = mutableListOf<Track>()

        context.contentResolver.query(collection, projection, selection, null, sort)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val folderCol = if (hasRelativePath) cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                tracks += Track(
                    id = id,
                    title = cursor.getString(titleCol) ?: "Unknown title",
                    artist = cursor.getString(artistCol) ?: "Unknown artist",
                    album = cursor.getString(albumCol) ?: "Unknown album",
                    albumArtUri = cursor.getLong(albumIdCol).takeIf { it > 0L }?.let { android.net.Uri.parse("content://media/external/audio/albumart/$it") },
                    durationMs = cursor.getLong(durationCol),
                    uri = ContentUris.withAppendedId(collection, id),
                    folderPath = if (folderCol >= 0) cursor.getString(folderCol).orEmpty().trimEnd('/').ifBlank { "Folder utama" } else "Folder tidak diketahui"
                )
            }
        }
        return tracks
    }
}
