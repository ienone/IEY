package studio.iey

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Bundle
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import studio.iey.feature.NetEaseCoverKeyer
import studio.iey.feature.enablePaletteSampling
import studio.iey.feature.coverSize
import studio.iey.feature.extractAmbientPalette
import studio.iey.feature.listSamplePainter

/** Exercise the production sampler off the main thread on a real hardware bitmap. */
class HardwarePaletteTest : Instrumentation() {
    private var reactions = false

    override fun onCreate(arguments: Bundle?) {
        reactions = arguments?.getString("reactions") == "true"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        try {
            val input = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
            input.eraseColor(android.graphics.Color.RED)
            val hardware = checkNotNull(input.copy(Bitmap.Config.HARDWARE, false))
            check(hardware.config == Bitmap.Config.HARDWARE)
            repeat(20) {
                val palette = checkNotNull(extractAmbientPalette(checkNotNull(listSamplePainter(hardware.asImage()))))
                check(palette.c0.red > palette.c0.blue && !hardware.isRecycled)
            }
            checkMirrorSampling(hardware, input)
            checkResize()
            if (reactions) checkReactions()
            finish(Activity.RESULT_OK, Bundle().apply { putString("result", "passed") })
        } catch (e: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("failure", e.stackTraceToString()) })
        }
    }

    private fun checkMirrorSampling(hardware: Bitmap, readable: Bitmap) = runBlocking {
        val loader = ImageLoader.Builder(targetContext).components { add(NetEaseCoverKeyer) }.build()
        var fetches = 0
        val fixture = Fetcher.Factory<Uri> { _, _, _ ->
            Fetcher {
                val image = if (fetches++ == 0) hardware else readable
                ImageFetchResult(image.asImage(), false, DataSource.DISK)
            }
        }
        suspend fun request(host: Int, sample: Boolean): SuccessResult {
            val request = ImageRequest.Builder(targetContext)
                .data("https://p$host.music.126.net/fixture/cover.jpg")
                .size(192, 192).fetcherFactory(fixture)
                .apply { if (sample) enablePaletteSampling() }.build()
            return loader.execute(request) as SuccessResult
        }
        try {
            val first = request(1, false)
            check((first.image as BitmapImage).bitmap.config == Bitmap.Config.HARDWARE)
            val second = request(2, true)
            check(first.memoryCacheKey != null && first.memoryCacheKey == second.memoryCacheKey)
            check((second.image as BitmapImage).bitmap.config != Bitmap.Config.HARDWARE)
            check(request(3, true).dataSource == DataSource.MEMORY_CACHE && fetches == 2)
        } finally {
            loader.shutdown()
        }
    }

    private fun checkResize() = runBlocking {
        val file = java.io.File.createTempFile("resize", ".jpg", targetContext.cacheDir)
        val loader = ImageLoader.Builder(targetContext).build()
        try {
            val image = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            suspend fun load(size: Int) = loader.execute(ImageRequest.Builder(targetContext).data(file)
                .apply { coverSize(size); enablePaletteSampling() }.build()) as SuccessResult
            check(load(96).image.width < 600)
            check(load(768).image.width == 600)
            check(load(1024).dataSource == DataSource.MEMORY_CACHE)
            check(loader.memoryCache?.keys?.size == 1)
        } finally {
            loader.shutdown()
            file.delete()
        }
    }
}
