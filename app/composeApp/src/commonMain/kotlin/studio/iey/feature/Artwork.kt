package studio.iey.feature

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter.State
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Scale
import coil3.transform.Transformation
import androidx.compose.ui.platform.LocalDensity
import studio.iey.theme.motionEnabled
import studio.iey.theme.ArtworkFade
import studio.iey.theme.progressiveBottomBlur
import kotlin.math.*
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import studio.iey.theme.AmbientPalette

internal val LocalRemoteArtwork = staticCompositionLocalOf { true }
internal val LocalDemoArtwork = staticCompositionLocalOf { false }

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

internal expect fun captionArtworkTransformation(radius: Float, sample: (suspend (Painter) -> Unit)?): Transformation?

@Composable
fun Artwork(
    sleeve: Sleeve,
    modifier: Modifier,
    radius: Dp = 12.dp,
    shape: Shape? = null,
    decodePixels: Int? = null,
    onAspectRatio: ((Float) -> Unit)? = null,
    sampleFallback: Boolean = true,
    cropArtistMatte: Boolean = false,
    captionPalette: AmbientPalette? = null,
    listTint: Boolean = false,
    previewUrl: String? = null,
    onPalette: ((AmbientPalette) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val demo = LocalDemoArtwork.current
    val fallback = if (demo) remember(sleeve.design) { PrintedSleeve(sleeve) }
        else remember(scheme.surfaceContainerHigh, scheme.onSurfaceVariant, cropArtistMatte) {
            MissingArtwork(scheme.surfaceContainerHigh, scheme.onSurfaceVariant, portrait = cropArtistMatte)
        }
    val remote = LocalRemoteArtwork.current && !sleeve.url.isNullOrBlank()
    val cache = LocalArtworkPalettes.current
    val decoded = if (onPalette != null && remote) remember(sleeve) {
        mutableStateOf<Pair<Sleeve, Painter>?>(null)
    } else null
    val sampler = if (listTint) LocalListSampler.current else null
    val shouldSample = onPalette != null
    if (shouldSample) {
        val accept by rememberUpdatedState(onPalette)
        val source = if (remote) decoded?.value else if (demo && sampleFallback) Sleeve(sleeve.id, null) to fallback else null
        LaunchedEffect(cache, source) {
            if (source != null) cache.sample(source.first, source.second)?.let { accept(it) }
        }
    }
    val caption = if (remote && captionPalette != null) {
        val radiusPx = with(LocalDensity.current) { ArtworkFade.Caption.radius.toPx().coerceAtMost(48f) }
        remember(radiusPx, cache, sleeve, onPalette != null) {
            val sample: (suspend (Painter) -> Unit)? = if (onPalette == null || paletteUrl(sleeve.url) != null) null else { painter ->
                cache.sample(sleeve, painter)
                Unit
            }
            captionArtworkTransformation(radiusPx, sample)
        }
    } else null
    val fade = if (captionPalette == null) Modifier else Modifier.progressiveBottomBlur(captionPalette, caption != null)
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
            val fadeIn = LocalMobileUi.current && decodePixels == null && motionEnabled
            val request =
                remember(context, cache, url, previewUrl, decodePixels, shouldSample, cropArtistMatte, caption, fadeIn) {
                    ImageRequest.Builder(context)
                        .data(url)
                        .placeholderMemoryCacheKey(
                            cache.previews.cached(url, context)
                                ?: previewUrl?.let { cache.previews.cached(it, context) }
                        )
                        .apply {
                            if (fadeIn) crossfade(140)
                            if (!cropArtistMatte) extras[NetEaseCoverThumbnail.enabled] = true
                            if (caption != null) transformations(caption)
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
                                if (caption == null && !cropArtistMatte) cache.previews.record(url, state.result)
                                val image = state.result.image
                                deferred?.value = image
                                if (onAspectRatio != null && image.width > 0 && image.height > 0)
                                    onAspectRatio(image.width.toFloat() / image.height)
                                decoded?.value = sleeve to image.asPainter(context)
                            }
                            is State.Error -> decoded?.value = if (demo && sampleFallback && state.painter === fallback)
                                Sleeve(sleeve.id, null) to fallback else null
                            else -> Unit
                        }
                    },
                )
            }
        } else if (demo) {
            Spacer(Modifier.fillMaxSize().drawWithCache {
                // Rasterize the static offline illustration once per visible size, instead
                // of rebuilding its paths on every player or navigation frame.
                val scale = minOf(1f, 640f / size.maxDimension.coerceAtLeast(1f))
                val bitmap = ImageBitmap((size.width * scale).roundToInt().coerceAtLeast(1),
                    (size.height * scale).roundToInt().coerceAtLeast(1))
                val rasterSize = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
                CanvasDrawScope().draw(this, layoutDirection, Canvas(bitmap), rasterSize) {
                    with(fallback) { draw(rasterSize) }
                }
                val dest = IntSize(size.width.roundToInt(), size.height.roundToInt())
                onDrawBehind { drawImage(bitmap, dstSize = dest) }
            })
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

// Geometry is identical wherever the same offline cover is used. Painters still belong
// to individual composables; only the immutable paper grain is shared.
private val printedGrain = List(Sleeve.designCount) { index ->
    lazy {
        Random(index + 71).let { random ->
            List(2) { List(2000) { Offset(random.nextFloat() * 400, random.nextFloat() * 400) } }
        }
    }
}

private class PrintedSleeve(private val sleeve: Sleeve) : Painter() {
    private val index = sleeve.design
    private val grain get() = printedGrain[index].value
    override val intrinsicSize = Size.Unspecified

    override fun DrawScope.onDraw() {
        val w = size.width
        val h = size.height
        val (a, b, c, d) = sleeve.printColors
        val rng = Random(71 + index)
        drawRect(Brush.verticalGradient(listOf(c, b, a)))
        scale(w / 400f, h / 400f, Offset.Zero) {
            when (index % 6) {
                0 -> {
                    drawRect(
                        Brush.verticalGradient(
                            listOf(Color(0xff63394f), Color(0xffdb7361), Color(0xfff3bc80)),
                            endY = 320f,
                        ),
                        size = Size(400f, 400f),
                    )
                    val sun = Offset(if (w / h < 1.5f) 261f else 296f, 168f)
                    scale(h / w, 1f, sun) {
                        drawCircle(
                            Brush.verticalGradient(
                                listOf(Color(0xffffecc0), Color(0xffffa777)),
                                100f,
                                255f,
                            ),
                            68f,
                            sun,
                        )
                    }
                    for (layer in 0..6) {
                        fun ridge(x: Float) =
                            223f +
                                layer * 21 +
                                22 * sin(x * .012f + layer * .81f) +
                                9 * cos(x * .033f + layer) +
                                3 * sin(x * .084f + layer)
                        val land =
                            Path().apply {
                                moveTo(0f, 400f)
                                for (x in 0..400 step 2) lineTo(x.toFloat(), ridge(x.toFloat()))
                                lineTo(400f, 400f)
                                close()
                            }
                        drawPath(land, lerp(Color(0xffb66369), Color(0xff232d42), layer / 6f))
                        repeat(9) { j ->
                            val line =
                                Path().apply {
                                    for (x in 0..400 step 3) {
                                        val y =
                                            ridge(x.toFloat()) +
                                                j * 2.5f +
                                                2 * sin(x * .024f + j * .2f)
                                        if (x == 0) moveTo(0f, y) else lineTo(x.toFloat(), y)
                                    }
                                }
                            drawPath(
                                line,
                                Color(0xfff0b590).copy(alpha = .23f),
                                style = Stroke(.65f),
                            )
                        }
                    }
                    repeat(7) { i ->
                        val x = 90f + i * 12
                        val y = 177f + sin(i * 2f) * 11
                        drawPath(
                            Path().apply {
                                moveTo(x - 4, y - 2)
                                quadraticTo(x - 1, y - 2, x, y + 1)
                                quadraticTo(x + 2, y - 2, x + 5, y - 3)
                            },
                            Color(0xff493547),
                            style = Stroke(1f),
                        )
                    }
                }
                1 -> {
                    drawRect(Brush.linearGradient(listOf(d, c, b)), size = Size(400f, 400f))
                    repeat(92) { k ->
                        val path = Path()
                        for (x in -5..405 step 3) {
                            val y =
                                80 +
                                    k * 3f +
                                    sin(x * .009f + k * .022f) * 54 +
                                    cos(x * .024f + k * .05f) * 22
                            if (x < 0) path.moveTo(x.toFloat(), y) else path.lineTo(x.toFloat(), y)
                        }
                        drawPath(
                            path,
                            lerp(a, Color.White, k / 160f).copy(alpha = .68f),
                            style = Stroke(.95f),
                        )
                    }
                }
                2 -> {
                    drawRect(Color(0xffeeb4a4), size = Size(400f, 400f))
                    listOf(
                            Triple(240f, 196f, 93f),
                            Triple(110f, 300f, 65f),
                            Triple(346f, 330f, 51f),
                        )
                        .forEach { (x, y, r) ->
                            repeat(13) { k ->
                                rotate(k * 360f / 13, Offset(x, y)) {
                                    drawOval(
                                        Brush.verticalGradient(listOf(c, b, d), y - r * 1.4f, y),
                                        Offset(x - r * .26f, y - r * 1.4f),
                                        Size(r * .52f, r * 1.4f),
                                    )
                                }
                            }
                            drawCircle(d, r * .24f, Offset(x, y))
                        }
                }
                3 -> {
                    drawCircle(a, 68f, Offset(264f, 124f))
                    repeat(5) { layer ->
                        repeat(36) {
                            val x = rng.nextFloat() * 440 - 20
                            val y = 174f + layer * 46 + rng.nextFloat() * 24
                            val height = 38f + rng.nextFloat() * 60
                            val pine =
                                Path().apply {
                                    moveTo(x, y - height)
                                    lineTo(x - height * .23f, y)
                                    lineTo(x + height * .23f, y)
                                    close()
                                }
                            drawPath(pine, lerp(b, d, layer / 4f))
                        }
                    }
                }
                4 -> {
                    drawRect(Brush.linearGradient(listOf(d, c)), size = Size(400f, 400f))
                    repeat(160) {
                        drawCircle(
                            Color.White.copy(alpha = rng.nextFloat() * .7f),
                            rng.nextFloat() * 1.2f,
                            Offset(rng.nextFloat() * 400, rng.nextFloat() * 400),
                        )
                    }
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color(0xfff2e8d9), a, c),
                            Offset(208f, 148f),
                            160f,
                        ),
                        91f,
                        Offset(219f, 201f),
                    )
                    drawCircle(a.copy(alpha = .35f), 14f, Offset(291f, 112f))
                }
                else -> {
                    drawCircle(a, 54f, Offset(294f, 140f))
                    repeat(42) { k ->
                        val path =
                            Path().apply {
                                moveTo(0f, 400f)
                                for (x in 0..400 step 4) lineTo(
                                    x.toFloat(),
                                    180f + k * 5 + 35 * sin(x * .012f + k * .16f),
                                )
                                lineTo(400f, 400f)
                                close()
                            }
                        drawPath(path, lerp(a, d, k / 42f))
                        drawPath(path, b, style = Stroke(.8f))
                    }
                }
            }
            grain.forEachIndexed { band, points ->
                drawPoints(
                    points,
                    PointMode.Points,
                    Color.White.copy(alpha = .10f),
                    strokeWidth = if (band == 0) .75f else 1.55f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
