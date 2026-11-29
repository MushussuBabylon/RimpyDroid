package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Held-back updates and Steam's change notes. Pure JVM. */
class HeldModsTests {

    private fun mod(id: String, workshopId: Long?): ModEntry = ModEntry(
        dir = File("/fake/$id"),
        meta = ModMeta(
            name = id, authors = "", packageId = id, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = emptyList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = ModSource.LOCAL, workshopId = workshopId, installedManifest = "1", lastModified = 1000L, previewFile = null,
    )

    private fun item(id: Long) = WorkshopItem(
        id = id, title = "t$id", description = "", previewUrl = null, fileSize = 10L, timeUpdated = 5L, timeCreated = 1L,
        manifest = "2", consumerAppId = 294100L, fileType = 0, subscriptions = 1L, tags = emptyList(),
        children = emptyList(), result = 1, visibility = 0, banned = false,
    )

    private val a = mod("x.a", 111L)
    private val b = mod("x.b", 222L)
    private val updates = mapOf(
        a.key to UpdateInfo(UpdateState.UPDATE_AVAILABLE, item(111L)),
        b.key to UpdateInfo(UpdateState.UPDATE_AVAILABLE, item(222L)),
    )

    @Test
    fun aHeldModIsLeftOutOfTheUpdatesAndTheNotice() {
        val held = setOf(111L)
        val s = ModelOps.summarize(updates, held)
        assertEquals(1, s.available)
        assertEquals(1, s.held)
        assertEquals(2, ModelOps.summarize(updates).available)

        val plans = ModelOps.updatePlans(listOf(a, b), updates, File("/fake"), includeUntracked = false, held = held)
        assertEquals(listOf(222L), plans.map { it.workshopId })
        assertEquals(2, ModelOps.updatePlans(listOf(a, b), updates, File("/fake"), includeUntracked = false).size)

        val pending = UpdateNotice.pending(listOf(a, b), updates, held)
        assertEquals(listOf(222L), pending.map { it.workshopId })
    }

    @Test
    fun theRowKnowsItIsHeld() {
        val rows = ModelOps.buildRows(listOf(a, b), listOf("x.a"), emptyList(), updates, setOf(111L))
        val all = rows.active + rows.inactive
        assertTrue(all.first { it.id == "x.a" }.held)
        assertFalse(all.first { it.id == "x.b" }.held)
    }

    @Test
    fun heldModsSurviveTheFile() {
        val dir = Files.createTempDirectory("rimpydroid-held").toFile()
        val store = HeldStore(File(dir, "held.json"))
        assertTrue(store.load().isEmpty())
        val held = linkedMapOf(111L to HeldMod(111L, "Mod \"A\" ü", 1234L), 222L to HeldMod(222L, "", 0L))
        store.save(held)
        assertEquals(held, store.load())
    }

    @Test
    fun aBrokenHeldFileGivesNothingHeld() {
        val dir = Files.createTempDirectory("rimpydroid-held").toFile()
        val f = File(dir, "held.json")
        f.writeText("garbage")
        assertTrue(HeldStore(f).load().isEmpty())
        f.writeText("""{"held":[{"id":"0"},{"name":"x"},"junk",{"id":"333","name":"ok","since":7}]}""")
        assertEquals(mapOf(333L to HeldMod(333L, "ok", 7L)), HeldStore(f).load())
    }

    @Test
    fun changeNotesAreReadFromTheHeadlines() {
        val html = """
            <div class="changelog headline">Update Oct 5</div>
            <p>Fixed a bug.<br>Added <b>stuff</b> &amp; things.</p>
            <div class="changelog headline">Update Sep 1</div>
            <p>First version.</p>
        """.trimIndent()
        val notes = ChangeNotes.parse(html)
        assertEquals(2, notes.size)
        assertEquals("Update Oct 5", notes[0].title)
        assertTrue(notes[0].text.contains("Fixed a bug."))
        assertTrue(notes[0].text.contains("Added stuff & things."))
        assertEquals("Update Sep 1", notes[1].title)
        assertEquals("First version.", notes[1].text)
        assertEquals(1, ChangeNotes.parse(html, max = 1).size)
    }

    @Test
    fun aPageWithoutNotesGivesNothing() {
        assertTrue(ChangeNotes.parse(null).isEmpty())
        assertTrue(ChangeNotes.parse("").isEmpty())
        assertTrue(ChangeNotes.parse("<html><body>No notes</body></html>").isEmpty())
        assertEquals("https://steamcommunity.com/sharedfiles/filedetails/changelog/42", ChangeNotes.url(42))
    }

    @Test
    fun aHugeNoteIsCut() {
        val html = """<div class="changelog headline">Big</div><p>${"word ".repeat(5000)}</p>"""
        val n = ChangeNotes.parse(html)
        assertEquals(1, n.size)
        assertTrue(n[0].text.length <= 2000)
    }
}
