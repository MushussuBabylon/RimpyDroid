package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The search field of the Mods tab: the normal search and the regular expression mode. Pure JVM. */
class ModSearchTests {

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

    // the search text of a row is made the way ModelOps makes it
    private fun row(m: ModEntry) = ModRow(
        id = m.id, key = m.key, mod = m, active = true, position = 1, severity = null, issueCount = 0,
        update = null, duplicate = false, canToggle = true,
        searchText = (m.name + " " + m.meta.authors + " " + m.id + " " + m.dir.name).lowercase(),
    )

    private fun missing(id: String) = ModRow(
        id = id, key = "missing:$id", mod = null, active = true, position = 1, severity = null, issueCount = 0,
        update = null, duplicate = false, canToggle = false,
        searchText = (id + " " + (ModelOps.officialName(id) ?: "")).lowercase(),
    )

    private val rows = listOf(
        row(mod("fish.better", "Better Vanilla Fishing", "Alice Smith", "1111111111")),
        row(mod("rocket.man", "Rocketman", "Bob Jones", "Rocketman_2222222222")),
        row(mod("vanilla.expanded", "Vanilla Expanded", "Oskar Potocki", "3333333333")),
        row(mod("a.b", "Axb Tools", "Carol", "4444444444")),
        row(mod("u.mod", "Éclair Mod", "Zoë", "5555555555")),
        row(mod("ar.mod", "مود الصيد", "مؤلف", "6666666666")),
    )

    private fun names(result: SearchResult) = result.rows.map { it.name }

    private fun normal(q: String) = ModSearch.filter(rows, ModSearch.compile(q, false))
    private fun regex(q: String) = ModSearch.filter(rows, ModSearch.compile(q, true))

    // ---- normal search ----------------------------------------------------------------------------------

    @Test
    fun normalSearchGivesWhatTheOldFilterGave() {
        for (q in listOf("", "  ", "vanilla", "VANILLA", "vanilla fishing", "  fishing   better ", "alice", "2222", "rocketman_", "zzz", "é", "مود")) {
            assertEquals("query '$q'", ModelOps.filter(rows, q).map { it.key }, normal(q).rows.map { it.key })
            assertNull(normal(q).error)
        }
    }

    @Test
    fun normalSearchTakesRegexCharactersAsPlainText() {
        // "k.t" is "k", a dot and "t" here; as a pattern it is "k, anything, t", which is inside "Rocketman"
        assertTrue(names(normal("k.t")).isEmpty())
        assertEquals(listOf("Rocketman"), names(regex("k.t")))
        // characters that would break a pattern are only characters: nothing has them, and nothing is an error
        for (q in listOf("(", "[abc", "*", "+", "\\", "a{2,1}", "?", "(?<n")) {
            val r = normal(q)
            assertNull("query '$q'", r.error)
            assertTrue("query '$q'", r.rows.isEmpty())
        }
        // and they do find what has them
        val tricky = listOf(row(mod("t.t", "Mod (beta) [1.0] *special*")))
        for (q in listOf("(beta)", "[1.0]", "*special*")) {
            assertEquals(1, ModSearch.filter(tricky, ModSearch.compile(q, false)).rows.size)
        }
    }

    @Test
    fun anEmptySearchDoesNotNarrowInEitherMode() {
        for (mode in listOf(false, true)) {
            val r = ModSearch.filter(rows, ModSearch.compile("", mode))
            assertEquals(rows.size, r.rows.size)
            assertNull(r.error)
            assertFalse(ModSearch.compile("", mode).narrows)
        }
    }

    // ---- regular expression mode --------------------------------------------------------------------------

    @Test
    fun aPatternCanMeanStartsWithAndEndsWith() {
        assertEquals(listOf("Better Vanilla Fishing"), names(regex("^better")))
        assertEquals(listOf("Better Vanilla Fishing"), names(regex("fishing$")))
        // "vanilla" is inside two names but starts only one
        assertEquals(listOf("Better Vanilla Fishing", "Vanilla Expanded"), names(regex("vanilla")))
        assertEquals(listOf("Vanilla Expanded"), names(regex("^vanilla")))
    }

