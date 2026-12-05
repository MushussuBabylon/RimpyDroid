package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import com.rimpydroid.manager.ui.Translations
import java.io.File
import java.util.regex.Pattern
import kotlin.random.Random

/**
 * The ready patterns of the "Regex" button: the person chooses "starts with", "ends with", "exact match" or "any word" and
 * types plain words; the pattern is made by [RegexPreset]. Pure JVM.
 */
class RegexPresetTests {

    private fun mod(id: String, name: String, authors: String = "", folder: String = id): ModEntry = ModEntry(
        dir = File("/fake/$folder"),
        meta = ModMeta(
            name = name, authors = authors, packageId = id, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = emptyList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = ModSource.LOCAL,
        workshopId = null, installedManifest = null, lastModified = 1000L, previewFile = null,
    )

    private fun row(m: ModEntry) = ModRow(
        id = m.id, key = m.key, mod = m, active = true, position = 1, severity = null, issueCount = 0,
        update = null, duplicate = false, canToggle = true,
        searchText = (m.name + " " + m.meta.authors + " " + m.id + " " + m.dir.name).lowercase(),
    )

    private val rows = listOf(
        row(mod("fish.better", "Better Vanilla Fishing", "Alice Smith", "1111111111")),
        row(mod("rocket.man", "Rocketman", "Bob Jones", "Rocketman_2222222222")),
        row(mod("vanilla.expanded", "Vanilla Expanded", "Oskar Potocki", "3333333333")),
        row(mod("a.b", "Axb Tools", "Carol", "4444444444")),
        row(mod("u.mod", "Éclair Mod", "Zoë", "5555555555")),
        row(mod("ar.mod", "مود الصيد", "مؤلف", "6666666666")),
    )

    private fun find(preset: RegexPreset, text: String): List<String> {
        val result = ModSearch.filter(rows, ModSearch.compile(text, true, preset))
        assertNull("no problem expected for '$text' in $preset", result.problem)
        return result.rows.map { it.name }
    }

    // ---- what each ready pattern finds ----------------------------------------------------------------

    @Test
    fun startsWithFindsWhatBeginsWithTheText() {
        // "Better Vanilla Fishing" has the word inside, not at the start
        assertEquals(listOf("Vanilla Expanded"), find(RegexPreset.STARTS_WITH, "vanilla"))
        // it looks at the folder too, like the normal search
        assertEquals(listOf("Better Vanilla Fishing"), find(RegexPreset.STARTS_WITH, "1111"))
    }

    @Test
    fun endsWithFindsWhatEndsWithTheText() {
        assertEquals(listOf("Better Vanilla Fishing"), find(RegexPreset.ENDS_WITH, "fishing"))
        assertEquals(listOf("Rocketman"), find(RegexPreset.ENDS_WITH, "2222222222"))
        assertEquals(emptyList<String>(), find(RegexPreset.ENDS_WITH, "vanilla"))
    }

    @Test
    fun exactMatchFindsOnlyTheWholeText() {
        assertEquals(listOf("Rocketman"), find(RegexPreset.EXACT, "Rocketman"))
        assertEquals(listOf("Rocketman"), find(RegexPreset.EXACT, "rocket.man"))
        assertEquals(emptyList<String>(), find(RegexPreset.EXACT, "rocket"))
    }

    @Test
    fun anyWordFindsWhatHasOneOfTheWords() {
        assertEquals(listOf("Better Vanilla Fishing", "Axb Tools"), find(RegexPreset.ANY_WORD, "alice carol"))
        // blanks around and between the words do not matter
        assertEquals(listOf("Better Vanilla Fishing", "Axb Tools"), find(RegexPreset.ANY_WORD, "  alice   carol  "))
        // one word finds what the normal search finds for it
        assertEquals(listOf("Better Vanilla Fishing", "Vanilla Expanded"), find(RegexPreset.ANY_WORD, "vanilla"))
    }

    @Test
    fun capitalsAndOtherAlphabetsDoNotMatter() {
        assertEquals(listOf("Vanilla Expanded"), find(RegexPreset.STARTS_WITH, "VANILLA"))
        assertEquals(listOf("Éclair Mod"), find(RegexPreset.STARTS_WITH, "éclair"))
        assertEquals(listOf("مود الصيد"), find(RegexPreset.STARTS_WITH, "مود"))
    }

    // ---- the typed text is plain text -----------------------------------------------------------------

    @Test
    fun aDotIsADotInEveryReadyPattern() {
        // in a regular expression the dot is "any character": "r.cketman" would find "Rocketman"
        assertEquals(emptyList<String>(), find(RegexPreset.STARTS_WITH, "r.cketman"))
        assertEquals(emptyList<String>(), find(RegexPreset.EXACT, "r.cketman"))
        assertEquals(emptyList<String>(), find(RegexPreset.ANY_WORD, "r.cketman"))
        // only the custom one reads it as a pattern
        assertEquals(listOf("Rocketman"), find(RegexPreset.CUSTOM, "^r.cketman"))
    }

    @Test
    fun textThatWouldBeAnInvalidPatternIsFineInTheReadyPatterns() {
        for (p in RegexPreset.values()) {
            val problem = ModSearch.compile("(unclosed [bracket", true, p).problem
            if (p == RegexPreset.CUSTOM) assertEquals(SearchProblem.INVALID, problem) else assertNull("$p", problem)
        }
    }

    @Test
    fun textThatWouldBeARiskyPatternIsFineInTheReadyPatterns() {
        for (p in RegexPreset.values()) {
            val s = ModSearch.compile("(a+)+ (x|y*)*", true, p)
            if (p == RegexPreset.CUSTOM) assertNotNull("$p", s.problem) else assertNull("$p", s.problem)
        }
        // and it runs at once on the list
        val t = System.nanoTime()
        ModSearch.filter(rows, ModSearch.compile("(a+)+ (x|y*)*", true, RegexPreset.ANY_WORD))
        assertTrue(System.nanoTime() - t < 1_000_000_000L)
    }

    @Test
    fun theLongestTextStillMakesAUsablePattern() {
        // 200 characters that are all special: the pattern is twice as long, and still fine
        val text = ".".repeat(ModSearch.MAX_PATTERN_LENGTH)
        for (p in RegexPreset.values()) {
            if (p == RegexPreset.CUSTOM) continue
            assertNull("$p", ModSearch.compile(text, true, p).problem)
        }
        assertEquals(SearchProblem.TOO_LONG, ModSearch.compile(text + ".", true, RegexPreset.STARTS_WITH).problem)
    }

    @Test
    fun escapeMakesAnyTextMatchItselfAndNothingElse() {
        val random = Random(7)
        val alphabet = "abAB .[](){}*+?^$|\\éا-_/1"
        repeat(2000) {
            val s = String(CharArray(random.nextInt(0, 30)) { alphabet[random.nextInt(alphabet.length)] })
            assertTrue("'$s'", Pattern.compile(RegexPreset.escape(s)).matcher(s).matches())
            // the exact-match pattern of a text matches that text (without the blanks around it) as a whole
            RegexPreset.EXACT.pattern(s)?.let { assertTrue("'$s'", Pattern.compile(it).matcher(s.trim()).matches()) }
        }
        assertEquals("a\\.b\\*c", RegexPreset.escape("a.b*c"))
        assertEquals("plain text 123", RegexPreset.escape("plain text 123"))
    }

    // ---- the patterns themselves ----------------------------------------------------------------------

    @Test
    fun patternsAreWhatTheChipsSay() {
        assertEquals("^better", RegexPreset.STARTS_WITH.pattern("better"))
        assertEquals("better$", RegexPreset.ENDS_WITH.pattern("better"))
        assertEquals("^better$", RegexPreset.EXACT.pattern("better"))
        assertEquals("better|pawn", RegexPreset.ANY_WORD.pattern("better pawn"))
        assertEquals("^better", RegexPreset.CUSTOM.pattern("^better"))
        // blanks around the text are not searched for; the ones inside are
        assertEquals("^better pawn", RegexPreset.STARTS_WITH.pattern("  better pawn "))
    }

    @Test
    fun nothingTypedMeansNothingToSearchFor() {
        for (p in RegexPreset.values()) {
            assertNull("$p", p.pattern(""))
            assertNull("$p", p.pattern("   "))
            val s = ModSearch.compile("  ", true, p)
            assertFalse("$p", s.narrows)
            assertEquals(rows.size, ModSearch.filter(rows, s).rows.size)
        }
    }

    // ---- compile and its cache ------------------------------------------------------------------------

    @Test
    fun theCustomPatternIsWhatTheRegexModeHasAlwaysDone() {
        // asking without a preset is asking for the custom one
        assertSame(ModSearch.compile("^better|fishing$", true), ModSearch.compile("^better|fishing$", true, RegexPreset.CUSTOM))
        assertEquals(listOf("Better Vanilla Fishing"), ModSearch.filter(rows, ModSearch.compile("^better|fishing$", true)).rows.map { it.name })
    }

    @Test
    fun thePresetIsPartOfWhatTheCacheRemembers() {
        val a = ModSearch.compile("fishing", true, RegexPreset.ENDS_WITH)
        assertSame(a, ModSearch.compile("fishing", true, RegexPreset.ENDS_WITH))
        assertNotSame(a, ModSearch.compile("fishing", true, RegexPreset.STARTS_WITH))
        // the answer of one preset is never given for another
        assertEquals(listOf("Better Vanilla Fishing"), ModSearch.filter(rows, a).rows.map { it.name })
        assertEquals(emptyList<String>(), ModSearch.filter(rows, ModSearch.compile("fishing", true, RegexPreset.STARTS_WITH)).rows.map { it.name })
    }

    @Test
    fun theNormalSearchDoesNotLookAtThePreset() {
        assertSame(ModSearch.compile("vanilla", false), ModSearch.compile("vanilla", false, RegexPreset.ENDS_WITH))
        assertEquals(
            listOf("Better Vanilla Fishing", "Vanilla Expanded"),
            ModSearch.filter(rows, ModSearch.compile("vanilla", false, RegexPreset.EXACT)).rows.map { it.name },
        )
    }

    // ---- the list of presets, and what is kept ---------------------------------------------------------

    @Test
    fun theChosenPresetIsKeptByItsNameAndAnUnknownNameGivesTheDefault() {
        for (p in RegexPreset.values()) assertEquals(p, RegexPreset.parse(p.name))
        assertEquals(RegexPreset.DEFAULT, RegexPreset.parse(null))
        assertEquals(RegexPreset.DEFAULT, RegexPreset.parse(""))
        assertEquals(RegexPreset.DEFAULT, RegexPreset.parse("FROM_A_NEWER_VERSION"))
        // the first one that is offered is "starts with", the "^" of the old button
        assertEquals(RegexPreset.STARTS_WITH, RegexPreset.DEFAULT)
        assertEquals(RegexPreset.DEFAULT, AppConfig().regexPreset)
    }

    @Test
    fun everyPresetHasItsSignAndItsWords() {
        val values = RegexPreset.values()
        assertEquals(values.size, values.map { it.symbol }.toSet().size)
        assertEquals(values.size, values.map { it.label }.toSet().size)
        assertEquals("^", RegexPreset.STARTS_WITH.symbol)
        for (p in values) {
            for (t in listOf(p.symbol, p.label, p.hint, p.placeholder)) assertTrue("$p", t.isNotBlank())
            // the texts are rows of the translation table: no placeholder, and no " | " (that is the column separator)
            for (t in listOf(p.label, p.hint, p.placeholder)) {
                assertFalse("$p: $t", t.contains("{0}"))
                assertFalse("$p: $t", t.contains(" | "))
            }
        }
    }

    @Test
    fun everyTextOfThePresetsIsTranslatedInEveryLanguage() {
        val tables = Translations.build()
        for (p in RegexPreset.values()) {
            for (t in listOf(p.label, p.hint, p.placeholder)) {
                for (code in Translations.CODES) {
                    assertTrue("$code is missing: $t", tables.getValue(code).containsKey(t))
                }
            }
        }
    }
}
