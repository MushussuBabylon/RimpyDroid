package com.rimpydroid.manager.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.rimpydroid.manager.ui.Translations
import java.io.File
import java.nio.file.Files

/** What the core says about problems goes through [Msg], so it can be put in the language of the app. Pure JVM. */
class ProblemMessageTests {

    @After
    fun reset() {
        Msg.translate = { it }
    }

    private fun tmp(): File = Files.createTempDirectory("rimpydroid-msg").toFile()

    private fun meta(name: String, packageId: String, deps: List<ModDependency> = emptyList(), before: List<String> = emptyList(), after: List<String> = emptyList()) = ModMeta(
        name = name, authors = "", packageId = packageId, description = "", url = "", modVersion = "",
        supportedVersions = listOf("1.6"), dependencies = deps,
        loadBefore = before, loadAfter = after, incompatibleWith = emptyList(),
    )

    private fun entry(name: String, packageId: String, deps: List<ModDependency> = emptyList(), after: List<String> = emptyList()): ModEntry {
        val dir = File(tmp(), name)
        dir.mkdirs()
        return ModEntry(dir, meta(name, packageId, deps, after = after), ModSource.LOCAL, null, null, 1000L, null)
    }

    @Test
    fun valuesTakeTheirPlaceInOnePass() {
        assertEquals("a {1} b", Msg.t("{0} b", "a {1}"))
        assertEquals("1 of 2", Msg.t("{0} of {1}", 1, 2))
        assertEquals("no values", Msg.t("no values"))
        assertEquals("kept {3}", Msg.t("kept {3}", "x"))
    }

    @Test
    fun withoutATranslatorTheTextStaysEnglish() {
        Msg.translate = { it }
        assertEquals("Enabled 3 mods", Msg.t("Enabled {0} mods", 3))
    }

    @Test
    fun aProblemIsTranslatedWhenItIsShownNotWhenItIsFound() {
        val a = entry("A", "x.a", deps = listOf(ModDependency("x.missing", "Missing Mod", null, null)))
        val issues = Analyzer.analyze(listOf(a), listOf("x.a"), CommunityRules.EMPTY, null, checkOfficial = false)
        val issue = issues.first { it.type == IssueType.MISSING_DEPENDENCY }
        assertEquals("Requires \"Missing Mod\", which is not installed.", issue.message)

        Msg.translate = { en -> if (en == "Requires \"{0}\", which is not installed.") "Necesita «{0}», que no está instalado." else en }
        assertEquals("Necesita «Missing Mod», que no está instalado.", issue.message)

        Msg.translate = { it }
        assertEquals("Requires \"Missing Mod\", which is not installed.", issue.message)
    }

    @Test
    fun theNamesOfAWrongOrderFollowTheLanguageToo() {
        val names = NameList(listOf("A", "B"), more = 3)
        assertEquals("\"A\", \"B\" and 3 more", names.toString())
        Msg.translate = { en ->
            when (en) {
                "\"{0}\"" -> "«{0}»"
                "{0}, {1}" -> "{0}، {1}"
                "{0} and {1} more" -> "{0} و{1} آخرين"
                else -> en
            }
        }
        assertEquals("«A»، «B» و3 آخرين", names.toString())
        assertEquals("A، B", NameList(listOf("A", "B"), quote = false).toString())
        assertEquals("", NameList(emptyList()).toString())
    }

    @Test
    fun aFixNoteIsTranslatedWhenItIsMade() {
        Msg.translate = { en -> if (en == "Load order sorted") "Orden ordenado" else en }
        val a = entry("A", "x.a")
        val issue = Issue(Severity.WARNING, IssueType.WRONG_ORDER, "x.a", "A", "x", fix = Fix.SORT)
        val r = ModelOps.applyFix(issue, listOf("x.a"), listOf(a), CommunityRules.EMPTY, false)
        assertEquals("Orden ordenado", r!!.note)
    }

    // ---- the translations of every sentence the core can say ----------------------------------------------------