    @Test
    fun aPatternIgnoresCapitalsAndKeepsUnicodeLetters() {
        assertEquals(listOf("Better Vanilla Fishing"), names(regex("^BETTER")))
        assertEquals(listOf("Éclair Mod"), names(regex("^éCLAIR")))
        assertEquals(listOf("Éclair Mod"), names(regex("zoË")))
        assertEquals(listOf("مود الصيد"), names(regex("^مود")))
    }

    @Test
    fun aPatternCanUseAlternationClassesAndRepeats() {
        assertEquals(listOf("Rocketman", "Vanilla Expanded"), names(regex("rocket|expanded")))
        assertEquals(listOf("Better Vanilla Fishing", "Rocketman", "Vanilla Expanded", "Axb Tools", "Éclair Mod", "مود الصيد"), names(regex(".*")))
        assertEquals(listOf("Axb Tools"), names(regex("^a.b ")))
        // every package id here is "word.word"
        assertEquals(rows.map { it.name }, names(regex("^[a-z]+\\.[a-z]+$")))
        // a class and a count: exactly ten digits, which only the folders named by the id have
        assertEquals(listOf("Better Vanilla Fishing", "Vanilla Expanded", "Axb Tools", "Éclair Mod", "مود الصيد"), names(regex("^\\d{10}$")))
    }

    @Test
    fun aPatternLooksInTheNameTheAuthorsThePackageIdAndTheFolder() {
        assertEquals(listOf("Better Vanilla Fishing"), names(regex("^alice")))       // authors
        assertEquals(listOf("Rocketman"), names(regex("^rocket\\.man$")))             // package id
        assertEquals(listOf("Rocketman"), names(regex("^rocketman_\\d+$")))           // folder
        assertEquals(listOf("Vanilla Expanded"), names(regex("^3333333333$")))        // folder named by the id
    }

    @Test
    fun aPatternIsTriedOnEachTextOnItsOwnNotOnThemJoined() {
        // the name is "Rocketman" and the authors "Bob Jones": no text is "rocketman bob"
        assertTrue(regex("rocketman bob").rows.isEmpty())
        // a normal search joins them: all its words are found among the texts
        assertEquals(listOf("Rocketman"), names(normal("rocketman bob")))
    }

    @Test
    fun rowsThatAreNotInstalledAreFoundByIdAndByTheNameOfTheGame() {
        val list = listOf(missing("ludeon.rimworld.royalty"), missing("some.gone.mod"), missing("ludeon.rimworld"))
        fun f(q: String) = ModSearch.filter(list, ModSearch.compile(q, true)).rows.map { it.id }
        assertEquals(listOf("ludeon.rimworld.royalty"), f("^royalty$"))
        assertEquals(listOf("ludeon.rimworld"), f("^core$"))
        assertEquals(listOf("some.gone.mod"), f("gone"))
    }

    @Test
    fun theRowsComeBackInTheirOrderAndAreTheSameRows() {
        val r = regex("a")
        assertEquals(rows.filter { it in r.rows }.map { it.key }, r.rows.map { it.key })
        for (x in r.rows) assertSame(rows.first { it.key == x.key }, x)
    }

    @Test
    fun anEmptyListIsAnEmptyResultWithoutAnError() {
        val r = ModSearch.filter(emptyList(), ModSearch.compile("(", true))
        assertTrue(r.rows.isEmpty())
        // the pattern is still wrong, and that is still said
        assertNotNull(r.error)
        val ok = ModSearch.filter(emptyList(), ModSearch.compile("^a", true))
        assertTrue(ok.rows.isEmpty())
        assertNull(ok.error)
    }

    @Test
    fun aBlankPatternDoesNotNarrowTheList() {
        val r = regex("   ")
        assertEquals(rows.size, r.rows.size)
        assertNull(r.error)
    }

    // ---- patterns that cannot be used ---------------------------------------------------------------------

