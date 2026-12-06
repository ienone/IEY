package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    val context = LocalPlatformContext.current
    var diskLimit by remember(context) { mutableStateOf(readCacheLimit(context, CacheLimit.Disk)) }
    var editing by rememberSaveable { mutableStateOf<CacheLimit?>(null) }
    editing?.let { limit ->
        val current = if (limit == CacheLimit.Disk) diskLimit else loader.memoryCache?.maxSize ?: limit.defaultBytes
        CacheLimitDialog(limit, current, dismiss = { editing = null }) { bytes ->
            editing = null
            scope.launch {
                busy = true
                try {
                    withContext(Dispatchers.IO) {
                        saveCacheLimit(context, limit, bytes)
                        if (limit == CacheLimit.Memory) loader.memoryCache?.maxSize = bytes
                    }
                    if (limit == CacheLimit.Disk) diskLimit = bytes
                    usage = artworkCacheUsage(loader, directory)
                    status = ""
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    status = "未能更新缓存上限，请重试"
                } finally { busy = false }
            }
        }
    }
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
                CacheUsageRow(CacheLimit.Disk, snapshot.disk, cs.primary, diskLimit, !busy) { editing = CacheLimit.Disk }
                RowDivider()
            }
            if (snapshot.memory != null) {
                CacheUsageRow(CacheLimit.Memory, snapshot.memory, cs.tertiary, snapshot.memory.capacity, !busy) { editing = CacheLimit.Memory }
                RowDivider()
            }
            val used = (snapshot.disk?.bytes ?: 0) + (snapshot.memory?.bytes ?: 0)
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Label(status.ifBlank { "清理后，浏览时会重新加载图片" }, MaterialTheme.typography.bodySmall,
                    muted = true, modifier = Modifier.weight(1f), maxLines = 2)
                FilledTonalButton(enabled = used > 0 && !busy, onClick = { scope.launch { readUsage(true) } },
                    modifier = Modifier.testTag("clear-artwork-cache")) {
                    Text("清理缓存")
                }
            }
        }
    }
}

@Composable
private fun CacheUsageRow(limit: CacheLimit, usage: CacheUsage, tint: Color, target: Long, enabled: Boolean, edit: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Label(limit.title, MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Label(formatCacheBytes(usage.bytes), MaterialTheme.typography.titleMedium, color = tint)
        }
        val fraction = if (usage.capacity > 0) (usage.bytes.toFloat() / usage.capacity).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(6.dp),
            color = tint, trackColor = tint.copy(alpha = .16f), drawStopIndicator = {})
        Row(verticalAlignment = Alignment.CenterVertically) {
            val pending = if (target == usage.capacity) "" else "\n重启后调整为 ${formatCacheBytes(target)}"
            Text("上限 ${formatCacheBytes(usage.capacity)}$pending", Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = edit, enabled = enabled, modifier = Modifier.testTag("edit-cache-${limit.key}")) {
                Text("调整上限")
            }
        }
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

@Composable
private fun CacheLimitDialog(limit: CacheLimit, current: Long, dismiss: () -> Unit, save: (Long) -> Unit) {
    val initial = if (current % 1_000_000L == 0L) (current / 1_000_000L).toString() else ""
    var input by rememberSaveable(limit) { mutableStateOf(initial) }
    val bytes = limit.bytes(input)
    AlertDialog(onDismissRequest = dismiss, title = { Text("${limit.title}上限") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (limit == CacheLimit.Disk) "下次启动时生效。超出上限时，优先移除最近较少使用的图片。"
                else "保存后立即生效。上限越高，浏览时可复用的图片越多，也会占用更多内存。")
            OutlinedTextField(input, { if (it.length <= 5 && it.all(Char::isDigit)) input = it },
                modifier = Modifier.fillMaxWidth().testTag("cache-limit-input"), singleLine = true,
                label = { Text("容量上限") }, placeholder = { Text("当前 ${formatCacheBytes(current)}") }, suffix = { Text("MB") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = input.isNotEmpty() && bytes == null, supportingText = { Text("可设置 ${limit.rangeMB.first}–${limit.rangeMB.last} MB") })
            TextButton(onClick = { save(limit.defaultBytes) }) { Text("恢复默认（${formatCacheBytes(limit.defaultBytes)}）") }
        }
    }, confirmButton = { TextButton(enabled = bytes != null, onClick = { bytes?.let(save) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}
