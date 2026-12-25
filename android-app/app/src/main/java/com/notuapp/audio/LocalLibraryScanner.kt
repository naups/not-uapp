package com.notuapp.audio

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log

data class LocalAudioTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val displayName: String,
    val folderName: String,
    val durationMs: Long,
    val mimeType: String,
    val formatBadge: String,
    val isLossless: Boolean,
    val contentUri: Uri
)

object LocalLibraryScanner {
    private const val TAG = "NotUappScan"

    fun scanAudioLibrary(context: Context, maxResults: Int = 250): List<LocalAudioTrack> {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.DISPLAY_NAME)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Audio.Media.RELATIVE_PATH)
            }
        }.toTypedArray()

        val sortOrder = "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
        val losslessSelection =
            "${MediaStore.Audio.Media.MIME_TYPE} IN ('audio/flac', 'audio/x-flac', 'audio/wav', 'audio/x-wav', 'audio/wave', 'audio/vnd.wave') " +
                "OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE '%.flac' " +
                "OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE '%.wav'"

        val tracks = mutableListOf<LocalAudioTrack>()
        val seenIds = mutableSetOf<Long>()

        runCatching {
            context.contentResolver.query(collection, projection, losslessSelection, null, sortOrder)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                } else -1

                while (c.moveToNext() && tracks.size < maxResults) {
                    val id = c.getLong(idCol)
                    if (!seenIds.add(id)) continue
                    val displayName = c.getString(nameCol) ?: "audio"
                    val mime = c.getString(mimeCol) ?: "audio/*"
                    val ext = displayName.substringAfterLast('.', "").uppercase()
                    val isFlac = ext == "FLAC" || mime.contains("flac", ignoreCase = true)
                    val isWav = ext == "WAV" || mime.contains("wav", ignoreCase = true)
                    val badge = if (isFlac) "FLAC" else if (isWav) "WAV" else ext.take(5).ifBlank { "AUDIO" }
                    val relPath = if (relPathCol >= 0) c.getString(relPathCol).orEmpty() else ""
                    val folder = relPath.trim('/').substringAfterLast('/', "Music").ifBlank { "Music" }
                    val rawTitle = c.getString(titleCol).orEmpty().ifBlank { displayName.substringBeforeLast('.') }
                    val rawArtist = c.getString(artistCol).orEmpty()
                        .let { if (it.isBlank() || it == "<unknown>") "Local Library" else it }
                    val rawAlbum = c.getString(albumCol).orEmpty().ifBlank { folder }

                    tracks.add(
                        LocalAudioTrack(
                            id = id,
                            title = rawTitle,
                            artist = rawArtist,
                            album = rawAlbum,
                            displayName = displayName,
                            folderName = folder,
                            durationMs = c.getLong(durCol).coerceAtLeast(0L),
                            mimeType = mime,
                            formatBadge = badge,
                            isLossless = isFlac || isWav,
                            contentUri = ContentUris.withAppendedId(collection, id)
                        )
                    )
                }
            }
        }.onFailure {
            Log.w(TAG, "MediaStore query failed: ${it.message}")
        }
        return tracks.sortedBy { it.title.lowercase() }
    }
}
