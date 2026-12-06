package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern

/** The look at a pattern before it is run: what is kept out, and that the ordinary patterns of a person are not. Pure JVM. */
class RegexGuardTests {

    private fun risky(p: String): Boolean {
        Pattern.compile(p) // the guard is only for valid patterns: say so when a test has a typo
        return RegexGuard.isRisky(p)
    }

    @Test
    fun aRepeatedGroupWithARepeatInsideIsRisky() {
        for (p in listOf("(a+)+", "(a*)*", "(a+)*", "(a*)+", "(a+){2,}", "(a+){3}", "(a+){1,5}", "(a?){40}", "(a?)+", "(\\w+\\s?)*", "(x+x+)+y", "(?:a+)+", "(?<n>a+)+", "((a+)b)+", "((a)+)+", "(a+?)+", "(a++)+")) {
            assertTrue("'$p' should be risky", risky(p))
        }
    }

    @Test
    fun aRepeatedGroupWithAnAlternationInsideIsRisky() {
        for (p in listOf("(a|aa)+", "(a|a)*", "(foo|bar)+", "(?:a|b){2,}", "((a|b)c)+", "(a|b){3}")) {
            assertTrue("'$p' should be risky", risky(p))
        }
    }

    @Test
    fun moreThanFiveVariableRepeatsAreRisky() {
        assertTrue(risky(".*a.*b.*c.*d.*e.*f"))
        assertTrue(risky("a?a?a?a?a?a?"))
        assertTrue(risky("\\d+\\.\\d+\\.\\d+\\.\\d+\\.\\d+\\.\\d+"))
        assertFalse(risky(".*a.*b.*c.*d.*e"))
        assertFalse(risky("a?a?a?a?a?"))
        assertEquals(5, RegexGuard.MAX_REPEATS)
    }

    @Test
    fun theOrdinaryPatternsOfAPersonAreNotRisky() {
        for (p in listOf(
            "^better", "fishing$", "rocket|expanded", "colou?r", "(?:foo|bar)", "(foo|bar)", "^(foo|bar)baz", "[a-z]+\\.[a-z]+", "\\d{10}", "^\\d{10}$",
            "(ab)+", "(ab){2,}", "(abc)?", "(a+)?", "(a+){1}", "(a|b)", "^.*vanilla.*fishing.*$", "\\bmod\\b", "(?i)abc", "(?<name>x+)y",
            "(?=a+)b", "(?<=ab)c", "(?<!ab)c", "(?>a+)b", "a{2,3}", "a{2}", "x{0,1}", "^(?!.*test).*$", "[^|]+", "\\p{Lu}+", "\\p{L}{2,}", "\\x{1F600}+",
            "\\(+", "a\\+b+", "\\Q(a+)+\\E", "\\Q(a|b)+\\E", "[(+*?{|]+", "[a-z&&[^aeiou]]+", "a+?b", "a*+b", "a{2,}?b",
        )) {
            assertFalse("'$p' should be let through", risky(p))
        }
    }

    @Test
    fun specialCharactersInsideAClassOrAfterABackslashAreNotRepeats() {
        // none of these has a repeat, so the many of them do not add up to "too many"
        assertFalse(risky("[+*?][+*?][+*?][+*?][+*?][+*?][+*?]"))
        assertFalse(risky("\\+\\*\\?\\+\\*\\?\\+\\*\\?"))
        assertFalse(risky("\\Q+*?+*?+*?+*?+*?+*?\\E"))
    }

    @Test
    fun theBracesOfAPropertyOrACodePointAreNotARepeatAndDoNotEatTheSignAfterThem() {
        // six "\\p{L}+" are six repeats; if "{L}" were read as a quantifier the "+" after it would be taken for its mark
        assertTrue(risky("\\p{L}+\\p{L}+\\p{L}+\\p{L}+\\p{L}+\\p{L}+"))
        assertFalse(risky("\\p{L}+\\p{L}+\\p{L}+\\p{L}+\\p{L}+"))
        assertTrue(risky("\\x{20}+\\x{20}+\\x{20}+\\x{20}+\\x{20}+\\x{20}+"))
        assertFalse(risky("\\x{20}+\\x{20}+\\x{20}+\\x{20}+\\x{20}+"))
    }

    @Test
    fun aLazyOrPossessiveMarkBelongsToItsRepeatAndIsNotCountedAgain() {
        // five lazy repeats are five, not ten
        assertFalse(risky("a+?b+?c+?d+?e+?"))
        assertFalse(risky("a*+b*+c*+d*+e*+"))
        assertFalse(risky("a{1,3}?b{1,3}?c{1,3}?d{1,3}?e{1,3}?"))
        assertTrue(risky("a+?b+?c+?d+?e+?f+?"))
    }

    @Test
    fun aQuestionMarkThatOpensAGroupIsNotARepeat() {
        // six groups that start with "(?": if the "?" were counted as a repeat these would be six
        assertFalse(risky("(?:a)(?:b)(?:c)(?:d)(?:e)(?:f)"))
        assertFalse(risky("(?=a)(?!b)(?<=c)(?<!d)(?>e)(?<n>f)"))
    }

    @Test
    fun aGroupThatIsNotRepeatedMayHaveWhatItLikesInside() {
        assertFalse(risky("(a+)b"))
        assertFalse(risky("(a|b|c)d"))
        assertFalse(risky("((a+)|(b+))c"))
        assertFalse(risky("(a+)?b"))
    }

    @Test
    fun theEmptyAndTheTrivialPatternsAreFine() {
        assertFalse(RegexGuard.isRisky(""))
        assertFalse(RegexGuard.isRisky("a"))
        assertFalse(RegexGuard.isRisky(".*"))
        assertFalse(RegexGuard.isRisky("^$"))
    }

    @Test
    fun theScanTrustsNothingAndNeverThrows() {
        // not valid patterns: the guard is not asked about them in the app, but it must not fall over if it is
        for (p in listOf("(", ")", "((", "))", "[", "]", "\\", "\\Q", "\\p{", "{", "}", "a{", "a{2", "a{,", "(?", "(?<", "(?<n", "*", "+", "?", "a**", "(()", "())")) {
            RegexGuard.isRisky(p)
        }
    }

    @Test
    fun aVeryLongPatternIsScannedQuickly() {
        val p = "a".repeat(100_000)
        val start = System.nanoTime()
        assertFalse(RegexGuard.isRisky(p))
        assertFalse(RegexGuard.isRisky("(".repeat(10_000) + ")".repeat(10_000)))
        assertTrue("took ${(System.nanoTime() - start) / 1_000_000} ms", (System.nanoTime() - start) / 1_000_000 < 1_000)
    }
}
