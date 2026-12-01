package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToLong
import okio.Path

@Composable
internal fun ArtworkStorageSettings(
    loader: ImageLoader = SingletonImageLoader.get(LocalPlatformContext.current),
    directory: Path = artworkCacheDirectory(LocalPlatformContext.current),
) {
    var usage by remember(loader) { mutableStateOf<ArtworkCacheUsage?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    suspend fun readUsage(clear: Boolean) {
        if (busy) return
        busy = true
        try {
            usage = artworkCacheUsage(loader, directory, clear)
            status = if (clear) "图片缓存已清理" else ""
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            status = if (clear) "清理失败，请重试" else "读取缓存失败"
        } finally {
            busy = false
        }
    }
    LaunchedEffect(loader, directory) { readUsage(false) }
    val cs = MaterialTheme.colorScheme
    SettingsGroup("封面与头像") {
        val snapshot = usage
        if (snapshot == null) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Label(if (status.isEmpty()) "正在读取缓存" else status, muted = true, modifier = Modifier.weight(1f))
                if (!busy && status.isNotEmpty()) TextButton(onClick = { scope.launch { readUsage(false) } }) { Text("重试") }
            }
        } else {
            if (snapshot.disk != null) {
                CacheUsageRow("磁盘缓存", snapshot.disk, cs.primary)
                RowDivider()
            }
            if (snapshot.memory != null) {
                CacheUsageRow("内存缓存", snapshot.memory, cs.tertiary)
                RowDivider()
            }
            val used = (snapshot.disk?.bytes ?: 0) + (snapshot.memory?.bytes ?: 0)
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Label(status.ifBlank { "清理后，浏览时会重新加载图片" }, MaterialTheme.typography.bodySmall,
                    muted = true, modifier = Modifier.weight(1f), maxLines = 2)
                FilledTonalButton(enabled = used > 0 && !busy, onClick = { scope.launch { readUsage(true) } },
                    modifier = Modifier.testTag("clear-artwork-cache")) {
                    Text(if (busy) "正在清理" else "清理缓存")
                }
            }
        }
    }
}

@Composable
private fun CacheUsageRow(title: String, usage: CacheUsage, tint: Color) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Label(title, MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Label(formatCacheBytes(usage.bytes), MaterialTheme.typography.titleMedium, color = tint)
        }
        val fraction = if (usage.capacity > 0) (usage.bytes.toFloat() / usage.capacity).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(6.dp),
            color = tint, trackColor = tint.copy(alpha = .16f), drawStopIndicator = {})
        Label("上限 ${formatCacheBytes(usage.capacity)}", MaterialTheme.typography.bodySmall, muted = true)
    }
}

internal fun formatCacheBytes(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    val (unit, label) = when {
        bytes >= 1_000_000_000 -> 1_000_000_000 to "GB"
        bytes >= 1_000_000 -> 1_000_000 to "MB"
        else -> 1000 to "KB"
    }
    val tenths = (bytes.toDouble() * 10 / unit).roundToLong()
    val value = if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
    return "$value $label"
}
