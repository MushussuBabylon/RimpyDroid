package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Workshop links that come into the app from outside (share sheet, opened link, clipboard). Pure JVM. */
class IncomingLinksTests {

    @Test
    fun theUsualWorkshopLinkIsRecognised() {
        assertEquals(listOf(2009463077L), IncomingLinks.workshopIds("https://steamcommunity.com/sharedfiles/filedetails/?id=2009463077"))
        assertEquals(listOf(2009463077L), IncomingLinks.workshopIds("https://steamcommunity.com/workshop/filedetails/?id=2009463077"))
        assertEquals(listOf(2009463077L), IncomingLinks.workshopIds("https://steamcommunity.com/sharedfiles/filedetails?l=english&id=2009463077&searchtext="))
    }

    @Test
    fun linksInsideAShareMessageAreFoundInOrderWithoutDuplicates() {
        val text = """
            Look at these!
            https://steamcommunity.com/sharedfiles/filedetails/?id=1111111111
            and https://steamcommunity.com/sharedfiles/filedetails/?id=2222222222&foo=bar
            again https://steamcommunity.com/sharedfiles/filedetails/?id=1111111111
        """.trimIndent()
        assertEquals(listOf(1111111111L, 2222222222L), IncomingLinks.workshopIds(text))
    }

    @Test
    fun steamAppLinksAreRecognised() {
        assertEquals(listOf(1234567L), IncomingLinks.workshopIds("steam://url/CommunityFilePage/1234567"))
        assertEquals(
            listOf(3333333333L),
            IncomingLinks.workshopIds("steam://openurl/https%3A%2F%2Fsteamcommunity.com%2Fsharedfiles%2Ffiledetails%2F%3Fid%3D3333333333"),
        )
    }

    @Test
    fun aBareNumberOrAnotherSiteIsNotALink() {
        assertTrue(IncomingLinks.workshopIds("2009463077").isEmpty())
        assertTrue(IncomingLinks.workshopIds("https://example.com/sharedfiles/filedetails/?id=2009463077").isEmpty())
        assertTrue(IncomingLinks.workshopIds("https://steamcommunity.com.evil.example/sharedfiles/filedetails/?id=2009463077").isEmpty())
        assertTrue(IncomingLinks.workshopIds("https://steamcommunity.com/id/someone/").isEmpty())
        assertTrue(IncomingLinks.workshopIds(null).isEmpty())
        assertTrue(IncomingLinks.workshopIds("   ").isEmpty())
        assertFalse(IncomingLinks.hasWorkshopLink("just some text 12345678"))
    }

    @Test
    fun hugeTextAndHugeListsAreLimited() {
        assertTrue(IncomingLinks.workshopIds("x".repeat(30_000) + "https://steamcommunity.com/sharedfiles/filedetails/?id=2009463077").isEmpty())
        val many = (1..250).joinToString(" ") { "https://steamcommunity.com/sharedfiles/filedetails/?id=${1_000_000L + it}" }
        assertEquals(IncomingLinks.MAX_IDS, IncomingLinks.workshopIds(many).size)
    }

    @Test
    fun theSearchTextHoldsOneCleanLinkPerItem() {
        assertNull(IncomingLinks.searchText("nothing here"))
        val s = IncomingLinks.searchText("a steam://url/CommunityFilePage/1234567 b https://steamcommunity.com/sharedfiles/filedetails/?l=english&id=7654321")
        assertEquals(
            "https://steamcommunity.com/sharedfiles/filedetails/?id=1234567 https://steamcommunity.com/sharedfiles/filedetails/?id=7654321",
            s,
        )
    }
}
