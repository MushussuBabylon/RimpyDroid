package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The supported RimWorld versions shown under a mod in the Mods list. */
class SupportedVersionsTests {

    @Test
    fun noVersionsMeansNoLine() {
        assertEquals("", SupportedVersions.text(emptyList()))
        assertEquals("", SupportedVersions.text(listOf("", "  ")))
        assertTrue(SupportedVersions.clean(emptyList()).isEmpty())
    }

    @Test
    fun allVersionsAreListedOldestFirst() {
        assertEquals("1.3, 1.4, 1.5, 1.6", SupportedVersions.text(listOf("1.6", "1.3", "1.5", "1.4")))
    }

    @Test
    fun versionsAreSortedByNumberNotByText() {
        // as text "1.10" comes before "1.9"
        assertEquals(listOf("1.2", "1.9", "1.10", "2.0"), SupportedVersions.clean(listOf("2.0", "1.10", "1.9", "1.2")))
    }

    @Test
    fun repeatsAndDifferentSpellingsOfOneVersionAreShownOnce() {
        assertEquals(listOf("1.5", "1.6"), SupportedVersions.clean(listOf("1.6", "v1.6.4630", "1.5", "1.6 ", "V1.5")))
    }

    @Test
    fun aTextThatIsNotAVersionIsKeptAfterTheVersions() {
        assertEquals(listOf("1.5", "1.6", "latest"), SupportedVersions.clean(listOf("latest", "1.6", "1.5")))
    }

    @Test
    fun aVeryLongOddTextIsShortenedNotDropped() {
        val long = "x".repeat(200)
        val out = SupportedVersions.clean(listOf(long, "1.6"))
        assertEquals(2, out.size)
        assertEquals("1.6", out[0])
        assertTrue(out[1].length <= 24)
        assertTrue(out[1].endsWith("…"))
    }

    @Test
    fun aLongListIsCutOnlyByTheLimitAndSaysHowManyAreLeftOut() {
        val many = (0..99).map { "1.$it" }
        val t = SupportedVersions.text(many, limit = 30)
        assertTrue(t.startsWith("1.0, 1.1, 1.2"))
        assertTrue(t.endsWith(" +70"))
        assertEquals(30, t.removeSuffix(" +70").split(", ").size)
        // with room enough nothing is cut
        assertEquals(100, SupportedVersions.text(many, limit = Int.MAX_VALUE).split(", ").size)
        // a list that just fits has no "+N"
        assertFalse(SupportedVersions.text(many.take(30), limit = 30).contains("+"))
    }

    @Test
    fun realisticListsAreNeverCut() {
        val all = listOf("1.0", "1.1", "1.2", "1.3", "1.4", "1.5", "1.6")
        assertEquals(all.joinToString(", "), SupportedVersions.text(all))
    }

    @Test
    fun theInputIsNotChanged() {
        val raw = listOf("1.6", "1.4", "1.6")
        val copy = raw.toList()
        SupportedVersions.clean(raw)
        SupportedVersions.text(raw)
        assertEquals(copy, raw)
    }

    @Test
    fun theModsOwnVersionIsNeverPartOfTheLine() {
        val xml = """
            <ModMetaData>
              <name>Some Mod</name>
              <packageId>a.b</packageId>
              <modVersion>2.7.1</modVersion>
              <supportedVersions><li>1.6</li><li>1.5</li><li>1.4</li></supportedVersions>
            </ModMetaData>
        """.trimIndent()
        val meta = AboutParser.parseText(xml, GameVersion(1, 6))
        assertEquals("2.7.1", meta.modVersion)
        val line = SupportedVersions.text(meta.supportedVersions)
        assertEquals("1.4, 1.5, 1.6", line)
        assertFalse(line.contains("2.7"))
    }

    @Test
    fun aModWithoutVersionsHasNoLineAndKeepsItsCompatibilityData() {
        val xml = "<ModMetaData><name>N</name><packageId>a.b</packageId></ModMetaData>"
        val meta = AboutParser.parseText(xml, GameVersion(1, 6))
        assertTrue(meta.supportedVersions.isEmpty())
        assertEquals("", SupportedVersions.text(meta.supportedVersions))
    }

