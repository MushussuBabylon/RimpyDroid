package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Mods from outside the Workshop in collections: their id is made from their folder name. Pure JVM. */
class LocalCollectionTests {

    private fun tmp(): File = Files.createTempDirectory("rimpydroid-localcoll").toFile()

    private fun mod(dir: File, packageId: String, workshopId: Long? = null, source: ModSource = ModSource.LOCAL): ModEntry = ModEntry(
        dir = dir,
        meta = ModMeta(
            name = "Name of " + dir.name, authors = "", packageId = packageId, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = emptyList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = source,
        workshopId = workshopId,
        installedManifest = null,
        lastModified = 1000L,
        previewFile = null,
    )

    private fun local(name: String, packageId: String = "author.$name") = mod(File("/fake/$name"), packageId)

    // ---- the id --------------------------------------------------------------------------------------------

    @Test
    fun aLocalIdIsNegativeAndTheSameEveryTime() {
        val id = LocalIds.of("MyMod")
        assertTrue(id < 0)
        assertEquals(id, LocalIds.of("MyMod"))
        // pinned: a changed value would make every saved collection lose its local mods
        assertEquals(-2173567500598778479L, id)
        assertEquals(-1363540030967327702L, LocalIds.of("Some Local Mod"))
    }

    @Test
    fun theCaseAndTheEdgesOfAFolderNameDoNotMatter() {
        assertEquals(LocalIds.of("MyMod"), LocalIds.of("mymod"))
        assertEquals(LocalIds.of("MyMod"), LocalIds.of("  MyMod "))
        assertNotEquals(LocalIds.of("MyMod"), LocalIds.of("MyMod2"))
    }

    @Test
    fun aLocalIdIsNeverTheNoCollectionMarkerOrZero() {
        for (n in listOf("", "a", "b", "Core", "mod", "x".repeat(300))) {
            val id = LocalIds.of(n)
            assertTrue(id < 0)
            assertNotEquals(Long.MIN_VALUE, id)
        }
    }

    // ---- members -------------------------------------------------------------------------------------------

    @Test
    fun aWorkshopModIsAMemberByItsWorkshopIdAndALocalModByItsFolder() {
        val ws = CollectionOps.memberOf(mod(File("/fake/123"), "a.b", workshopId = 123L))!!
        assertEquals(123L, ws.id)
        assertFalse(ws.local)
        assertTrue(ws.valid)

        val loc = CollectionOps.memberOf(local("MyMod", "Author.MyMod"))!!
        assertEquals(LocalIds.of("MyMod"), loc.id)
        assertEquals("MyMod", loc.folder)
        assertEquals("author.mymod", loc.packageId)
        assertTrue(loc.local)
        assertTrue(loc.valid)
        assertEquals("Name of MyMod", loc.displayName)
    }

    @Test
    fun coreAndTheDlcAreNotMembers() {
        val core = mod(File("/fake/Core"), "ludeon.rimworld", source = ModSource.OFFICIAL)
        assertNull(CollectionOps.memberOf(core))
        assertNull(CollectionOps.memberIdOf(core))
    }

    @Test
    fun aMemberWhoseIdDoesNotFitItsKindIsNotValid() {
        assertFalse(CollectionMember(-5L, "x").valid) // no folder, not a Workshop id
        assertFalse(CollectionMember(0L, "x").valid)
        assertFalse(CollectionMember(7L, "x", folder = "MyMod").valid) // a folder, but not its id
    }

    @Test
    fun installedByIdHasWorkshopModsAndLocalModsAndNoOfficialContent() {
        val a = mod(File("/fake/555"), "a.a", workshopId = 555L)
        val b = local("Hand")
        val core = mod(File("/fake/Core"), "ludeon.rimworld", source = ModSource.OFFICIAL)
        val map = CollectionOps.installedById(listOf(a, b, core))
        assertEquals(setOf(555L, LocalIds.of("Hand")), map.keys)
        assertEquals(b, map[LocalIds.of("Hand")])
    }

    // ---- the record ----------------------------------------------------------------------------------------

    @Test
    fun aLocalMemberSurvivesTheJsonRoundTripWithItsOrder() {
        val m = CollectionMember.local("MyMod", "My mod", "Author.MyMod")
        val r = CollectionRecord(
            id = -3L,
            title = "Mixed",
            members = listOf(CollectionMember(111L, "Harmony"), m),
            addedAt = 1L,
            updatedAt = 2L,
            order = listOf(m.id, 111L),
        )
        val back = CollectionCodec.fromJson(CollectionCodec.toJson(r))!!
        assertEquals(r, back)
        assertEquals(listOf(m.id, 111L), back.order)
    }

    @Test
    fun theIdOfALocalMemberIsMadeFromItsFolderWhateverTheFileSays() {
        val json = """{"id":"-3","title":"x","mods":[{"id":"12","local":"MyMod","title":"t"}]}"""
        val r = CollectionCodec.fromJson(json)!!
        assertEquals(listOf(LocalIds.of("MyMod")), r.memberIds)
    }

    @Test
    fun anOldFileWithOnlyWorkshopModsReadsAsBefore() {
        val r = CollectionCodec.fromJson("""{"id":"5","title":"x","mods":[{"id":"7","title":"a"},{"id":"-9"},{"id":"0"}]}""")!!
        assertEquals(listOf(7L), r.memberIds)
    }

    @Test
    fun anOwnCollectionKeepsLocalModsAndDropsMembersThatAreNotValid() {
        val loc = CollectionMember.local("MyMod", "My mod")
        val made = CollectionOps.createOwn("Mine", listOf(CollectionMember(5L, "ws"), loc, CollectionMember(-1L, "bad"), loc), emptyList(), 10L)
        assertEquals(listOf(5L, loc.id), made.memberIds)
        val more = CollectionOps.withMembers(made, listOf(CollectionMember.local("Other", "Other"), loc), 11L)
        assertEquals(3, more.members.size)
    }

    // ---- applying and comparing ----------------------------------------------------------------------------

    @Test
    fun applyingACollectionFindsAnInstalledLocalModByItsPackageId() {
        val a = local("MyMod", "author.mymod")
        val ws = mod(File("/fake/9"), "w.w", workshopId = 9L)
        val r = CollectionRecord(
            id = -1L, title = "Mixed", addedAt = 1L, updatedAt = 1L,
            members = listOf(CollectionMember(9L, "ws"), CollectionMember.local("MyMod", "My mod", "author.mymod")),
        )
        val res = ListApplier.resolve(CollectionOps.asList(r), listOf(a, ws))
        assertEquals(setOf(a.id, ws.id), res.activeIds.toSet())
    }

    @Test
    fun aCollectionIsComparedToTheLoadOrderByPackageIdForLocalMods() {
        val a = local("MyMod", "author.mymod")
        val r = CollectionRecord(
            id = -1L, title = "Mixed", addedAt = 1L, updatedAt = 1L,
            members = listOf(CollectionMember.local("MyMod", "My mod", "author.mymod")),
        )
        val fromCollection = OrderCompare.fromCollection(r)
        val fromActive = OrderCompare.fromActive(listOf(a.id), listOf(a))
        assertEquals(fromActive.map { it.key }, fromCollection.map { it.key })
    }

    // ---- the folder ----------------------------------------------------------------------------------------

    private fun modFolder(parent: File, name: String, publishedId: String? = null): File {
        val dir = File(parent, name)
        File(dir, "About").mkdirs()
        File(dir, "About/About.xml").writeText("<ModMetaData><name>$name</name></ModMetaData>")
        if (publishedId != null) File(dir, "About/PublishedFileId.txt").writeText(publishedId)
        File(dir, "Defs").mkdirs()
        File(dir, "Defs/a.xml").writeText("v1")
        return dir
    }

    @Test
    fun aFolderWithoutAWorkshopIdIsKnownByItsName() {
        val mods = tmp()
        modFolder(mods, "MyMod")
        modFolder(mods, "From Steam", publishedId = "777")
        val found = CollectionFolders.copiesIn(mods)
        assertEquals(setOf(LocalIds.of("MyMod"), 777L), found.keys)
        assertEquals("MyMod", found[LocalIds.of("MyMod")]!!.name)
    }

    @Test
    fun aLocalModIsCopiedIntoTheFolderOfTheCollectionAndFoundThereAgain() {
        val main = tmp()
        val coll = tmp()
        val dir = modFolder(main, "MyMod")
        val m = mod(dir, "author.mymod")
        val member = CollectionOps.memberOf(m)!!
        val record = CollectionRecord(id = -1L, title = "Pack", addedAt = 1L, updatedAt = 1L, members = listOf(member))
        val installed = CollectionOps.installedById(listOf(m))

        val res = CollectionFolders.sync(coll, record, installed)
        assertEquals(1, res.copied)
        assertEquals(0, res.notInstalled)
        assertTrue(File(coll, "Pack/Mods/MyMod/Defs/a.xml").isFile)
        assertEquals(setOf(member.id), CollectionFolders.available(coll, listOf(member.id)))

        // the mod is gone from the Mods folder: it comes back from the copy
        val back = tmp()
        val restored = CollectionFolders.restoreMissing(coll, back, listOf(member.id), emptySet(), record.id)
        assertEquals(listOf(member.id), restored.restored)
        assertTrue(File(back, "MyMod/Defs/a.xml").isFile)
    }

    // ---- saves ---------------------------------------------------------------------------------------------

    @Test
    fun aSaveMakesACollectionWithItsInstalledLocalModsAndSkipsTheOnesThatAreNot() {
        val hand = local("Hand", "author.hand")
        val info = SaveInfo(
            "1.6.4630 rev1266",
            listOf(
                SaveMod("ludeon.rimworld", "Core", null),
                SaveMod("brrainz.harmony", "Harmony", 2009463077L),
                SaveMod("author.hand", "Hand", null),
                SaveMod("author.gone", "Gone", null),
            ),
        )
        val members = SaveGame.collectionMembers(info, listOf(hand))
        assertEquals(listOf(2009463077L, LocalIds.of("Hand")), members.map { it.id })
        // with no installed mods only the Workshop mod is known
        assertEquals(listOf(2009463077L), SaveGame.collectionMembers(info).map { it.id })
        assertNotNull(members.last().folder)
    }
}
