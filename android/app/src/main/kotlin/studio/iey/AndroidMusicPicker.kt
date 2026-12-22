package studio.iey

import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.*

@Composable
internal fun androidMusicPicker(s: PlayerState): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            s.importMusic({ uris.map { it.toString() } }) { location ->
                val uri = Uri.parse(location)
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(context, uri)
                    fun tag(key: Int) = reader.extractMetadata(key).orEmpty()
                    val title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE).trim().ifBlank {
                        val displayName = runCatching {
                            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                        }.getOrNull()
                        (displayName ?: uri.lastPathSegment.orEmpty().substringAfterLast('/').substringAfter(':'))
                            .substringBeforeLast('.').ifBlank { "本地音乐" }
                    }
                    DeviceTags(title,
                        tag(MediaMetadataRetriever.METADATA_KEY_ARTIST), tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                        tag(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull() ?: 0, reader.embeddedPicture)
                } finally { reader.release() }
            }
        }
    }
    return { picker.launch(arrayOf("audio/*")) }
}

@Composable
internal fun androidLyricsPicker(s: PlayerState): (ULong) -> Unit {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var song by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = song?.toULongOrNull()
        song = null
        if (id != null && uri != null) scope.launch {
            s.importLyrics(id) { checkNotNull(resolver.openInputStream(uri)) }
        }
    }
    return { id ->
        song = id.toString()
        // Providers disagree about the MIME type of .lrc. Validate the timed text itself.
        picker.launch(arrayOf("*/*"))
    }
}
