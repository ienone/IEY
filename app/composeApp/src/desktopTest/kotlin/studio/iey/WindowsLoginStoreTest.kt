package studio.iey

import com.sun.jna.Platform
import java.nio.file.Files
import kotlin.test.*
import studio.iey.data.WindowsLoginStore

class WindowsLoginStoreTest {
    @Test
    fun restartReplacementAndLogout() {
        val dir = Files.createTempDirectory("iey-windows-account")
        // Exercise real DPAPI on Windows and the same file lifecycle elsewhere.
        fun open() = if (Platform.isWindows()) WindowsLoginStore(dir)
            else WindowsLoginStore(dir, ByteArray::reversedArray, ByteArray::reversedArray)
        try {
            assertNull(open().read())
            open().save("first fixture")
            assertEquals("first fixture", open().read())
            open().save("第二次登录")
            assertEquals("第二次登录", open().read())
            assertFalse(dir.toFile().listFiles()!!.single().readBytes().contentEquals("第二次登录".encodeToByteArray()))
            open().remove()
            assertNull(open().read())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
