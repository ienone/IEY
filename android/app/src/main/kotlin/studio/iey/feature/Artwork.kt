package studio.iey.feature

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter.State
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Scale
import studio.iey.theme.motionEnabled
import studio.iey.theme.progressiveBottomBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import studio.iey.theme.AmbientPalette

internal val LocalRemoteArtwork = staticCompositionLocalOf { true }

// Scoped to a window and keyed by the source, including the cover URL.
internal class ArtworkPaletteCache(
    private val loadCover: suspend (String) -> Painter? = { null },
) {
    val previews = ArtworkPreviews()
    private val samples = LinkedHashMap<String, AmbientPalette>()
    private val lock = Mutex()
    // Coalesce requests for the same cover without holding the cache lock during network I/O.
    private val loads = Array(32) { Mutex() }

    suspend fun sample(source: Sleeve, painter: Painter): AmbientPalette? =
        sample(source) { painter }

    suspend fun sample(source: Sleeve, painter: () -> Painter?): AmbientPalette? =
        withContext(Dispatchers.Default) {
            val key = source.sampleKey
            val gate = loads[key.hashCode() and (loads.size - 1)]
            gate.withLock {
                val cached = lock.withLock { samples[key] }
                if (cached != null) return@withLock cached
                val url = paletteUrl(source.url)
                val fixed = url?.let { loadCover(it) }?.let(::extractAmbientPalette)
                val palette = fixed ?: painter()?.let(::extractAmbientPalette)
                // Offline artwork is still useful, but must not win future online requests.
                if (palette != null && (url == null || fixed != null)) lock.withLock {
                    if (samples.size >= 512) samples.remove(samples.keys.first())
                    samples[key] = palette
                }
                palette
            }
        }
}

internal val LocalArtworkPalettes = staticCompositionLocalOf { ArtworkPaletteCache() }

// Keep the visible preview through a failed upgrade even if Coil evicts its cache entry.
// This holder belongs to one request and releases the preview when the full image arrives.
private class CoverPreview {
    private var visible: Painter? = null

    fun apply(state: State, fallback: Painter): State {
        when (state) {
            is State.Loading -> visible = state.painter
            is State.Success -> visible = null
            is State.Error -> return state.copy(painter = visible ?: fallback)
            State.Empty -> visible = null
        }
        return state
    }
}

@Composable
fun Artwork(
    sleeve: Sleeve,
    modifier: Modifier,
    radius: Dp = 12.dp,
    shape: Shape? = null,
    decodePixels: Int? = null,
    onAspectRatio: ((Float) -> Unit)? = null,
    cropArtistMatte: Boolean = false,
    captionPalette: AmbientPalette? = null,
    listTint: Boolean = false,
    previewUrl: String? = null,
    onPalette: ((AmbientPalette) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val fallback = remember(scheme.surfaceContainerHigh, scheme.onSurfaceVariant, cropArtistMatte) {
        MissingArtwork(scheme.surfaceContainerHigh, scheme.onSurfaceVariant, portrait = cropArtistMatte)
    }
    val remote = LocalRemoteArtwork.current && !sleeve.url.isNullOrBlank()
    val cache = LocalArtworkPalettes.current
    val decoded = if (onPalette != null && remote) remember(sleeve) {
        mutableStateOf<Painter?>(null)
    } else null
    val sampler = if (listTint) LocalListSampler.current else null
    val shouldSample = onPalette != null
    if (shouldSample) {
        val accept by rememberUpdatedState(onPalette)
        val source = decoded?.value
        LaunchedEffect(cache, sleeve, source) {
            if (source != null) cache.sample(sleeve, source)?.let { accept(it) }
        }
    }
    val fade = if (captionPalette == null) Modifier else Modifier.progressiveBottomBlur(captionPalette)
    Box(modifier.then(fade).clip(shape ?: RoundedCornerShape(radius))) {
        if (remote) {
            // The displayed image stays hardware eligible. Only sample the item that
            // received input, using its already decoded image without a second request.
            val context = LocalPlatformContext.current
            val deferred = if (listTint) remember(sleeve) { mutableStateOf<coil3.Image?>(null) } else null
            if (listTint && needsListSample(sleeve)) {
                val player = listPlayer()
                val image = deferred?.value
                LaunchedEffect(image, sleeve, player) {
                    if (image != null && player != null) {
                        kotlinx.coroutines.delay(100)
                        cache.sample(sleeve) { if (sampler == null) image.asPainter(context) else sampler(image) }
                            ?.let { player.cacheTrackPalette(sleeve, it) }
                    }
                }
            }
            val url = requireNotNull(sleeve.url)
            // Coil skips memory hits. Keep the travelling player cover on its own
            // transition and avoid rebuilding requests when the window loses focus.
            val fadeIn = decodePixels == null && motionEnabled
            val request =
                remember(context, cache, url, previewUrl, decodePixels, shouldSample, cropArtistMatte, fadeIn) {
                    ImageRequest.Builder(context)
                        .data(url)
                        .placeholderMemoryCacheKey(
                            cache.previews.cached(url, context)
                                ?: previewUrl?.let { cache.previews.cached(it, context) }
                        )
                        .apply {
                            if (fadeIn) crossfade(140)
                            if (!cropArtistMatte) extras[NetEaseCoverThumbnail.enabled] = true
                            if (cropArtistMatte) {
                                scale(Scale.FIT)
                                transformations(ArtistCoverCrop)
                                enablePaletteSampling()
                            }
                            if (decodePixels != null) coverSize(decodePixels)
                            if (shouldSample) enablePaletteSampling()
                        }
                        .build()
                }
            key(sleeve, request, shouldSample) {
                val preview = remember { CoverPreview() }
                AsyncImage(
                    request,
                    null,
                    Modifier.fillMaxSize(),
                    transform = { preview.apply(it, fallback) },
                    contentScale = ContentScale.Crop,
                    onState = { state ->
                        when (state) {
                            is State.Success -> {
                                if (!cropArtistMatte) cache.previews.record(url, state.result)
                                val image = state.result.image
                                deferred?.value = image
                                if (onAspectRatio != null && image.width > 0 && image.height > 0)
                                    onAspectRatio(image.width.toFloat() / image.height)
                                decoded?.value = image.asPainter(context)
                            }
                            is State.Error -> decoded?.value = null
                            else -> Unit
                        }
                    },
                )
            }
        } else {
            Image(fallback, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        }
    }
}

private class MissingArtwork(private val surface: Color, private val ink: Color, private val portrait: Boolean) : Painter() {
    override val intrinsicSize = Size.Unspecified

    override fun DrawScope.onDraw() {
        drawRect(surface)
        val unit = (size.minDimension * .36f).coerceAtMost(72.dp.toPx()) / 24f
        translate(center.x - 12f * unit, center.y - 12f * unit) {
            scale(unit, unit, Offset.Zero) {
                val stroke = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                if (portrait) {
                    drawCircle(ink, 3.5f, Offset(12f, 7f), style = stroke)
                    drawArc(ink, 185f, 170f, false, Offset(4f, 14f), Size(16f, 12f), style = stroke)
                } else {
                    drawOval(ink, Offset(2f, 16f), Size(6.5f, 4.5f))
                    drawOval(ink, Offset(14f, 13f), Size(6.5f, 4.5f))
                    drawPath(Path().apply {
                        moveTo(7.6f, 18f)
                        lineTo(7.6f, 6.5f)
                        lineTo(19.6f, 3.5f)
                        lineTo(19.6f, 15f)
                    }, ink, style = stroke)
                }
            }
        }
    }
}
