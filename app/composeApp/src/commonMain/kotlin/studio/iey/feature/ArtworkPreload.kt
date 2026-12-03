package studio.iey.feature

import androidx.compose.runtime.*
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.delay
import studio.iey.navigation.PlayerState

// Keep only Coil keys. Eviction from the image cache must also release the pixels.
internal class ArtworkPreviews {
    private val keys = LinkedHashMap<String, MemoryCache.Key>()

    fun record(url: String, result: SuccessResult) {
        val key = result.memoryCacheKey ?: return
        val source = artworkIdentity(url)
        keys.remove(source)
        keys[source] = key
        if (keys.size > 512) keys.remove(keys.keys.first())
    }

    fun cached(url: String, context: PlatformContext): MemoryCache.Key? {
        val source = artworkIdentity(url)
        val key = keys[source] ?: return null
        if (SingletonImageLoader.get(context).memoryCache?.get(key) != null) return key
        keys.remove(source)
        return null
    }
}

internal fun ImageRequest.Builder.coverSize(pixels: Int) {
    extras[NetEaseCoverThumbnail.pixels] = pixels
    size(pixels, pixels)
    // Coil upgrades undersized samples, but can reuse an original at any display size.
    // Let the renderer scale it instead of caching an enlarged copy per window size.
    precision(Precision.INEXACT)
}

internal fun profileImage(context: PlatformContext, url: String, background: Boolean): ImageRequest =
    ImageRequest.Builder(context).data(url).scale(Scale.FILL).apply {
        if (background) {
            size(1024, 640)
            enablePaletteSampling()
        } else {
            size(256, 256)
            extras[NetEaseCoverThumbnail.enabled] = true
        }
    }.build()

@Composable
internal fun PreloadArtwork(s: PlayerState, playerPixels: Int) {
    if (!LocalRemoteArtwork.current) return
    val context = LocalPlatformContext.current
    val previews = LocalArtworkPalettes.current.previews
    val loader = remember(context) { SingletonImageLoader.get(context) }

    suspend fun load(url: String, request: ImageRequest) {
        val result = loader.execute(request)
        if (result is SuccessResult) previews.record(url, result)
    }

    val avatar = s.account?.avatarUrl
    LaunchedEffect(avatar, loader) {
        if (!avatar.isNullOrBlank()) load(avatar, profileImage(context, avatar, false))
    }
    val background = s.listenerDetails?.backgroundUrl
    LaunchedEffect(background, loader) {
        if (!background.isNullOrBlank()) load(background, profileImage(context, background, true))
    }

    val next = s.nextInQueue.firstOrNull()?.coverUrl
    LaunchedEffect(next, playerPixels, loader) {
        if (next.isNullOrBlank()) return@LaunchedEffect
        delay(450)
        val request = ImageRequest.Builder(context).data(next)
            .scale(Scale.FILL).apply {
                extras[NetEaseCoverThumbnail.enabled] = true
                coverSize(playerPixels)
                enablePaletteSampling()
            }.build()
        load(next, request)
    }

    // Fill just the first shelf, serially, after the visible page has had priority.
    val shelf by remember(s) {
        derivedStateOf {
            (s.orderedPlaylists.take(4).map { it.coverUrl } + s.recent.take(4).map { it.coverUrl })
                .filterNotNull().filter { it.isNotBlank() }.distinct()
        }
    }
    LaunchedEffect(shelf, loader) {
        delay(650)
        for (url in shelf) {
            if (previews.cached(url, context) != null) continue
            val request = ImageRequest.Builder(context).data(url).size(192, 192).scale(Scale.FILL).apply {
                extras[NetEaseCoverThumbnail.enabled] = true
            }.build()
            load(url, request)
        }
    }
}