    @Test
    fun aPatternThatIsNotValidIsAnErrorTextNotACrashAndTheListIsNotNarrowed() {
        for (q in listOf("(", ")", "[abc", "*abc", "+", "a{2,1}", "\\", "(?<n", "(?z)", "[z-a]", "a**", "a{99999999999}", "\\p{Foo}", "(a")) {
            val compiled = ModSearch.compile(q, true)
            assertEquals("'$q' should not compile", SearchProblem.INVALID, compiled.problem)
            assertFalse(compiled.narrows)
            val r = ModSearch.filter(rows, compiled)
            assertEquals("'$q' must leave all the rows", rows.size, r.rows.size)
            assertEquals(SearchProblem.INVALID, r.problem)
            val text = r.error!!
            assertTrue("'$q': $text", text.startsWith("Not a valid regular expression"))
        }
    }

    @Test
    fun theErrorTextIsTheSameOnEveryEngineShortOneLineAndHasNoTechnicalNoise() {
        // the engine of a phone words its errors in its own way ("Syntax error in regexp pattern"): none of that is shown
        val expected = "Not a valid regular expression. Check that every ( and [ is closed."
        for (q in listOf("(", "[abc", "*", "(?<n", "a{2,1}", "\\")) {
            val text = ModSearch.compile(q, true).error!!
            assertEquals("'$q'", expected, text)
            assertFalse(text.contains("\n"))
            assertFalse(text.contains("Exception"))
            assertFalse(text.contains("index"))
        }
    }

    @Test
    fun aPatternThatIsTooLongIsRefusedAndOneOfTheLimitIsNot() {
        val ok = "a".repeat(ModSearch.MAX_PATTERN_LENGTH)
        assertNull(ModSearch.compile(ok, true).problem)
        val tooLong = "a".repeat(ModSearch.MAX_PATTERN_LENGTH + 1)
        val c = ModSearch.compile(tooLong, true)
        assertEquals(SearchProblem.TOO_LONG, c.problem)
        assertEquals(rows.size, ModSearch.filter(rows, c).rows.size)
        // the normal search has no such limit: a long text is only a long word
        assertNull(ModSearch.compile(tooLong, false).problem)
    }

    @Test
    fun aPatternNestedTooDeeplyIsAnErrorNotACrash() {
        val deep = "(".repeat(150) + "a" + ")".repeat(150)
        val c = ModSearch.compile(deep, true)
        // either it compiles (the JVM had room) and searches, or it is reported; it never throws out of compile or filter
        val r = ModSearch.filter(rows, c)
        assertTrue(c.problem != null || r.rows.isNotEmpty())
        assertTrue(c.problem == null || r.rows.size == rows.size)
    }

    @Test
    fun aPatternThatCouldRunForeverIsNotRunAndTheListIsNotNarrowed() {
        for (q in listOf("^(a+)+$", "(a*)*", "(a|aa)+", "(a|a)*", "(a?){40}a{40}", "(.*a){20}", "((a+)b)+", "(\\w+\\s?)*", "(x+x+)+y")) {
            val c = ModSearch.compile(q, true)
            assertEquals("'$q'", SearchProblem.RISKY, c.problem)
            assertFalse(c.narrows)
            val r = ModSearch.filter(rows, c)
            assertEquals(rows.size, r.rows.size)
            assertEquals(SearchProblem.RISKY, r.problem)
            assertTrue(r.error!!.startsWith("This pattern could take too long"))
        }
    }

    @Test
    fun aPatternWithTooManyRepeatsIsNotRun() {
        assertEquals(SearchProblem.RISKY, ModSearch.compile(".*a.*b.*c.*d.*e.*f", true).problem)
        assertNull(ModSearch.compile(".*a.*b.*c.*d.*e", true).problem)
    }

    @Test
    fun theFilterIsAlwaysFastBecauseTheDangerousPatternsAreKeptOut() {
        // on the engine of this JVM the dangerous shapes happen to be quick; on Android they are not, so they never get this far
        val victim = row(mod("a.a", "a".repeat(60) + "!", "x", "y"))
        val list = listOf(victim, row(mod("b.b", "Plain", "x", "y")))
        val start = System.nanoTime()
        for (q in listOf("^(a+)+$", "(a|aa)+$", "(.*a){20}")) ModSearch.filter(list, ModSearch.compile(q, true))
        assertTrue("took ${(System.nanoTime() - start) / 1_000_000} ms", (System.nanoTime() - start) / 1_000_000 < 1_000)
    }

