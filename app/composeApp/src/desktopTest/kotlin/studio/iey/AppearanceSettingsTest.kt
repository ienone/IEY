package studio.iey

import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import studio.iey.navigation.PlayerState
import studio.iey.theme.AppPalette
import studio.iey.theme.BackgroundStyle
import studio.iey.theme.ambientScheme

class AppearanceSettingsTest {
    @Test
    fun paletteChoicesRemainDistinctAndReadableInBothModes() {
        for (dark in listOf(true, false)) {
            val schemes = AppPalette.entries.map { ambientScheme(it.palette, dark) }
            assertEquals(AppPalette.entries.size, schemes.distinctBy { it.primary }.size)
            for (scheme in schemes) {
                assertTrue(contrast(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5f)
                assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5f)
                assertTrue(contrast(scheme.onSurface, scheme.surfaceContainerHigh) >= 4.5f)
            }
        }
    }

    @Test
    fun restoresAllAppearanceChoicesWhenReopening() {
        withTestPreferences { node ->
            val initial = PlayerState(appearanceStore = DesktopAppearanceStore(node))
            assertTrue(initial.dark)
            assertFalse(initial.reduced)
            assertEquals(BackgroundStyle.PlayerStageOnly, initial.style)
            assertEquals(AppPalette.Ocean, initial.appPalette)
            initial.dark = false
            initial.reduced = true
            initial.style = BackgroundStyle.FullAmbientFlow
            initial.appPalette = AppPalette.Iris
            node.flush()

            val reopened = PlayerState(appearanceStore = DesktopAppearanceStore(Preferences.userRoot().node(node.absolutePath())))
            assertFalse(reopened.dark)
            assertTrue(reopened.reduced)
            assertEquals(BackgroundStyle.FullAmbientFlow, reopened.style)
            assertEquals(AppPalette.Iris, reopened.appPalette)
        }
    }

    @Test
    fun unknownStyleKeepsOtherPreferencesAndMissingThemeUsesTheSuppliedDefault() {
        withTestPreferences { node ->
            node.put("style", "obsolete")
            node.put("palette", "obsolete")
            node.putBoolean("reducedMotion", true)
            val state = PlayerState(darkMode = false, appearanceStore = DesktopAppearanceStore(node))
            assertFalse(state.dark)
            assertTrue(state.reduced)
            assertEquals(BackgroundStyle.PlayerStageOnly, state.style)
            assertEquals(AppPalette.Ocean, state.appPalette)
        }
    }

    private fun withTestPreferences(test: (Preferences) -> Unit) {
        val node = Preferences.userRoot().node("studio/iey/tests/" + UUID.randomUUID())
        try {
            test(node)
        } finally {
            node.removeNode()
            node.flush()
        }
    }
}
