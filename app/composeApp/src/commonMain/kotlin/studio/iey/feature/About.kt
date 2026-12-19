@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.runtime.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal data class AppBuild(val version: String, val revision: String, val installer: String)
internal val LocalBuild = staticCompositionLocalOf { AppBuild("开发版", "", "") }
private const val repository = "https://github.com/ienone/IEY"
internal expect suspend fun githubResponse(path: String): String?

internal data class Update(val label: String, val url: String? = null)

internal suspend fun checkRelease(build: AppBuild, get: suspend (String) -> String? = ::githubResponse): Update {
    val release = get("releases/latest")?.let { Json.parseToJsonElement(it).jsonObject }
        ?: return Update("暂无正式版本")
    val tag = release.getValue("tag_name").jsonPrimitive.content
    // GitHub's latest endpoint returns stable releases. A matching stable
    // version supersedes every prerelease of the same major.minor.patch.
    fun core(value: String): List<Int>? {
        val parts = value.removePrefix("v").substringBefore('+').substringBefore('-').split('.')
        if (parts.size != 3) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }
    val latest = requireNotNull(core(tag))
    val current = core(build.version)
    val newer = when {
        current != null -> {
            val difference = latest.zip(current).firstOrNull { (a, b) -> a != b }
            if (difference != null) difference.first > difference.second
            else '-' in build.version.substringBefore('+')
        }
        build.revision.isNotEmpty() -> {
            val comparison = Json.parseToJsonElement(checkNotNull(get("compare/${build.revision}...$tag?per_page=1"))).jsonObject
            comparison.getValue("ahead_by").jsonPrimitive.int > 0
        }
        else -> return Update("查看正式版 $tag", "$repository/releases/latest")
    }
    if (!newer) return Update("已是最新版本")
    val download = release["assets"]?.jsonArray?.firstOrNull {
        it.jsonObject["name"]?.jsonPrimitive?.content?.endsWith("-" + build.installer) == true
    }?.jsonObject?.get("browser_download_url")?.jsonPrimitive?.content
    return if (download != null && download.startsWith("$repository/releases/download/"))
        Update("下载 $tag", download) else Update("查看 $tag", "$repository/releases/latest")
}

@Composable
internal fun AboutSettings() {
    val build = LocalBuild.current
    val browser = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Update?>(null) }
    fun open(url: String) {
        try { browser.openUri(url) } catch (_: Exception) { result = Update("无法打开链接") }
    }
    fun check() {
        if (checking) return
        checking = true
        scope.launch {
            result = try { checkRelease(build) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { Update("检查失败，请重试") }
            finally { checking = false }
        }
    }

    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.primaryContainer) {
        Box(Modifier.fillMaxWidth()) {
            RecordLabel(Modifier.matchParentSize())
            Column(Modifier.fillMaxWidth(.56f).padding(start = 24.dp, top = 24.dp, bottom = 24.dp)) {
                Text("IEY", style = type.displayLarge, fontWeight = FontWeight.Black)
                Text(build.version, style = type.titleMedium)
                Spacer(Modifier.height(24.dp))
                val update = result
                Button(onClick = { update?.url?.let(::open) ?: check() }, enabled = !checking,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.onPrimaryContainer,
                        contentColor = colors.primaryContainer)) {
                    Text(when {
                        checking -> "正在检查…"
                        update?.url != null -> update.label
                        else -> "检查更新"
                    })
                }
                if (!checking && update != null && update.url == null) {
                    Text(update.label, Modifier.padding(top = 8.dp), style = type.bodyMedium)
                }
            }
        }
    }
    SegmentedSettings("项目") {
        projectLink(Glyph.Home, "项目主页", "github.com/ienone/IEY") { open(repository) }
        projectLink(Glyph.History, "版本记录", "查看历次更新与安装包") { open("$repository/releases") }
        projectLink(Glyph.Comment, "问题与建议", "前往 GitHub Issues 反馈") { open("$repository/issues") }
    }
}

private fun SettingsRows.projectLink(icon: Glyph, title: String, summary: String, open: () -> Unit) = item { shapes ->
    val colors = MaterialTheme.colorScheme
    SegmentedListItem(onClick = open, shapes = shapes,
        colors = ListItemDefaults.segmentedColors(containerColor = colors.surfaceContainerHigh),
        leadingContent = { Symbol(icon, Modifier.size(24.dp), colors.primary, filled = false) },
        supportingContent = { Text(summary) },
        trailingContent = { Symbol(Glyph.Forward, Modifier.size(20.dp).rotate(-45f), colors.onSurfaceVariant) },
    ) { Text(title) }
}

@Composable
internal fun RecordLabel(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier) {
        val center = Offset(size.width * .83f, size.height * .5f)
        val radius = minOf(size.width * .265f, size.height * .74f)
        val vinyl = lerp(Color(0xFF10121B), colors.primaryContainer, .14f)
        val sheen = lerp(vinyl, colors.onPrimaryContainer, .22f)
        drawCircle(Brush.sweepGradient(listOf(vinyl, sheen, vinyl, vinyl, sheen, vinyl, vinyl), center),
            radius, center)
        for (ring in 1..6) {
            drawCircle(Color.White.copy(alpha = .12f), radius * (.50f + ring * .065f),
                center, style = Stroke(1.dp.toPx()))
        }
        drawCircle(Color(0xFF94F4DE), radius * .475f, center)
        drawCircle(Color(0xFF104C5A), radius * .46f, center)

        // Keep the launcher mark in its original two colours on the record label.
        val scale = radius / 72f
        fun point(x: Int, y: Int) = center + Offset((x - 56) * scale, (y - 52) * scale)
        fun line(color: Color, x: Int, y: Int, endX: Int, endY: Int) =
            drawLine(color, point(x, y), point(endX, endY), 7 * scale, StrokeCap.Round)
        val mint = Color(0xFF94F4DE)
        val gold = Color(0xFFFFD48D)
        line(mint, 36, 50, 36, 65)
        line(mint, 49, 39, 49, 65)
        line(gold, 60, 45, 68, 56)
        line(gold, 68, 56, 76, 43)
        line(gold, 68, 56, 68, 65)
    }
}