    /** Every text the core passes to [Msg] or puts in an [Issue]: each needs a row in all the languages. */
    private val coreTexts = listOf(
        "Core is not in the active list. RimWorld needs it.",
        "Appears more than once in the active list.",
        "Is in the active list but not installed.",
        "Is in the active list but not installed. It can be downloaded from the Workshop.",
        "Requires \"{0}\", which is installed but not enabled.",
        "Requires \"{0}\" (DLC), which is not in the load order.",
        "Requires \"{0}\" (DLC), which is not among the DLC you own. Add it in Settings if you have it.",
        "Requires \"{0}\" (DLC), which was not found in the game folder.",
        "Requires \"{0}\", which is not installed.",
        "Requires \"{0}\", which is not installed. It can be downloaded from the Workshop.",
        "Must load after {0}.",
        "Must load before {0}.",
        "Community rules say it should load after {0}.",
        "Community rules say it should load before {0}.",
        "Declares itself incompatible with \"{0}\", and both are enabled.",
        "Community rules list it as incompatible with \"{0}\".",
        "Community rules list it as incompatible with \"{0}\". Note: {1}",
        "Does not list any supported game version.",
        "Made for RimWorld {0}; you run {1}. It may not work.",
        "Installed in {0} folders (using \"{1}\", also: {2}). Delete the copies you do not need.",
        "\"{0}\": About.xml has no packageId, so the mod cannot be put in a load order.",
        "About.xml is not valid XML (read in tolerant mode, dependencies may be missing)",
        "Cannot read About.xml: {0}",
        "Conflicting rules: \"{0}\" should load before \"{1}\", but the opposite is also required. The first rule was ignored.",
        "Internal: some mods were appended without sorting.",
        "Enabled 1 mod",
        "Enabled {0} mods",
        "Load order sorted",
        "Disabled {0}",
        "Removed {0} from the list",
        "Nothing to fix automatically",
        "Applied automatic fixes",
        "Workshop item {0}",
        "The ModsConfig.xml location is not set (Settings).",
        "Could not write {0}: {1}",
        "No permission to write {0}",
        "{0} was written but does not read back correctly. The previous file is kept as a .bak copy next to it.",
        "The rules file could not be read: {0}",
        "The downloaded rules file contains no rules.",
        "Could not create {0}",
        "There are no mods to pack.",
        "Could not write {0}",
        "Steam does not allow anonymous downloads of this item (the game must be owned).",
        "Steam returned no download servers.",
        "\"{0}\"",
        "{0}, {1}",
        "{0} and {1} more",
    )

    @Test
    fun everySentenceOfTheCoreIsTranslatedIntoEveryLanguageWithItsPlaceholders() {
        val tables = Translations.build()
        val marks = Regex("""\{\d\}""")
        for (code in Translations.CODES) {
            val table = tables.getValue(code)
            for (text in coreTexts) {
                val t = table[text]
                assertTrue("$code has no translation of: $text", !t.isNullOrBlank())
                assertEquals(
                    "placeholders in $code of: $text",
                    marks.findAll(text).map { it.value }.sorted().toList(),
                    marks.findAll(t!!).map { it.value }.sorted().toList(),
                )
            }
        }
    }

    @Test
    fun quotesAroundNamesUseTheQuotesOfTheLanguage() {
        val tables = Translations.build()
        val styles = mapOf(
            "ar" to ("«" to "»"), "fa" to ("«" to "»"), "ru" to ("«" to "»"), "es" to ("«" to "»"), "fr" to ("«" to "»"),
            "pt" to ("«" to "»"), "hi" to ("«" to "»"), "it" to ("«" to "»"), "uk" to ("«" to "»"),
            "de" to ("„" to "“"), "tr" to ("“" to "”"), "zh" to ("“" to "”"), "ko" to ("“" to "”"), "id" to ("“" to "”"),
            "ja" to ("「" to "」"),
        )
        for (code in Translations.CODES) {
            val (open, close) = styles.getValue(code)
            val table = tables.getValue(code)
            for (text in coreTexts.filter { it.contains("\\\"") || it.contains('"') }) {
                val t = table.getValue(text)
                assertTrue("$code keeps straight quotes in: $text", !t.contains('"'))
                assertTrue("$code lacks its quotes in: $text", t.contains(open) && t.contains(close))
            }
        }
    }

    @Test
    fun theTextsOfTheCoreInTheSourceAreTheOnesListedHere() {
        // keeps this list honest: a sentence added to the Analyzer without a row would show in English
        val dir = listOf("app/src/main/java/com/rimpydroid/manager/core", "src/main/java/com/rimpydroid/manager/core")
            .map { File(it) }.firstOrNull { File(it, "Analyzer.kt").isFile } ?: return
        val text = File(dir, "Analyzer.kt").readText()
        val found = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(text).map { it.groupValues[1].replace("\\\"", "\"") }
            .filter { it.contains("{0}") || it.startsWith("Core is not") || it.startsWith("Appears more") || it.startsWith("Is in the active") || it.startsWith("Does not list") }
            .toSet()
        for (f in found) assertTrue("not listed: $f", f in coreTexts)
    }
}
