package studio.iey

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*
import studio.iey.data.FileLoginStore

class FileLoginStoreTest {
    private val root = Files.createTempDirectory("iey-login-test")
    private val directory = root.resolve("account")
    private val file = directory.resolve("session")
    private fun open() = FileLoginStore(directory)

    @AfterTest
    fun cleanup() { root.toFile().deleteRecursively() }

    @Test
    fun freshInstallRestartReplacementAndSignOut() {
        assertNull(open().read())
        assertFalse(Files.exists(directory))
        open().save("first fixture")
        assertEquals("first fixture", open().read())
        open().save("第二次登录")
        assertEquals("第二次登录", open().read())
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertEquals(listOf("session"), directory.toFile().list()!!.toList())
        open().remove()
        open().remove()
        assertNull(open().read())
    }

    @Test
    fun refusesRedirectedAccountFileAndReplacesItOnNewLogin() {
        Files.createDirectory(directory)
        val other = Files.writeString(root.resolve("other"), "untouched")
        Files.createSymbolicLink(file, other)
        assertFails { open().read() }
        open().save("new fixture")
        assertEquals("new fixture", open().read())
        assertEquals("untouched", Files.readString(other))
    }

    @Test
    fun failedSaveCleansTemporaryFile() {
        Files.createDirectories(file)
        assertFails { open().save("fixture") }
        assertEquals(listOf("session"), directory.toFile().list()!!.toList())
    }
}
