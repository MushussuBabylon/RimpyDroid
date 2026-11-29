package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** "Required by", and which enabled mods lose something they need when mods are disabled or deleted. Pure JVM. */
class RequiredByTests {

    private fun mod(id: String, vararg needs: ModDependency, name: String = id): ModEntry = ModEntry(
        dir = File("/fake/$id"),
        meta = ModMeta(
            name = name, authors = "", packageId = id, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = needs.toList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = ModSource.LOCAL, workshopId = null, installedManifest = null, lastModified = 1000L, previewFile = null,
    )

    private fun dep(id: String, vararg alt: String) = ModDependency(id, null, null, null, alt.toList())

    private val harmony = mod("brrainz.harmony")
    private val a = mod("x.a", dep("brrainz.harmony"))
    private val b = mod("x.b", dep("x.a"))
    private val c = mod("x.c", dep("brrainz.harmony"), name = "C")
    private val lone = mod("x.lone")
    private val all = listOf(harmony, a, b, c, lone)

    @Test
    fun dependentsAreListedEnabledFirst() {
        val d = RequiredBy.dependentsOf("brrainz.harmony", all, listOf("brrainz.harmony", "x.c"))
        assertEquals(listOf("x.c", "x.a"), d.map { it.mod.id })
        assertEquals(listOf(true, false), d.map { it.active })
        assertTrue(RequiredBy.dependentsOf("x.lone", all, emptyList()).isEmpty())
        assertTrue(RequiredBy.dependentsOf("", all, emptyList()).isEmpty())
    }

    @Test
    fun alternativesCountAsWell() {
        val needsEither = mod("x.e", dep("x.one", "x.two"))
        val d = RequiredBy.dependentsOf("x.two", listOf(needsEither, mod("x.two")), emptyList())
        assertEquals(listOf("x.e"), d.map { it.mod.id })
    }

    @Test
    fun disablingBreaksWhatNeedsItAndWhatNeedsThose() {
        val active = listOf("brrainz.harmony", "x.a", "x.b", "x.c", "x.lone")
        val broken = RequiredBy.brokenBy(listOf("brrainz.harmony"), all.filter { it.id != "brrainz.harmony" }, active)
        // x.a and x.c need it directly, x.b needs x.a
        assertEquals(listOf("x.a", "x.b", "x.c"), broken.map { it.id })
    }

    @Test
    fun aModWithAnotherWayToMeetItsNeedIsNotBroken() {
        val flexible = mod("x.f", dep("x.one", "x.two"))
        val mods = listOf(flexible, mod("x.one"), mod("x.two"))
        val active = listOf("x.one", "x.two", "x.f")
        assertTrue(RequiredBy.brokenBy(listOf("x.one"), mods, active).isEmpty())
        assertEquals(listOf("x.f"), RequiredBy.brokenBy(listOf("x.one", "x.two"), mods, active).map { it.id })
    }

    @Test
    fun whatWasNotMetBeforeIsNotThisChangesDoing() {
        // x.a needs harmony, but harmony was not enabled to begin with
        val broken = RequiredBy.brokenBy(listOf("x.lone"), all, listOf("x.a", "x.lone"))
        assertTrue(broken.isEmpty())
    }

    @Test
    fun theGameItselfIsNeverMissed() {
        val needsCore = mod("x.core", dep("ludeon.rimworld"))
        val broken = RequiredBy.brokenBy(listOf("ludeon.rimworld"), listOf(needsCore), listOf("ludeon.rimworld", "x.core"))
        assertTrue(broken.isEmpty())
    }

    @Test
    fun aLoopOfNeedsDoesNotHangAndTheRemovedModsAreNotInTheAnswer() {
        val p = mod("x.p", dep("x.q"))
        val q = mod("x.q", dep("x.p"))
        val broken = RequiredBy.brokenBy(listOf("x.q"), listOf(p), listOf("x.p", "x.q"))
        assertEquals(listOf("x.p"), broken.map { it.id })
        assertTrue(RequiredBy.brokenBy(emptyList(), listOf(p, q), listOf("x.p", "x.q")).isEmpty())
    }
}
