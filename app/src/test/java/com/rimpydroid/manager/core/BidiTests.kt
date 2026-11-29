package com.rimpydroid.manager.core

import com.rimpydroid.manager.ui.Translations
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Arabic and Persian: values inside a sentence are islands, and a sentence that starts with a Latin word is still read from the right. */
class BidiTests {

    private var savedRtl = false
    private var savedTranslate: (String) -> String = { it }

    @Before
    fun remember() {
        savedRtl = Msg.rtl
        savedTranslate = Msg.translate
    }

    @After
    fun restore() {
        Msg.rtl = savedRtl
        Msg.translate = savedTranslate
    }

    private val fsi = Bidi.FSI
    private val pdi = Bidi.PDI

    @Test
    fun anIslandIsMadeOfTheValueBetweenTwoMarks() {
        assertEquals("${fsi}7.5 MB$pdi", Bidi.isolate("7.5 MB"))
        assertEquals("", Bidi.isolate(""))
    }

    @Test
    fun theFirstStrongLetterTellsTheDirection() {
        assertEquals(Bidi.Direction.LTR, Bidi.firstStrong("7.5 MB"))
        assertEquals(Bidi.Direction.LTR, Bidi.firstStrong("Harmony"))
        assertEquals(Bidi.Direction.RTL, Bidi.firstStrong("المودات"))
        assertEquals(Bidi.Direction.RTL, Bidi.firstStrong("{0} مودات"))
        assertEquals(Bidi.Direction.RTL, Bidi.firstStrong("39 مفعّلة"))
        assertNull(Bidi.firstStrong("39"))
        assertNull(Bidi.firstStrong("{0}: {1}"))
    }

    @Test
    fun anIslandIsNotLookedInto() {
        // a Latin name in an island does not decide the direction of the sentence around it
        assertEquals(Bidi.Direction.RTL, Bidi.firstStrong("${fsi}Harmony$pdi مودات"))
        assertNull(Bidi.firstStrong("${fsi}Harmony$pdi"))
        // an island that is closed: what follows it counts again
        assertEquals(Bidi.Direction.LTR, Bidi.firstStrong("${fsi}مرحبا$pdi Harmony"))
    }

    @Test
    fun aTranslationThatStartsWithALatinWordGetsAMark() {
        val text = "Core غير موجود في القائمة المفعّلة."
        val anchored = Bidi.anchorRtl(text)
        assertEquals(Bidi.RLM + text, anchored)
        assertEquals(Bidi.Direction.RTL, Bidi.firstStrong(anchored))
        // done once is done: a second time changes nothing
        assertEquals(anchored, Bidi.anchorRtl(anchored))
    }

    @Test
    fun aTranslationThatStartsWithAValueGetsAMarkToo() {
        // the value can be a Latin name: without the mark the sentence would be read from the left
        assertEquals(Bidi.RLM + "{0} مودات", Bidi.anchorRtl("{0} مودات"))
        assertEquals(Bidi.RLM + "«{0}» مفقود", Bidi.anchorRtl("«{0}» مفقود"))
        // a value after the first Arabic letter is fine
        assertEquals("المشكلات ({0})", Bidi.anchorRtl("المشكلات ({0})"))
        assertTrue(Bidi.startsRtl("المشكلات ({0})"))
        assertFalse(Bidi.startsRtl("{0} مودات"))
        assertFalse(Bidi.startsRtl("Core غير موجود"))
    }

    @Test
    fun otherTextsAreLeftAlone() {
        assertEquals("إعادة الضبط إلى Core وDLC", Bidi.anchorRtl("إعادة الضبط إلى Core وDLC"))
        assertEquals("Core", Bidi.anchorRtl("Core")) // a Latin label with no Arabic in it reads left to right and sits at the right edge
        assertEquals("{0}: {1}", Bidi.anchorRtl("{0}: {1}"))
        assertEquals("«{0}»", Bidi.anchorRtl("«{0}»"))
    }

    @Test
    fun marksCanBeTakenOutAgain() {
        assertEquals("Core غير موجود", Bidi.strip(Bidi.anchorRtl("Core غير موجود")))
        assertEquals("7.5 MB", Bidi.strip(Bidi.isolate("7.5 MB")))
    }

