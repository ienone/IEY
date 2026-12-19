package studio.iey.feature

import androidx.compose.runtime.*
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.iey.theme.BackgroundStyle
import studio.iey.theme.prepareScheme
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
    val palettes = LocalArtworkPalettes.current
    val previews = palettes.previews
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

    // Keep only neighbouring artwork in the shared Coil cache. Cancel stale work on skips.
    val next = s.adjacent(1)
    val previous = if (LocalMobileUi.current && s.expansionTarget > .5f) s.adjacent(-1) else null
    val current = s.track?.coverUrl
    val dark = s.dark
    val style = s.paletteStyle
    val contrast = s.highContrastDark
    val sample = s.style != BackgroundStyle.PureTheme && LocalMobileUi.current && s.expansionTarget > .5f
    LaunchedEffect(next, previous, current, playerPixels, loader, sample, dark, style, contrast) {
        delay(if (sample) 150 else 450)
        for (song in listOfNotNull(next, previous).distinctBy { it.coverUrl }) {
            val url = song.coverUrl ?: continue
            if (url.isBlank() || url == current) continue
            val request = ImageRequest.Builder(context).data(url)
                .scale(Scale.FILL).apply {
                    extras[NetEaseCoverThumbnail.enabled] = true
                    coverSize(playerPixels)
                    enablePaletteSampling()
                }.build()
            val result = loader.execute(request) as? SuccessResult ?: continue
            previews.record(url, result)
            if (sample) {
                val sleeve = song.sleeve
                val seed = s.trackPalette(sleeve) ?: palettes.sample(sleeve) { result.image.asPainter(context) } ?: continue
                withContext(Dispatchers.Default) { prepareScheme(seed, dark, style, contrast) }
                s.cacheTrackPalette(sleeve, seed)
            }
        }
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
