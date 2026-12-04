package studio.iey.data

import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinCrypt
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

// DPAPI binds the file to the current Windows user. Startup must never prompt.
internal class WindowsLoginStore(
    private val directory: Path,
    private val protect: (ByteArray) -> ByteArray = {
        Crypt32Util.cryptProtectData(it, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN)
    },
    private val unprotect: (ByteArray) -> ByteArray = {
        Crypt32Util.cryptUnprotectData(it, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN)
    },
) : DesktopLoginStore {
    private val file = directory.resolve("session.dpapi")

    @Synchronized
    override fun read(interactive: Boolean): String? {
        val bytes = try {
            Files.readAllBytes(file)
        } catch (_: NoSuchFileException) {
            return null
        }
        return unprotect(bytes).decodeToString(throwOnInvalidSequence = true).takeIf { it.isNotBlank() }
    }

    @Synchronized
    override fun save(value: String) {
        require(value.isNotBlank())
        val bytes = protect(value.encodeToByteArray())
        Files.createDirectories(directory)
        val pending = Files.createTempFile(directory, ".pending-", null)
        try {
            Files.write(pending, bytes)
            Files.move(pending, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    @Synchronized
    override fun remove() {
        Files.deleteIfExists(file)
    }
}