    @Test
    fun theTimeLimitIsForTheWholePassOverTheList() {
        val big = (1..5_000).map { row(mod("m.$it", "Some Mod Number $it", "Author $it", "folder$it")) }
        val r = ModSearch.filter(big, ModSearch.compile("zzz", true), budgetMs = 0)
        assertEquals(SearchProblem.TOO_SLOW, r.problem)
        // with the normal limit the same list is searched to the end
        val done = ModSearch.filter(big, ModSearch.compile("number 4999$", true))
        assertNull(done.problem)
        assertEquals(listOf("Some Mod Number 4999"), done.rows.map { it.name })
    }

    @Test
    fun aBigListIsQuickToSearchWithAnOrdinaryPattern() {
        val big = (1..20_000).map { row(mod("m.$it", "Some Mod Number $it", "Author $it", "folder$it")) }
        val start = System.nanoTime()
        val r = ModSearch.filter(big, ModSearch.compile("^some.*9{3}$", true))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertNull(r.problem)
        assertTrue(r.rows.isNotEmpty())
        assertTrue("took $ms ms", ms < 3_000)
    }

    // ---- compiled once ------------------------------------------------------------------------------------

    @Test
    fun theSameSearchIsCompiledOnlyOnce() {
        val a = ModSearch.compile("^once-only-1", true)
        val b = ModSearch.compile("^once-only-1", true)
        assertSame(a, b)
        // the same text in the other mode is another search
        val n = ModSearch.compile("^once-only-1", false)
        assertNotSame(a, n)
        assertFalse(n.regex)
        assertTrue(a.regex)
    }

    @Test
    fun aSearchThatWasForgottenIsMadeAgainAndWorksTheSame() {
        val first = ModSearch.compile("^forget-me", true)
        for (i in 0 until 100) ModSearch.compile("filler-$i", true)
        val again = ModSearch.compile("^forget-me", true)
        assertNotSame(first, again)
        assertEquals(names(ModSearch.filter(rows, first)), names(ModSearch.filter(rows, again)))
    }

    @Test
    fun wrongPatternsAreRememberedToo() {
        // typing a long wrong pattern letter by letter must not compile the same wrong text at every redraw
        assertSame(ModSearch.compile("(oops-1", true), ModSearch.compile("(oops-1", true))
    }

    @Test
    fun manyThreadsCanAskAtTheSameTime() {
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val failures = java.util.concurrent.atomic.AtomicInteger()
        val done = CountDownLatch(8)
        repeat(8) { t ->
            pool.execute {
                try {
                    start.await()
                    for (i in 0 until 500) {
                        val c = ModSearch.compile(if (i % 7 == 0) "(bad$t-$i" else "^t$t-${i % 40}", i % 3 != 0)
                        ModSearch.filter(rows, c)
                    }
                } catch (e: Throwable) {
                    failures.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue(done.await(30, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(0, failures.get())
    }

    // ---- the words of the errors --------------------------------------------------------------------------

    @Test
    fun theErrorIsPutInTheLanguageOfTheMomentItIsReadNotOfTheMomentItWasMade() {
        val saved = Msg.translate
        try {
            Msg.translate = { "A> $it" }
            val c = ModSearch.compile("(language-switch", true) // kept in the cache
            assertTrue(c.error!!.startsWith("A> Not a valid regular expression"))
            Msg.translate = { "B> $it" }
            assertTrue(ModSearch.compile("(language-switch", true).error!!.startsWith("B> Not a valid regular expression"))
            // and a result that a screen remembers is the same
            val r = ModSearch.filter(rows, ModSearch.compile("^" + "a".repeat(ModSearch.MAX_PATTERN_LENGTH), true))
            assertEquals(SearchProblem.TOO_LONG, r.problem)
            Msg.translate = { "C> $it" }
            assertEquals("C> The pattern is too long.", r.error)
        } finally {
            Msg.translate = saved
        }
    }

    @Test
    fun everyProblemHasItsOwnSentence() {
        val texts = SearchProblem.values().map { it.text() }
        assertEquals(texts.size, texts.toSet().size)
        for (t in texts) assertTrue(t.isNotBlank() && !t.contains("{0}"))
    }
}
