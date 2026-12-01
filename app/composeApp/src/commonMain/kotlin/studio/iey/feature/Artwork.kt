package studio.iey.feature

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Scale
import coil3.size.Precision
import kotlin.math.*
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import studio.iey.theme.AmbientPalette

internal val LocalRemoteArtwork = staticCompositionLocalOf { true }

// Scoped to a window. The key includes the URL so a refreshed cover replaces its print fallback.
internal class ArtworkPaletteCache {
    private val samples = LinkedHashMap<Sleeve, AmbientPalette>()
    private val lock = Mutex()

    suspend fun sample(source: Sleeve, painter: Painter): AmbientPalette? =
        withContext(Dispatchers.Default) {
            lock.withLock {
                samples[source]
                    ?: extractAmbientPalette(painter)?.also {
                        if (samples.size >= 512) samples.remove(samples.keys.first())
                        samples[source] = it
                    }
            }
        }
}

internal val LocalArtworkPalettes = staticCompositionLocalOf { ArtworkPaletteCache() }

private val thumbnailSize = Regex("([?&])param=\\d+y\\d+(?=&|#|$)")

internal fun playerCoverUrl(url: String, pixels: Int): String {
    val host = url.substringAfter("://").substringBefore('/').lowercase()
    if (!host.endsWith(".music.126.net")) return url
    return thumbnailSize.replace(url) { "${it.groupValues[1]}param=${pixels}y${pixels}" }
}

// Normalized print coordinates keep the same artwork at thumbnail and sleeve sizes.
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
    onPalette: ((AmbientPalette) -> Unit)? = null,
) {
    val print = remember(sleeve.design) { PrintedSleeve(sleeve) }
    val remote = LocalRemoteArtwork.current && !sleeve.url.isNullOrBlank()
    val cache = LocalArtworkPalettes.current
    var decoded by remember(sleeve, remote) { mutableStateOf<Pair<Sleeve, Painter>?>(null) }
    val accept by rememberUpdatedState(onPalette)
    if (onPalette != null) {
        val source = if (remote) decoded else if (sampleFallback) Sleeve(sleeve.id, null) to print else null
        LaunchedEffect(cache, source) {
            if (source != null)
                cache.sample(source.first.sampleKey, source.second)?.let { accept?.invoke(it) }
        }
    }
    Box(modifier.clip(shape ?: RoundedCornerShape(radius))) {
        if (remote) {
            val context = LocalPlatformContext.current
            val request =
                remember(context, sleeve.url, decodePixels, onPalette != null, cropArtistMatte) {
                    ImageRequest.Builder(context)
                        .data(if (decodePixels != null) playerCoverUrl(sleeve.url, decodePixels) else sleeve.url)
                        .crossfade(180)
                        .apply {
                            if (cropArtistMatte) {
                                scale(Scale.FIT)
                                transformations(ArtistCoverCrop)
                                enablePaletteSampling()
                            }
                            if (decodePixels != null) {
                                size(decodePixels, decodePixels)
                                precision(Precision.EXACT)
                                memoryCacheKeyExtra("player-cover-pixels", decodePixels.toString())
                            }
                            if (onPalette != null) enablePaletteSampling()
                        }
                        .build()
                }
            key(sleeve, request) {
                AsyncImage(
                    request,
                    null,
                    Modifier.fillMaxSize(),
                    placeholder = remember(sleeve.design) { ColorPainter(sleeve.palette.c3) },
                    error = print,
                    contentScale = ContentScale.Crop,
                    onError = { if (sampleFallback && onPalette != null) decoded = Sleeve(sleeve.id, null) to print },
                    onSuccess = {
                        val image = it.result.image
                        if (onAspectRatio != null && image.width > 0 && image.height > 0)
                            onAspectRatio(image.width.toFloat() / image.height)
                        if (onPalette != null) decoded = sleeve to image.asPainter(context)
                    },
                )
            }
        } else {
            Image(print, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        }
    }
}

private class PrintedSleeve(private val sleeve: Sleeve) : Painter() {
    private val index = sleeve.design
    private val grain by lazy {
        Random(index + 71).let { random ->
            List(2) { List(2000) { Offset(random.nextFloat() * 400, random.nextFloat() * 400) } }
        }
    }
    override val intrinsicSize = Size.Unspecified

    override fun DrawScope.onDraw() {
        val w = size.width
        val h = size.height
        val (a, b, c, d) = sleeve.palette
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
