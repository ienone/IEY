package studio.iey.feature

import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun githubResponse(path: String): String? = withContext(Dispatchers.IO) {
    val connection = URI("https://api.github.com/repos/ienone/IEY/$path").toURL().openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8000
        connection.readTimeout = 10000
        connection.setRequestProperty("User-Agent", "IEY")
        when (connection.responseCode) {
            404 -> null
            200 -> connection.inputStream.bufferedReader().use { it.readText() }
            else -> error("GitHub HTTP ${connection.responseCode}")
        }
    } finally { connection.disconnect() }
}
