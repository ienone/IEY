package studio.iey

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Bundle
import coil3.asImage
import studio.iey.feature.extractAmbientPalette
import studio.iey.feature.listSamplePainter

/** Exercise the production sampler off the main thread on a real hardware bitmap. */
class HardwarePaletteTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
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
            finish(Activity.RESULT_OK, Bundle().apply { putString("result", "passed") })
        } catch (e: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("failure", e.stackTraceToString()) })
        }
    }
}
