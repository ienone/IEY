package studio.iey.data

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions

internal interface DesktopLoginStore {
    fun read(interactive: Boolean = false): String?
    fun save(value: String)
    fun remove()
}

// Keep account state independent of the app bundle and disposable artwork caches.
internal class FileLoginStore(private val directory: Path) : DesktopLoginStore {
    private val file = directory.resolve("session")
    private val privateDirectory = PosixFilePermissions.fromString("rwx------")
    private val privateFile = PosixFilePermissions.fromString("rw-------")

    private fun checkDirectory() {
        check(Files.isDirectory(directory, NOFOLLOW_LINKS)) { "账号目录不可用" }
        Files.setPosixFilePermissions(directory, privateDirectory)
    }

    @Synchronized
    override fun read(interactive: Boolean): String? {
        if (Files.notExists(directory, NOFOLLOW_LINKS)) return null
        checkDirectory()
        return try {
            Files.newByteChannel(file, NOFOLLOW_LINKS).use { channel ->
                check(Files.isRegularFile(file, NOFOLLOW_LINKS)) { "账号文件不可用" }
                check(Files.getPosixFilePermissions(file, NOFOLLOW_LINKS) == privateFile) { "账号文件权限异常" }
                java.nio.channels.Channels.newInputStream(channel).bufferedReader().readText().takeIf { it.isNotBlank() }
            }
        } catch (_: NoSuchFileException) {
            null
        }
    }

    @Synchronized
    override fun save(value: String) {
        require(value.isNotBlank())
        Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(privateDirectory))
        checkDirectory()
        val pending = Files.createTempFile(directory, ".pending-", null, PosixFilePermissions.asFileAttribute(privateFile))
        try {
            Files.writeString(pending, value, java.nio.file.StandardOpenOption.WRITE, NOFOLLOW_LINKS)
            Files.move(pending, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    @Synchronized
    override fun remove() {
        if (Files.notExists(directory, NOFOLLOW_LINKS)) return
        checkDirectory()
        Files.deleteIfExists(file)
    }
}
