package studio.iey.feature

import androidx.compose.runtime.*
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalUriHandler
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
    fun version(value: String) = value.removePrefix("v").split('.').mapNotNull { it.toIntOrNull() }
    val latest = version(tag)
    require(latest.size == 3)
    val current = version(build.version)
    val newer = when {
        current.size == 3 -> latest.zip(current).firstOrNull { it.first != it.second }?.let { it.first > it.second } ?: false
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
    SettingsGroup("IEY") {
        ListItem(headlineContent = { Text("当前版本") }, trailingContent = { Text(build.version) })
    }
    SegmentedSettings("版本与项目") {
        action("检查更新", if (checking) "正在检查" else result?.label ?: "GitHub Releases") {
            val url = result?.url
            if (url != null) open(url)
            else if (!checking) {
                checking = true
                scope.launch {
                    result = try { checkRelease(build) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { Update("检查失败，点击重试") }
                    finally { checking = false }
                }
            }
        }
        action("项目主页", "GitHub") { open(repository) }
    }
}
