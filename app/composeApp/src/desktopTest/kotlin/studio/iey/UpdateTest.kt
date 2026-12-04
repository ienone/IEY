package studio.iey.feature

import kotlin.test.*
import kotlinx.coroutines.runBlocking

class UpdateTest {
    private val apk = "https://github.com/ienone/IEY/releases/download/v1.10.0/IEY-v1.10.0-Android-arm64.apk"
    private val release = """{"tag_name":"v1.10.0","assets":[{"name":"other.msi"},{"name":"IEY-Android-arm64.apk","browser_download_url":"$apk"}]}"""

    @Test fun comparesNumericVersionsAndSelectsInstaller() = runBlocking {
        val build = AppBuild("1.9.9", "", "Android-arm64.apk")
        assertEquals(apk, checkRelease(build) { release }.url)
        assertNull(checkRelease(build.copy(version = "1.10.1")) { release }.url)
        assertEquals("暂无正式版本", checkRelease(build) { null }.label)
    }

    @Test fun previewChecksCommitAncestry() = runBlocking {
        val build = AppBuild("preview.10", "abc", "Android-arm64.apk")
        suspend fun check(ahead: Int) = checkRelease(build) { path ->
            when (path) {
                "releases/latest" -> release
                "compare/abc...v1.10.0?per_page=1" -> """{"ahead_by":$ahead}"""
                else -> error(path)
            }
        }
        assertNull(check(0).url)
        assertEquals(apk, check(1).url)
    }
}
