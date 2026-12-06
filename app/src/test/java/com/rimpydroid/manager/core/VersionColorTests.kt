package com.rimpydroid.manager.core

import com.rimpydroid.manager.ui.Translations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The colour of the RimWorld versions a mod supports: green unless another one is chosen, and always readable. Pure JVM. */
class VersionColorTests {

    private val black = ThemeColors.BLACK
    private val white = ThemeColors.WHITE

    // the greys that cards and bars use behind text (the darkest of each scheme)
    private val lightGrey = 0xFFE6E6E6.toInt()
    private val darkGrey = 0xFF262626.toInt()

    @Test
    fun theDefaultIsGreen() {
        assertEquals("nothing chosen is the default", 0, AppConfig().versionColor)
        for (dark in listOf(false, true)) {
            val c = ThemeColors.versionColorFor(0, dark)
            assertTrue("dark=$dark", ThemeColors.green(c) > ThemeColors.red(c) && ThemeColors.green(c) > ThemeColors.blue(c))
            assertEquals(0xFF, c ushr 24)
        }
        assertEquals(ThemeColors.VERSION_GREEN_ON_WHITE, ThemeColors.versionColorFor(0, dark = false))
        assertEquals(ThemeColors.VERSION_GREEN_ON_BLACK, ThemeColors.versionColorFor(0, dark = true))
    }

    @Test
    fun theDefaultGreenReadsOnWhiteOnBlackAndOnTheGreysOfCards() {
        val onWhite = ThemeColors.versionColorFor(0, dark = false)
        val onBlack = ThemeColors.versionColorFor(0, dark = true)
        assertTrue(ThemeColors.contrast(onWhite, white) >= 5.7)
        assertTrue(ThemeColors.contrast(onWhite, lightGrey) >= 4.5)
        assertTrue(ThemeColors.contrast(onBlack, black) >= 6.5)
        assertTrue(ThemeColors.contrast(onBlack, darkGrey) >= 4.5)
    }

    @Test
    fun presetsStartWithGreenAndAreAllDifferent() {
        val presets = ThemeColors.VERSION_PRESETS
        assertEquals(0, presets.first().argb)
        assertEquals("Green", presets.first().name)
        assertEquals(presets.size, presets.map { it.argb }.toSet().size)
        assertEquals(presets.size, presets.map { it.name }.toSet().size)
        assertTrue(presets.drop(1).all { it.argb ushr 24 == 0xFF })
        // nothing on offer is the same colour as the default
        assertTrue(presets.drop(1).none { it.argb == ThemeColors.VERSION_GREEN_ON_WHITE })
    }

    @Test
    fun everyPresetIsReadableOnWhiteOnBlackAndOnTheGreysOfCards() {
        for (preset in ThemeColors.VERSION_PRESETS) {
            val light = ThemeColors.versionColorFor(preset.argb, dark = false)
            val dark = ThemeColors.versionColorFor(preset.argb, dark = true)
            assertTrue(preset.name, ThemeColors.contrast(light, white) >= 5.7)
            assertTrue(preset.name, ThemeColors.contrast(light, lightGrey) >= 4.5)
            assertTrue(preset.name, ThemeColors.contrast(dark, black) >= 6.5)
            assertTrue(preset.name, ThemeColors.contrast(dark, darkGrey) >= 4.5)
        }
    }

    @Test
    fun everyPresetLooksOnWhiteExactlyAsItIsDefined() {
        for (preset in ThemeColors.VERSION_PRESETS.drop(1)) {
            assertEquals(preset.name, preset.argb, ThemeColors.versionColorFor(preset.argb, dark = false))
        }
    }

    @Test
    fun aChosenColourThatIsTooLightIsMadeReadableOnWhite() {
        val yellow = 0xFFFFFF00.toInt()
        val onWhite = ThemeColors.versionColorFor(yellow, dark = false)
        assertNotEquals(yellow, onWhite)
        assertTrue(ThemeColors.contrast(onWhite, white) >= 5.7)
        // and yellow is fine on black as it is
        assertEquals(yellow, ThemeColors.versionColorFor(yellow, dark = true))
    }

    @Test
    fun aChosenColourThatIsTooDarkIsMadeReadableOnBlack() {
        val navy = 0xFF000080.toInt()
        val onBlack = ThemeColors.versionColorFor(navy, dark = true)
        assertNotEquals(navy, onBlack)
        assertTrue(ThemeColors.contrast(onBlack, black) >= 6.5)
        assertEquals(navy, ThemeColors.versionColorFor(navy, dark = false))
    }

    @Test
    fun aSavedColourWithoutAlphaIsDrawnOpaque() {
        for (dark in listOf(false, true)) {
            assertEquals(0xFF, ThemeColors.versionColorFor(0x001565C0, dark) ushr 24)
        }
    }

    @Test
    fun anyColourStaysReadableAndOpaque() {
        val random = Random(5)
        repeat(3000) {
            val saved = random.nextInt()
            if (saved == 0) return@repeat
            val light = ThemeColors.versionColorFor(saved, dark = false)
            val dark = ThemeColors.versionColorFor(saved, dark = true)
            assertEquals(0xFF, light ushr 24)
            assertEquals(0xFF, dark ushr 24)
            assertTrue("light ${Integer.toHexString(saved)}", ThemeColors.contrast(light, white) >= 5.7)
            assertTrue("light on grey ${Integer.toHexString(saved)}", ThemeColors.contrast(light, lightGrey) >= 4.5)
            assertTrue("dark ${Integer.toHexString(saved)}", ThemeColors.contrast(dark, black) >= 6.5)
            assertTrue("dark on grey ${Integer.toHexString(saved)}", ThemeColors.contrast(dark, darkGrey) >= 4.5)
        }
    }

    @Test
    fun theVersionColourIsOwnedByItselfAndNotTheAccent() {
        val c = AppConfig(accentColor = 0xFFB71C1C.toInt(), versionColor = 0xFF1565C0.toInt())
        assertEquals(0xFF1565C0.toInt(), c.copy(accentColor = 0).versionColor)
        assertEquals(0xFFB71C1C.toInt(), c.copy(versionColor = 0).accentColor)
        assertEquals(0, c.copy(versionColor = 0).versionColor)
    }

    @Test
    fun everyTextOfTheColourSettingIsTranslated() {
        val tables = Translations.build()
        val texts = listOf("Version colour", "The colour of the RimWorld versions a mod supports. The version of your game is bold.") +
            ThemeColors.VERSION_PRESETS.map { it.name } + "Custom"
        for (english in texts) {
            for (code in Translations.CODES) {
                val text = tables.getValue(code)[english]
                assertTrue("$code is missing: $english", !text.isNullOrBlank())
            }
        }
        // the sentence and its title read differently in every language
        for (code in Translations.CODES) {
            assertNotEquals(code, tables.getValue(code)["Version colour"], tables.getValue(code)["Accent colour"])
        }
    }
}
