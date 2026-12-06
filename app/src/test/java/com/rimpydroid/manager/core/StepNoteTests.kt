package com.rimpydroid.manager.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.rimpydroid.manager.ui.Translations

/** The sentence after an Undo or a Redo names the mod that was changed (it used to say only "Previous load order restored"). */
class StepNoteTests {

    private fun name(id: String) = id.uppercase()

    private fun note(now: List<String>, after: List<String>): StepNote? = HistoryPreviews.describe(now, after, ::name).toStepNote()

    @After
    fun resetLanguage() {
        Msg.translate = { it }
        Msg.rtl = false
    }

    @Test
    fun oneModSwitchedOnIsNamed() {
        val n = note(listOf("a", "b"), listOf("a", "b", "c"))!!
        assertEquals(StepNote.Kind.ENABLED, n.kind)
        assertEquals("C", n.name)
        assertEquals("Undo: C enabled", n.text("Undo"))
        assertEquals("Redo: C enabled", n.text("Redo"))
    }

    @Test
    fun oneModSwitchedOffIsNamed() {
        val n = note(listOf("a", "b", "c"), listOf("a", "c"))!!
        assertEquals(StepNote.Kind.DISABLED, n.kind)
        assertEquals("B", n.name)
        assertEquals("Undo: B disabled", n.text("Undo"))
    }

    @Test
    fun oneModThatOnlyMovedIsNamed() {
        // "e" goes from the second place to the last one; the others keep their order
        val n = note(listOf("a", "e", "b", "c", "d"), listOf("a", "b", "c", "d", "e"))!!
        assertEquals(StepNote.Kind.MOVED, n.kind)
        assertEquals("E", n.name)
        assertEquals("Undo: E moved", n.text("Undo"))
    }

    @Test
    fun severalChangesNameTheFirstSwitchedOnModAndCountTheRest() {
        val n = note(listOf("a", "b", "c"), listOf("a", "x", "y", "z"))!!
        assertEquals(StepNote.Kind.SEVERAL, n.kind)
        // switched on: x, y, z; switched off: b, c  -> five changes, named after the first one switched on
        assertEquals("X", n.name)
        assertEquals(4, n.more)
        assertEquals("Redo: X and 4 more changed", n.text("Redo"))
    }

    @Test
    fun withoutSwitchedOnModsTheFirstSwitchedOffModIsNamed() {
        val n = note(listOf("a", "b", "c"), listOf("c"))!!
        assertEquals(StepNote.Kind.SEVERAL, n.kind)
        assertEquals("A", n.name)
        assertEquals(1, n.more)
    }

    @Test
    fun nothingChangedGivesNoNote() {
        assertNull(note(listOf("a", "b"), listOf("a", "b")))
        assertNull(note(emptyList(), emptyList()))
    }

    @Test
    fun theNameIsWhatTheModIsCalledNotItsId() {
        val d = HistoryPreviews.describe(listOf("x.a"), listOf("x.a", "x.map")) { if (it == "x.map") "Map Preview" else it }
        assertEquals("Undo: Map Preview enabled", d.toStepNote()!!.text("Undo"))
    }

    @Test
    fun aModNotInstalledIsNamedByItsId() {
        val d = HistoryPreviews.describe(listOf("x.a"), listOf("x.a", "gone.mod")) { it }
        assertEquals("Redo: gone.mod enabled", d.toStepNote()!!.text("Redo"))
    }

    @Test
    fun theSentenceFollowsTheLanguageAndKeepsItsPlaceholders() {
        // a language that puts the name first
        Msg.translate = { t -> if (t == "{0}: {1} enabled") "{1} - {0}" else t }
        assertEquals("Map Preview - Annuler", StepNote(StepNote.Kind.ENABLED, "Map Preview", 0).text("Annuler"))
    }

    @Test
    fun inARightToLeftLanguageTheNameIsAnIsland() {
        Msg.rtl = true
        val text = StepNote(StepNote.Kind.DISABLED, "Map Preview", 0).text("Undo")
        assertTrue(text, text.contains("Map Preview"))
        // the name and the action word are wrapped so that they do not mix with the sentence around them
        assertNotNull(Regex("\\p{Cf}Map Preview\\p{Cf}").find(text))
    }

    @Test
    fun aLongListOfChangesIsStillOneShortSentence() {
        val now = (1..3000).map { "m$it" }
        val after = now.drop(10) + (1..500).map { "n$it" }
        val n = note(now, after)!!
        assertEquals(StepNote.Kind.SEVERAL, n.kind)
        assertEquals("N1", n.name)
        assertEquals(509, n.more)
        assertEquals("Undo: N1 and 509 more changed", n.text("Undo"))
    }

    @Test
    fun everySentenceIsTranslatedAndKeepsItsPlaceholders() {
        val tables = Translations.build()
        val sentences = mapOf(
            "{0}: {1} enabled" to setOf("{0}", "{1}"),
            "{0}: {1} disabled" to setOf("{0}", "{1}"),
            "{0}: {1} moved" to setOf("{0}", "{1}"),
            "{0}: {1} and {2} more changed" to setOf("{0}", "{1}", "{2}"),
        )
        for ((english, marks) in sentences) {
            for (code in Translations.CODES) {
                val text = tables.getValue(code)[english]
                assertNotNull("$code is missing: $english", text)
                for (m in marks) assertTrue("$code: $english", text!!.contains(m))
            }
        }
    }
}