    @Test
    fun valuesAreIslandsOnlyInARightToLeftLanguage() {
        Msg.translate = { it }
        Msg.rtl = false
        assertEquals("Size: 7.5 MB", Msg.t("Size: {0}", "7.5 MB"))
        Msg.rtl = true
        assertEquals("Size: ${fsi}7.5 MB$pdi", Msg.t("Size: {0}", "7.5 MB"))
    }

    @Test
    fun everyValueIsAnIslandAndAValueIsNeverSearchedForPlaceholders() {
        Msg.translate = { it }
        Msg.rtl = true
        assertEquals("${fsi}{1}$pdi / ${fsi}b$pdi", Msg.t("{0} / {1}", "{1}", "b"))
        // a value that was not given stays as it is
        assertEquals("${fsi}a$pdi / {1}", Msg.t("{0} / {1}", "a"))
        // a text with no values has nothing to isolate
        assertEquals("Nothing", Msg.t("Nothing"))
    }

    @Test
    fun theSizeOfAModInAnArabicSentenceKeepsItsOrder() {
        Msg.translate = { en -> if (en == "Size: {0}") "الحجم: {0}" else en }
        Msg.rtl = true
        val line = Msg.t("Size: {0}", FileUtil.humanSize(7_864_320L))
        assertEquals("الحجم: ${fsi}7.5 MB$pdi", line)
        // the sentence is read from the right, and the size is one island that is read from the left
        assertEquals(Bidi.Direction.RTL, Bidi.firstStrong(line))
    }

    @Test
    fun namesAreJoinedWithTheLanguagesCommaAndEachNameIsAnIsland() {
        Msg.translate = { en -> if (en == "{0}, {1}") "{0}، {1}" else en }
        Msg.rtl = true
        assertEquals("${fsi}a$pdi، ${fsi}b$pdi، ${fsi}c$pdi", Msg.join(listOf("a", "b", "c")))
        Msg.rtl = false
        assertEquals("a، b، c", Msg.join(listOf("a", "b", "c")))
        assertEquals("", Msg.join(emptyList()))
        assertEquals("a", Msg.join(listOf("a")))
    }

    @Test
    fun aListOfNamesIsNotWrappedTwice() {
        Msg.translate = { it }
        Msg.rtl = true
        // a quoted name is an island once; the joined list and its "and 2 more" are not islands again
        assertEquals("\"${fsi}a$pdi\", \"${fsi}b$pdi\"", NameList(listOf("a", "b")).toString())
        assertEquals("\"${fsi}a$pdi\" and ${fsi}2$pdi more", NameList(listOf("a"), 2).toString())
        assertEquals("${fsi}a$pdi, ${fsi}b$pdi", NameList(listOf("a", "b"), quote = false).toString())
        // and the list as a value of a sentence stays as it is
        assertEquals("Needs \"${fsi}a$pdi\"", Msg.t("Needs {0}", NameList(listOf("a"))))
        Msg.rtl = false
        assertEquals("\"a\", \"b\" and 3 more", NameList(listOf("a", "b"), 3).toString())
    }

    @Test
    fun englishJoinsWithACommaAsBefore() {
        Msg.translate = { it }
        Msg.rtl = false
        assertEquals("a, b, c", Msg.join(listOf("a", "b", "c")))
    }

    @Test
    fun noArabicOrPersianTextStartsWithALatinLetterOrAValueOnceAnchored() {
        val rows = Translations.allRows().map { it.split(" | ") }
        for ((index, code) in listOf(0 to "ar", 1 to "fa")) {
            for (row in rows) {
                val text = row.getOrNull(index + 1)?.trim().orEmpty()
                if (text.isEmpty() || !Bidi.hasRtl(text)) continue
                val anchored = Bidi.anchorRtl(text)
                assertTrue("$code: ${row[0]}", Bidi.startsRtl(anchored))
            }
        }
    }

    @Test
    fun theTranslationsOfTheTwoRightToLeftLanguagesHaveRightToLeftLettersInThem() {
        // guards the anchoring test above: it must have something to check
        val rows = Translations.allRows().map { it.split(" | ") }
        val arabic = rows.count { Bidi.hasRtl(it.getOrNull(1).orEmpty()) }
        val persian = rows.count { Bidi.hasRtl(it.getOrNull(2).orEmpty()) }
        assertTrue(arabic > 500)
        assertTrue(persian > 500)
    }
}
