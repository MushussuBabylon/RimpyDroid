package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Hiding a warning for one mod and getting it back. Pure JVM. */
class IgnoredProblemsTests {

    private fun issue(type: IssueType, modId: String, related: List<String> = emptyList(), name: String = modId) =
        Issue(Severity.WARNING, type, modId, name, "text {0}", relatedIds = related, args = listOf(name))

    @Test
    fun theSameProblemHasTheSameKeyWhateverTheOrderOfWhatItNames() {
        val one = issue(IssueType.MISSING_DEPENDENCY, "x.a", listOf("b", "c"))
        val two = issue(IssueType.MISSING_DEPENDENCY, "x.a", listOf("C", "b"))
        assertEquals(IgnoredProblems.keyOf(one), IgnoredProblems.keyOf(two))
    }

    @Test
    fun anotherMissingModIsAnotherProblem() {
        val one = issue(IssueType.MISSING_DEPENDENCY, "x.a", listOf("b"))
        val two = issue(IssueType.MISSING_DEPENDENCY, "x.a", listOf("c"))
        assertNotEquals(IgnoredProblems.keyOf(one), IgnoredProblems.keyOf(two))
        val other = issue(IssueType.MISSING_DEPENDENCY, "x.z", listOf("b"))
        assertNotEquals(IgnoredProblems.keyOf(one), IgnoredProblems.keyOf(other))
    }

    @Test
    fun aModWithoutPackageIdIsToldApartByName() {
        val one = issue(IssueType.NO_PACKAGE_ID, "", name = "One")
        val two = issue(IssueType.NO_PACKAGE_ID, "", name = "Two")
        assertNotEquals(IgnoredProblems.keyOf(one), IgnoredProblems.keyOf(two))
    }

    @Test
    fun splitSeparatesHiddenFromShown() {
        val a = issue(IssueType.OUTDATED_VERSION, "x.a")
        val b = issue(IssueType.OUTDATED_VERSION, "x.b")
        val s = IgnoredProblems.split(listOf(a, b), setOf(IgnoredProblems.keyOf(a)))
        assertEquals(listOf(b), s.shown)
        assertEquals(listOf(a), s.ignored)
        val none = IgnoredProblems.split(listOf(a, b), emptySet())
        assertEquals(2, none.shown.size)
        assertTrue(none.ignored.isEmpty())
    }

    @Test
    fun theHiddenProblemsSurviveTheFile() {
        val dir = Files.createTempDirectory("rimpydroid-ignore").toFile()
        val store = IgnoreStore(File(dir, "ignored.json"))
        assertTrue(store.load().isEmpty())
        val keys = setOf(
            IgnoreKey(IssueType.OUTDATED_VERSION, "x.a", ""),
            IgnoreKey(IssueType.MISSING_DEPENDENCY, "x.b", "x.c,x.d"),
            IgnoreKey(IssueType.NO_PACKAGE_ID, "", "Weird \"name\" ü"),
        )
        store.save(keys)
        assertEquals(keys, store.load())
        store.save(emptySet())
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun aBrokenFileGivesNothingHidden() {
        val dir = Files.createTempDirectory("rimpydroid-ignore").toFile()
        val f = File(dir, "ignored.json")
        f.writeText("{ not json")
        assertTrue(IgnoreStore(f).load().isEmpty())
        f.writeText("""{"ignored":[{"type":"NOT_A_TYPE","mod":"x"},{"mod":"y"},"junk",{"type":"OUTDATED_VERSION","mod":"x.a"}]}""")
        assertEquals(setOf(IgnoreKey(IssueType.OUTDATED_VERSION, "x.a", "")), IgnoreStore(f).load())
    }
}
