package studio.iey

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeCmf
import kotlin.test.*
import studio.iey.feature.artistPhotoColors
import studio.iey.theme.*

class ColorRolesTest {
    @Test
    fun styleNamesRoundTripAndEveryVariantSuppliesBothModes() {
        assertEquals(PaletteStyle.Cmf, PaletteStyle.restore(null))
        assertEquals(PaletteStyle.Cmf, PaletteStyle.restore("unknown"))
        val source = AppPalette.Ocean.palette
        for (style in PaletteStyle.entries) {
            assertEquals(style, PaletteStyle.restore(style.name))
            for (dark in listOf(false, true)) {
                val colors = ambientScheme(source, dark, style)
                assertTrue(contrast(colors.onPrimary, colors.primary) >= 4.5f, style.name)
                assertTrue(contrast(colors.onSurface, colors.surface) >= 4.5f, style.name)
                assertEquals(4, tones(source, dark, style).size)
                assertSame(colors, ambientScheme(source, dark, style))
            }
        }
        assertNotEquals(ambientScheme(source, true).primary, ambientScheme(source, true, PaletteStyle.Expressive).primary)
    }

    private val covers = listOf(Color.Red, Color.Green, Color.Blue, Color.Yellow, Color.Cyan,
        Color.Magenta, Color.White, Color.Black, Color.Gray, Color(0xff467eb7), Color(0xffefa49b))
        .map { AmbientPalette(it) } + AppPalette.entries.map { it.palette }

    @Test
    fun playbackInkSurvivesUnrelatedPageAndCoverHues() {
        for (dark in listOf(false, true)) {
            val schemes = covers.map { ambientScheme(it, dark) }
            for (page in schemes) for (song in schemes) {
                val row = selectionSurface(song.surfaceContainer, song.primary)
                for (ink in listOf(song.primary, page.onSurfaceVariant)) {
                    assertTrue(contrast(ink, row) >= 4.5f, "${ink.hex()} on ${row.hex()}")
                }
                assertTrue(contrast(song.onPrimary, song.primary) >= 4.5f)
                assertTrue(contrast(song.primary, song.surfaceContainerHigh) >= 4.5f)
            }
        }
    }

    @Test
    fun surfacesKeepTheirOrderAndPhotoActionsRemainReadable() {
        for (dark in listOf(false, true)) for (cover in covers) {
            val c = ambientScheme(cover, dark)
            val layers = listOf(c.surfaceContainerLowest, c.surface, c.surfaceContainerLow,
                c.surfaceContainer, c.surfaceContainerHigh, c.surfaceContainerHighest)
            assertTrue(layers.zipWithNext().all { (a, b) ->
                if (dark) a.luminance() < b.luminance() else a.luminance() > b.luminance()
            })
            val photo = artistPhotoColors(cover, dark)
            assertTrue(contrast(c.onTertiary, c.tertiary) >= 4.5f)
            assertTrue(contrast(c.primary, photo.panel) >= 4.5f, "${c.primary.hex()} on ${photo.panel.hex()}")
            assertTrue(contrast(c.onSurfaceVariant, photo.panel) >= 4.5f)
        }
    }

    @Test
    fun rolesMatchOfficialSingleAndDualSeedCmfInBothModes() {
        for (palette in covers) for (dark in listOf(true, false)) {
            val expected = SchemeCmf(palette.colors.take(2).map { Hct.fromInt(it.toArgb()) }, dark, 0.0)
            val actual = ambientScheme(palette, dark)
            assertEquals(expected.primary, actual.primary.toArgb())
            assertEquals(expected.secondary, actual.secondary.toArgb())
            assertEquals(expected.tertiary, actual.tertiary.toArgb())
            assertEquals(expected.surfaceContainerHigh, actual.surfaceContainerHigh.toArgb())
            assertEquals(expected.onTertiaryFixedVariant, actual.onTertiaryFixedVariant.toArgb())
            assertEquals(expected.error, actual.error.toArgb())
        }
    }

    @Test
    fun secondSeedDrivesTertiaryAndThirdOnlyChangesFlow() {
        val pair = AmbientPalette(Color.Cyan, Color.Magenta)
        val triple = pair.copy(third = Color.Yellow)
        for (dark in listOf(true, false)) {
            val scheme = ambientScheme(pair, dark)
            assertNotEquals(scheme.tertiary, ambientScheme(pair.copy(second = Color.Green), dark).tertiary)
            assertEquals(scheme.tertiary, ambientScheme(triple, dark).tertiary)
            assertEquals(scheme.primary, ambientScheme(triple, dark).primary)
            assertNotEquals(tones(pair, dark), tones(triple, dark))
            assertEquals(4, tones(AmbientPalette(Color.Blue), dark).distinct().size)
        }
    }
}
