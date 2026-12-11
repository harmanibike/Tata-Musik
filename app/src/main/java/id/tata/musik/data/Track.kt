package id.tata.musik.data

import android.net.Uri

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtUri: Uri?,
    val durationMs: Long,
    val uri: Uri,
    val folderPath: String = ""
)
