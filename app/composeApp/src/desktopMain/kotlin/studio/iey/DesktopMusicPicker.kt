package studio.iey

import androidx.compose.runtime.*
import java.io.File
import javax.swing.JFileChooser
import kotlinx.coroutines.*
import studio.iey.bindings.readLocalAudio
import studio.iey.data.*
import studio.iey.navigation.*

@Composable
internal fun desktopMusicPicker(s: PlayerState): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        val chooser = JFileChooser().apply {
            dialogTitle = "选择歌曲或音乐目录"
            fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
            isMultiSelectionEnabled = true
        }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) scope.launch {
            val library = s.deviceMusic as? FileMusicLibrary ?: return@launch
            val roots = chooser.selectedFiles.toList()
            s.notice = PlayerNotice("正在读取本地音乐")
            request({
                val paths = withContext(Dispatchers.IO) {
                    val formats = setOf("mp3", "flac", "m4a", "aac", "ogg", "wav", "mp4")
                    roots.flatMap { root -> root.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                        .filter { it.isFile && it.extension.lowercase() in formats }.map(File::getAbsolutePath).toList() }
                }
                library.add(paths) { path ->
                    val tags = readLocalAudio(path)
                    DeviceTags(tags.title.ifBlank { File(path).nameWithoutExtension }, tags.artist, tags.album,
                        tags.durationMs.toLong(), tags.artwork)
                }
            }, { s.notice = PlayerNotice("已读取 $it 首本地音乐") }, { s.notice = PlayerNotice("本地音乐读取失败") })
        }
    }
}