    @Test
    fun theLineInARightToLeftLanguageKeepsTheVersionsInOneIsland() {
        val saved = Msg.rtl
        try {
            Msg.rtl = true
            val out = Msg.fill("For RimWorld {0}", listOf("1.4, 1.5, 1.6"))
            assertEquals("For RimWorld ${Bidi.FSI}1.4, 1.5, 1.6${Bidi.PDI}", out)
        } finally {
            Msg.rtl = saved
        }
    }

    // ---- the colours: which version is the one of the installed game -------------------------------------------

    private val game16 = GameVersion(1, 6, 4630)

    @Test
    fun theVersionOfTheInstalledGameIsMarked() {
        val l = SupportedVersions.list(listOf("1.4", "1.5", "1.6"), game16)
        assertEquals(listOf("1.4", "1.5", "1.6"), l.parts.map { it.text })
        assertEquals(listOf(false, false, true), l.parts.map { it.isGame })
        assertEquals(0, l.hidden)
    }

    @Test
    fun withoutAGameNothingIsMarked() {
        val l = SupportedVersions.list(listOf("1.5", "1.6"), null)
        assertTrue(l.parts.none { it.isGame })
    }

    @Test
    fun aModThatDoesNotNameTheGameMarksNothing() {
        val l = SupportedVersions.list(listOf("1.3", "1.4"), game16)
        assertTrue(l.parts.none { it.isGame })
    }

    @Test
    fun theLongFormOfAVersionStillMatchesTheGame() {
        // "v1.6.4630" and "1.6" are one version, and it is the game's
        val l = SupportedVersions.list(listOf("v1.5", "v1.6.4630"), game16)
        assertEquals(listOf("1.5", "1.6"), l.parts.map { it.text })
        assertEquals(listOf(false, true), l.parts.map { it.isGame })
    }

    @Test
    fun aTextThatIsNotAVersionIsKeptAndNeverMatches() {
        val l = SupportedVersions.list(listOf("1.6", "latest"), game16)
        assertEquals(listOf("1.6", "latest"), l.parts.map { it.text })
        assertEquals(listOf(true, false), l.parts.map { it.isGame })
    }

    @Test
    fun theColouredListSaysTheSameAsThePlainText() {
        val raw = listOf("1.6", "1.3", "v1.5.4000", "", "odd", "1.4")
        for (limit in listOf(0, 1, 2, 3, 30)) {
            for (game in listOf(null, game16, GameVersion(1, 3))) {
                assertEquals("limit $limit", SupportedVersions.text(raw, limit), SupportedVersions.list(raw, game, limit).plain())
            }
        }
    }

    @Test
    fun aLongListEndsInTheNumberOfTheOnesLeftOut() {
        val raw = (1..40).map { "1.$it" }
        val l = SupportedVersions.list(raw, game16, limit = 30)
        assertEquals(30, l.parts.size)
        assertEquals(10, l.hidden)
        assertTrue(l.plain().endsWith(" +10"))
        // the game's version is one of the ones that are written out
        assertTrue(l.parts.any { it.isGame })
    }

    @Test
    fun noVersionsGiveAnEmptyList() {
        val l = SupportedVersions.list(emptyList(), game16)
        assertTrue(l.isEmpty)
        assertEquals("", l.plain())
    }

    @Test
    fun aHugeHostileListIsCutAndStillQuick() {
        val raw = (1..50_000).map { "1.$it" } + (1..1_000).map { "x".repeat(300) + it }
        val t = System.nanoTime()
        val l = SupportedVersions.list(raw, game16)
        val ms = (System.nanoTime() - t) / 1_000_000
        assertEquals(SupportedVersions.DEFAULT_LIMIT, l.parts.size)
        assertTrue(l.hidden > 0)
        assertTrue("took $ms ms", ms < 5_000)
    }
}
