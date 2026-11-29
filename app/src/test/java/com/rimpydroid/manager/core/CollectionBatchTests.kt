package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

/** Own collections, the remembered order, restoring from folders, copy safety, the recycle bin, ZIPs and comparing orders. Pure JVM. */
class CollectionBatchTests {

    private fun tmp(): File = Files.createTempDirectory("rimpydroid-batch").toFile()

    private fun modDir(parent: File, name: String, manifest: String? = "100", body: String = "v1"): File {
        val dir = File(parent, name)
        File(dir, "About").mkdirs()
        File(dir, "About/About.xml").writeText("<ModMetaData><name>$name</name></ModMetaData>")
        File(dir, "Defs").mkdirs()
        File(dir, "Defs/a.xml").writeText(body)
        File(dir, ".DepotDownloader").mkdirs()
        File(dir, ".DepotDownloader/depot.config").writeText("{}")
        if (manifest != null) InstallInfo.write(dir, InstallInfo.Info(name.toLongOrNull(), manifest, 1L, name))
        return dir
    }

    private fun entry(dir: File, packageId: String): ModEntry = ModEntry(
        dir = dir,
        meta = ModMeta(
            name = packageId, authors = "", packageId = packageId, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = emptyList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = ModSource.LOCAL,
        workshopId = dir.name.toLongOrNull(),
        installedManifest = null,
        lastModified = 1000L,
        previewFile = null,
    )

    private fun record(id: Long, title: String, vararg members: Long, order: List<Long> = emptyList()) = CollectionRecord(
        id = id, title = title, members = members.map { CollectionMember(it, "Mod $it") },
        addedAt = 1L, updatedAt = 2L, order = order,
    )

    // ---- own collections -----------------------------------------------------------------------------------

    @Test
    fun anOwnCollectionHasANegativeIdAndIsRecognisedByIt() {
        val made = CollectionOps.createOwn("My pack", listOf(CollectionMember(5, "A")), emptyList(), 1000L)
        assertTrue(made.id < 0)
        assertTrue(made.own)
        assertEquals("", made.url)
        assertFalse(record(123456, "Steam").own)
        assertTrue(record(123456, "Steam").url.contains("123456"))
    }

    @Test
    fun ownIdsAreNeverTheSameAndTitlesAreMadeDifferent() {
        val a = CollectionOps.createOwn("Pack", listOf(CollectionMember(1, "A")), emptyList(), 1000L)
        val b = CollectionOps.createOwn("Pack", listOf(CollectionMember(2, "B")), listOf(a), 1000L)
        assertTrue(a.id != b.id)
        assertEquals("Pack", a.title)
        assertEquals("Pack (2)", b.title)
        val c = CollectionOps.createOwn("pack", emptyList(), listOf(a, b), 1000L)
        assertEquals("pack (3)", c.title)
    }

    @Test
    fun aMemberWithoutAWorkshopIdOrTwiceIsNotKept() {
        val made = CollectionOps.createOwn(
            "X", listOf(CollectionMember(0, "local"), CollectionMember(5, "A"), CollectionMember(5, "A again")), emptyList(), 1L,
        )
        assertEquals(listOf(5L), made.memberIds)
    }

    @Test
    fun anOwnCollectionSurvivesTheFileAndKeepsItsOrder() {
        val dir = tmp()
        val store = CollectionStore(dir)
        val made = CollectionOps.createOwn("Mine", listOf(CollectionMember(5, "A"), CollectionMember(6, "B")), emptyList(), 1000L)
            .copy(order = listOf(6L, 5L))
        store.save(made)
        val back = store.get(made.id)!!
        assertEquals(made.id, back.id)
        assertTrue(back.own)
        assertEquals(listOf(6L, 5L), back.order)
        assertEquals(listOf(made.id), store.all().map { it.id })
    }

    @Test
    fun anOldFileWithoutAnOrderStillReads() {
        val old = """{"format":"rimpydroid-collection","version":1,"id":"77","title":"Old","addedAt":1,"updatedAt":2,"mods":[{"id":"5","title":"A"}]}"""
        val r = CollectionCodec.fromJson(old)!!
        assertEquals(77L, r.id)
        assertTrue(r.order.isEmpty())
    }

    @Test
    fun addingAndRemovingMods() {
        val r = record(-1, "Mine", 1, 2)
        val more = CollectionOps.withMembers(r, listOf(CollectionMember(2, "again"), CollectionMember(3, "C"), CollectionMember(0, "x")), 9L)
        assertEquals(listOf(1L, 2L, 3L), more.memberIds)
        assertEquals(9L, more.updatedAt)
        assertTrue(CollectionOps.withMembers(r, listOf(CollectionMember(1, "A")), 9L) === r)
        val less = CollectionOps.withoutMembers(more.copy(order = listOf(3L, 1L)), setOf(1L), 10L)
        assertEquals(listOf(2L, 3L), less.memberIds)
        assertEquals(listOf(3L), less.order)
        assertTrue(CollectionOps.withoutMembers(r, setOf(99L), 5L) === r)
    }

    @Test
    fun copyingAWorkshopCollectionMakesAnOwnOneThatSteamCannotReset() {
        val steam = record(555, "Steam pack", 1, 2, 3, order = listOf(3L, 1L))
        val mine = CollectionOps.copyAsOwn(steam, listOf(steam), 1000L)
        assertTrue(mine.own)
        assertEquals("Steam pack (2)", mine.title)
        assertEquals(steam.memberIds, mine.memberIds)
        assertEquals(listOf(3L, 1L), mine.order)
    }

    @Test
    fun theTagsOfTheModsTabNameTheCollectionsOfAMod() {
        val a = record(1, "Zeta", 10, 11)
        val b = record(2, "Alpha", 10)
        val m = CollectionOps.membership(listOf(a, b))
        assertEquals(listOf("Alpha", "Zeta"), m[10L])
        assertEquals(listOf("Zeta"), m[11L])
        assertNull(m[12L])
        assertEquals(listOf(1L, 2L), CollectionOps.collectionsOf(10, listOf(a, b)).map { it.id })
    }

    // ---- the remembered order ------------------------------------------------------------------------------

    private fun installedOf(root: File, vararg ids: Long): Map<Long, ModEntry> =
        ids.associateWith { entry(modDir(root, it.toString()), "pkg.$it") }

    @Test
    fun withoutASavedOrderTheMembersKeepTheirOwnOrder() {
        val r = record(1, "A", 1, 2, 3)
        assertEquals(listOf(1L, 2L, 3L), CollectionOps.orderedMembers(r).map { it.id })
        assertFalse(CollectionOps.hasSavedOrder(r))
    }

    @Test
    fun aSavedOrderComesFirstAndNewModsFollow() {
        val r = record(1, "A", 1, 2, 3, 4, order = listOf(3L, 1L, 99L))
        assertEquals(listOf(3L, 1L, 2L, 4L), CollectionOps.orderedMembers(r).map { it.id })
        assertTrue(CollectionOps.hasSavedOrder(r))
        assertEquals(listOf(3L, 1L, 2L, 4L), CollectionOps.asList(r).entries.map { it.workshopId })
    }

    @Test
    fun theOrderIsReadFromTheLoadOrderAndRemembered() {
        val root = tmp()
        val installed = installedOf(root, 1, 2, 3)
        val r = record(1, "A", 1, 2, 3, 4)
        val active = listOf("ludeon.rimworld", "pkg.3", "other.mod", "pkg.1", "pkg.2")
        assertEquals(listOf(3L, 1L, 2L), CollectionOps.currentOrder(r, active, installed))
        assertFalse(CollectionOps.orderIsRemembered(r, active, installed))
        val saved = CollectionOps.rememberOrder(r, active, installed, 50L)
        assertEquals(listOf(3L, 1L, 2L), saved.order)
        assertEquals(50L, saved.updatedAt)
        assertTrue(CollectionOps.orderIsRemembered(saved, active, installed))
        // moved: no longer the remembered one
        assertFalse(CollectionOps.orderIsRemembered(saved, listOf("pkg.1", "pkg.3", "pkg.2"), installed))
    }

    @Test
    fun aModThatIsNotInstalledKeepsItsPlaceAfterTheOnesThatWereFound() {
        val root = tmp()
        val installed = installedOf(root, 1, 2)
        val r = record(1, "A", 1, 2, 3, order = listOf(3L, 2L, 1L))
        val saved = CollectionOps.rememberOrder(r, listOf("pkg.1", "pkg.2"), installed, 5L)
        assertEquals(listOf(1L, 2L, 3L), saved.order)
    }

    @Test
    fun nothingIsRememberedWhenNoneOfTheModsIsEnabled() {
        val root = tmp()
        val installed = installedOf(root, 1)
        val r = record(1, "A", 1)
        assertTrue(CollectionOps.rememberOrder(r, listOf("ludeon.rimworld"), installed, 5L) === r)
        assertTrue(CollectionOps.orderIsRemembered(r, listOf("ludeon.rimworld"), installed))
    }

    // ---- restoring from the folders ------------------------------------------------------------------------

    @Test
    fun aModThatWasDeletedFromModsComesBackFromTheFolderOfItsCollection() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val coll = File(root, "Collections").also { it.mkdirs() }
        val r = record(7, "Pack", 100, 200)
        val installed = HashMap<Long, ModEntry>()
        for (id in listOf(100L, 200L)) installed[id] = entry(modDir(mods, id.toString()), "pkg.$id")
        val sync = CollectionFolders.sync(coll, r, installed)
        assertEquals(2, sync.copied)

        FileUtil.deleteRecursive(File(mods, "100"))
        val res = CollectionFolders.restoreMissing(coll, mods, r.memberIds, installed = setOf(200L), preferred = 7)
        assertEquals(listOf(100L), res.restored)
        assertTrue(res.notFound.isEmpty())
        assertTrue(File(mods, "100/Defs/a.xml").isFile)
        assertEquals("v1", File(mods, "100/Defs/a.xml").readText())
    }

    @Test
    fun aModIsAlsoRestoredFromTheFolderOfAnotherCollection() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val coll = File(root, "Collections").also { it.mkdirs() }
        val other = record(8, "Other", 100)
        val installed = mapOf(100L to entry(modDir(mods, "100"), "pkg.100"))
        CollectionFolders.sync(coll, other, installed)
        FileUtil.deleteRecursive(File(mods, "100"))
        val res = CollectionFolders.restoreMissing(coll, mods, listOf(100L, 300L), installed = emptySet(), preferred = 7)
        assertEquals(listOf(100L), res.restored)
        assertEquals(listOf(300L), res.notFound)
    }

    @Test
    fun nothingIsRestoredForModsThatAreInstalled() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val coll = File(root, "Collections").also { it.mkdirs() }
        val res = CollectionFolders.restoreMissing(coll, mods, listOf(1L, 2L), installed = setOf(1L, 2L))
        assertTrue(res.restored.isEmpty())
        assertTrue(res.notFound.isEmpty())
    }

    @Test
    fun theWorkshopIdOfACopyIsFoundFromTheRecordFileTheIdFileOrTheName() {
        val root = tmp()
        val a = modDir(root, "my mod", manifest = "1").also {
            InstallInfo.write(it, InstallInfo.Info(4242L, "1", 1L, "t"))
        }
        assertEquals(4242L, CollectionFolders.workshopIdOf(a))
        val b = modDir(root, "other", manifest = null)
        File(b, "About/PublishedFileId.txt").writeText("999111")
        assertEquals(999111L, CollectionFolders.workshopIdOf(b))
        val c = modDir(root, "1234567", manifest = null)
        assertEquals(1234567L, CollectionFolders.workshopIdOf(c))
        assertNull(CollectionFolders.workshopIdOf(modDir(root, "plain", manifest = null)))
    }

    @Test
    fun removingACopyDeletesOnlyThatMod() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val coll = File(root, "Collections").also { it.mkdirs() }
        val r = record(7, "Pack", 100, 200)
        val installed = listOf(100L, 200L).associateWith { entry(modDir(mods, it.toString()), "pkg.$it") }
        CollectionFolders.sync(coll, r, installed)
        assertTrue(CollectionFolders.removeCopy(coll, r, 100))
        val folder = CollectionFolders.findFolder(coll, 7)!!
        assertFalse(File(folder, "Mods/100").exists())
        assertTrue(File(folder, "Mods/200").isDirectory)
        assertTrue(File(mods, "100").isDirectory) // the Mods folder is never touched
    }

    @Test
    fun aRenamedCollectionGetsItsFolderRenamed() {
        val root = tmp()
        val coll = File(root, "Collections").also { it.mkdirs() }
        val r = record(-5, "Old name", 1)
        val folder = CollectionFolders.ensureFolder(coll, r)!!
        assertEquals("Old name", folder.name)
        val renamed = r.copy(title = "New name")
        assertTrue(CollectionFolders.renameFolder(coll, renamed))
        assertEquals("New name", CollectionFolders.findFolder(coll, -5)!!.name)
        // a taken name: the folder keeps its old one, and is still found by its marker
        File(coll, "Taken").mkdirs()
        assertFalse(CollectionFolders.renameFolder(coll, renamed.copy(title = "Taken")))
        assertNotNull(CollectionFolders.findFolder(coll, -5))
    }

    // ---- copying is safe -----------------------------------------------------------------------------------

    @Test
    fun aCancelledCopyLeavesNothingHalfDoneAndTheOldCopyAsItWas() {
        val root = tmp()
        val src = modDir(root, "src", manifest = "2", body = "new")
        val mods = File(root, "dst").also { it.mkdirs() }
        val old = modDir(mods, "src", manifest = "1", body = "old")
        val control = JobControl()
        control.cancel()
        try {
            CollectionFolders.copyMod(src, mods, control)
            throw AssertionError("should have been cancelled")
        } catch (e: JobCancelled) {
            // expected
        }
        assertEquals("old", File(old, "Defs/a.xml").readText())
        assertEquals(listOf("src"), mods.list()!!.toList())
    }

    @Test
    fun aCopyIsChangedOnlyWhenItIsComplete() {
        val root = tmp()
        val src = modDir(root, "src", manifest = "2", body = "new")
        val mods = File(root, "dst").also { it.mkdirs() }
        modDir(mods, "src", manifest = "1", body = "old")
        assertEquals(CopyOutcome.COPIED, CollectionFolders.copyMod(src, mods))
        assertEquals("new", File(mods, "src/Defs/a.xml").readText())
        assertEquals(listOf("src"), mods.list()!!.toList())
        assertEquals(CopyOutcome.UP_TO_DATE, CollectionFolders.copyMod(src, mods))
    }

    @Test
    fun whatACutShortCopyLeftBehindIsCleanedUp() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        File(mods, ".copying-half/Defs").mkdirs()
        File(mods, ".copying-half/Defs/x.xml").writeText("x")
        // the swap was cut after the old copy was moved aside and before the new one was in place
        File(mods, ".old-lost/About").mkdirs()
        File(mods, ".old-lost/About/About.xml").writeText("<ModMetaData/>")
        // an old copy whose mod is there again is just removed
        File(mods, ".old-fine").mkdirs()
        File(mods, "fine").mkdirs()
        assertEquals(3, CollectionFolders.sweepLeftovers(mods))
        assertFalse(File(mods, ".copying-half").exists())
        assertTrue(File(mods, "lost/About/About.xml").isFile)
        assertFalse(File(mods, ".old-fine").exists())
        assertTrue(File(mods, "fine").isDirectory)
    }

    @Test
    fun theProgressOfASyncIsReported() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val coll = File(root, "Collections").also { it.mkdirs() }
        val r = record(7, "Pack", 100, 200, 300)
        val installed = listOf(100L, 200L, 300L).associateWith { entry(modDir(mods, it.toString()), "pkg.$it") }
        val seen = ArrayList<JobProgress>()
        CollectionFolders.sync(coll, r, installed, null, JobControl { seen.add(it) })
        assertEquals(0, seen.first().done)
        assertEquals(3, seen.last().done)
        assertEquals(3, seen.last().total)
        assertEquals(1.0, seen.last().fraction.toDouble(), 0.001)
    }

    // ---- the recycle bin -----------------------------------------------------------------------------------

    @Test
    fun aDeletedModGoesToTheBinAndComesBack() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val trash = Trash(File(root, "Trash"))
        val mod = modDir(mods, "12345")
        val e = trash.moveIn(mod, "Cool mod", 12345L, 1000L)!!
        assertFalse(mod.exists())
        assertEquals("Cool mod", e.name)
        assertEquals(1, trash.list().size)
        assertTrue(trash.size() > 0)
        val listed = trash.list().first()
        assertEquals("12345", listed.folderName)
        assertEquals(12345L, listed.workshopId)

        val back = trash.restore(listed, mods)!!
        assertEquals("12345", back.name)
        assertEquals("v1", File(back, "Defs/a.xml").readText())
        assertTrue(trash.list().isEmpty())
    }

    @Test
    fun aRestoredModNeverReplacesAFolderThatIsThereNow() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val trash = Trash(File(root, "Trash"))
        val e = trash.moveIn(modDir(mods, "m", body = "old"), "M", null, 1L)!!
        modDir(mods, "m", body = "new")
        val back = trash.restore(trash.list().first(), mods)!!
        assertEquals("m (restored)", back.name)
        assertEquals("new", File(mods, "m/Defs/a.xml").readText())
        assertEquals("old", File(back, "Defs/a.xml").readText())
        assertNotNull(e)
    }

    @Test
    fun theSameModCanBeDeletedTwiceAndTheNewestIsListedFirst() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val trash = Trash(File(root, "Trash"))
        trash.moveIn(modDir(mods, "m", body = "one"), "M", null, 1000L)!!
        trash.moveIn(modDir(mods, "m", body = "two"), "M", null, 1000L)!!
        trash.moveIn(modDir(mods, "z", body = "three"), "Z", null, 2000L)!!
        val list = trash.list()
        assertEquals(3, list.size)
        assertEquals("Z", list.first().name)
    }

    @Test
    fun theBinIsEmptiedOnlyWhenAsked() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val trash = Trash(File(root, "Trash"))
        val a = trash.moveIn(modDir(mods, "a"), "A", null, 1L)!!
        trash.moveIn(modDir(mods, "b"), "B", null, 2L)!!
        assertTrue(trash.delete(trash.list().first { it.id == a.id }))
        assertEquals(1, trash.list().size)
        assertEquals(0, trash.empty())
        assertTrue(trash.list().isEmpty())
        assertEquals(0L, trash.size())
    }

    @Test
    fun aFolderThatIsNotThereCannotBeMovedAndNothingChanges() {
        val root = tmp()
        val trash = Trash(File(root, "Trash"))
        assertNull(trash.moveIn(File(root, "nope"), "N", null, 1L))
        assertTrue(trash.list().isEmpty())
    }

    // ---- ZIP export ----------------------------------------------------------------------------------------

    @Test
    fun theZipHasTheModFoldersAtItsTopAndNothingOfRimpyDroid() {
        val root = tmp()
        val a = modDir(root, "ModA")
        val b = modDir(root, "ModB", body = "bb")
        val out = File(root, "Exports")
        val res = ZipExport.export(listOf(a, b), out, "Convergence - era")
        assertEquals(1, res.files.size)
        assertEquals("Convergence - era.zip", res.files[0].name)
        assertEquals(2, res.mods)
        ZipFile(res.files[0]).use { z ->
            val names = z.entries().toList().map { it.name }.sorted()
            assertEquals(
                listOf("ModA/About/About.xml", "ModA/Defs/a.xml", "ModB/About/About.xml", "ModB/Defs/a.xml"),
                names,
            )
            assertEquals("bb", z.getInputStream(z.getEntry("ModB/Defs/a.xml")).readBytes().toString(Charsets.UTF_8))
        }
        assertEquals(listOf("Convergence - era.zip"), out.list()!!.toList())
    }

    @Test
    fun aBigCollectionIsSplitByWholeMods() {
        val m = (1..5).map { File("m$it") }
        val sizes = m.associateWith { 10 to 100L }
        val parts = ZipExport.plan(m, sizes, maxEntries = 25, maxBytes = 10_000)
        assertEquals(listOf(2, 2, 1), parts.map { it.size })
        val byBytes = ZipExport.plan(m, sizes, maxEntries = 1000, maxBytes = 250)
        assertEquals(listOf(2, 2, 1), byBytes.map { it.size })
        // a mod that is over the limit alone gets a part of its own
        val huge = ZipExport.plan(listOf(File("a"), File("big"), File("c")), mapOf(File("a") to (1 to 1L), File("big") to (100 to 1L), File("c") to (1 to 1L)), maxEntries = 10, maxBytes = 1000)
        assertEquals(listOf(1, 1, 1), huge.map { it.size })
        assertEquals(emptyList<List<File>>(), ZipExport.plan(emptyList(), emptyMap()))
    }

    @Test
    fun severalPartsAreNamedAndOldPartsOfTheSameCollectionAreReplaced() {
        assertEquals("X.zip", ZipExport.fileName("X", 1, 1))
        assertEquals("X - part 2 of 3.zip", ZipExport.fileName("X", 2, 3))
        assertEquals("a_b.zip", ZipExport.fileName("a:b", 1, 1))
        val root = tmp()
        val a = modDir(root, "ModA")
        val out = File(root, "Exports").also { it.mkdirs() }
        File(out, "Pack - part 1 of 3.zip").writeText("old")
        File(out, "Pack - part 3 of 3.zip").writeText("old")
        File(out, "Pack extra.zip").writeText("mine")
        File(out, "notes.txt").writeText("mine")
        ZipExport.export(listOf(a), out, "Pack")
        assertEquals(listOf("Pack extra.zip", "Pack.zip", "notes.txt"), out.list()!!.sorted())
    }

    @Test
    fun aCancelledExportLeavesNoZipAndKeepsTheOldOne() {
        val root = tmp()
        val a = modDir(root, "ModA")
        val out = File(root, "Exports").also { it.mkdirs() }
        File(out, "Pack.zip").writeText("old")
        val control = JobControl()
        control.cancel()
        try {
            ZipExport.export(listOf(a), out, "Pack", control)
            throw AssertionError("should have been cancelled")
        } catch (e: JobCancelled) {
            // expected
        }
        assertEquals(listOf("Pack.zip"), out.list()!!.toList())
        assertEquals("old", File(out, "Pack.zip").readText())
    }

    @Test
    fun nothingToPackIsAnErrorNotAnEmptyZip() {
        val root = tmp()
        try {
            ZipExport.export(listOf(File(root, "missing")), File(root, "out"), "P")
            throw AssertionError("should have failed")
        } catch (e: java.io.IOException) {
            // expected
        }
    }

    // ---- comparing load orders -----------------------------------------------------------------------------

    private fun e(vararg keys: String) = keys.map { CompareEntry("pk:$it", it.uppercase()) }

    @Test
    fun equalOrdersAreIdentical() {
        val d = OrderCompare.compare(e("a", "b", "c"), e("a", "b", "c"))
        assertTrue(d.identical)
        assertEquals(3, d.sameCount)
    }

    @Test
    fun modsOnlyOneOrderHasAreListed() {
        val d = OrderCompare.compare(e("a", "b", "c"), e("a", "c", "d"))
        assertEquals(listOf("B"), d.onlyFirst.map { it.name })
        assertEquals(listOf("D"), d.onlySecond.map { it.name })
        assertTrue(d.moved.isEmpty())
        assertEquals(2, d.sameCount)
        assertFalse(d.identical)
    }

    @Test
    fun oneModThatMovedIsTheOnlyOneReported() {
        // c jumped from the end to the front: the others kept their order, so only c is "moved"
        val d = OrderCompare.compare(e("a", "b", "c"), e("c", "a", "b"))
        assertEquals(listOf("C"), d.moved.map { it.entry.name })
        assertEquals(3, d.moved[0].from)
        assertEquals(1, d.moved[0].to)
        assertEquals(2, d.sameCount)
    }

    @Test
    fun aMoveIsCountedAgainstTheOtherModsNotAgainstTheNumbers() {
        // a mod only the first one has shifts every position after it, but nothing has moved
        val d = OrderCompare.compare(e("x", "a", "b", "c"), e("a", "b", "c"))
        assertTrue(d.moved.isEmpty())
        assertEquals(listOf("X"), d.onlyFirst.map { it.name })
    }

    @Test
    fun aReversedOrderMovesAllButOne() {
        val d = OrderCompare.compare(e("a", "b", "c", "d"), e("d", "c", "b", "a"))
        assertEquals(3, d.moved.size)
        assertEquals(1, d.sameCount)
    }

    @Test
    fun aModListedTwiceCountsOnce() {
        val d = OrderCompare.compare(e("a", "a", "b"), e("a", "b"))
        assertTrue(d.identical)
    }

    @Test
    fun emptyOrdersAreFine() {
        assertTrue(OrderCompare.compare(emptyList(), emptyList()).identical)
        val d = OrderCompare.compare(emptyList(), e("a"))
        assertEquals(1, d.onlySecond.size)
    }

    @Test
    fun theSameModIsRecognisedByItsWorkshopIdWhateverTheListKnowsItBy() {
        val root = tmp()
        val mod = entry(modDir(root, "555"), "author.mod")
        val installed = listOf(mod)
        val active = OrderCompare.fromActive(listOf("ludeon.rimworld", "author.mod"), installed)
        val list = ModList("L", listOf(ListEntry("", "Name", 555L)), null, 1L)
        val fromList = OrderCompare.fromList(list, installed)
        val record = record(1, "C", 555)
        assertEquals("ws:555", active[1].key)
        assertEquals("ws:555", fromList[0].key)
        assertEquals("ws:555", OrderCompare.fromCollection(record)[0].key)
        assertTrue(OrderCompare.compare(OrderCompare.withoutOfficial(active), fromList).identical)
    }

    @Test
    fun coreAndTheDlcCanBeLeftOut() {
        val list = listOf(CompareEntry("pk:ludeon.rimworld", "Core"), CompareEntry("pk:ludeon.rimworld.royalty", "Royalty"), CompareEntry("pk:a.b", "AB"))
        assertEquals(listOf("pk:a.b"), OrderCompare.withoutOfficial(list).map { it.key })
    }

    @Test
    fun aCollectionIsComparedInItsRememberedOrder() {
        val r = record(1, "C", 1, 2, 3, order = listOf(3L, 2L, 1L))
        assertEquals(listOf("ws:3", "ws:2", "ws:1"), OrderCompare.fromCollection(r).map { it.key })
    }

    // ---- latest additions ----------------------------------------------------------------------------------

    @Test
    fun theFoldersThatWereBroughtBackAreNamedSoTheyCanBeScannedAtOnce() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val coll = File(root, "Collections").also { it.mkdirs() }
        val r = record(7, "Pack", 100, 200)
        val installed = HashMap<Long, ModEntry>()
        for (id in listOf(100L, 200L)) installed[id] = entry(modDir(mods, id.toString()), "pkg.$id")
        CollectionFolders.sync(coll, r, installed)
        FileUtil.deleteRecursive(File(mods, "100"))
        FileUtil.deleteRecursive(File(mods, "200"))
        val res = CollectionFolders.restoreMissing(coll, mods, r.memberIds, installed = emptySet(), preferred = 7)
        assertEquals(2, res.restoredDirs.size)
        assertTrue(res.restoredDirs.all { it.isDirectory && it.parentFile == mods })
        assertEquals(setOf("100", "200"), res.restoredDirs.map { it.name }.toSet())
        assertEquals(0, res.problems)
    }

    @Test
    fun problemsAreTheModsThatHadNoRoomOrFailed() {
        assertEquals(5, FolderRestore(noSpace = 2, failed = 3).problems)
        assertEquals(0, FolderRestore().problems)
    }

    @Test
    fun availableListsOnlyWhatTheFoldersReallyHold() {
        val root = tmp()
        val mods = File(root, "Mods").also { it.mkdirs() }
        val coll = File(root, "Collections").also { it.mkdirs() }
        assertTrue(CollectionFolders.available(coll, listOf(100L)).isEmpty())
        val a = record(7, "A", 100, 200)
        val b = record(8, "B", 300)
        val installed = HashMap<Long, ModEntry>()
        for (id in listOf(100L, 200L, 300L)) installed[id] = entry(modDir(mods, id.toString()), "pkg.$id")
        CollectionFolders.sync(coll, a, installed)
        CollectionFolders.sync(coll, b, installed)
        assertEquals(setOf(100L, 300L), CollectionFolders.available(coll, listOf(100L, 300L, 999L)))
        assertTrue(CollectionFolders.available(coll, emptyList()).isEmpty())
    }

    @Test
    fun aStageOfAJobShowsItsPartOfTheWholeBar() {
        val seen = ArrayList<JobProgress>()
        val job = JobControl { seen.add(it) }
        val first = job.stage(0f, 0.5f)
        val second = job.stage(0.5f, 1f)
        first.report(5, 10, "a")
        second.report(0, 10, "b")
        second.report(10, 10, "b")
        assertEquals(0.25, seen[0].fraction.toDouble(), 0.001)
        assertEquals(0.5, seen[1].fraction.toDouble(), 0.001)
        assertEquals(1.0, seen[2].fraction.toDouble(), 0.001)
        assertEquals("a", seen[0].label)
    }

    @Test
    fun cancellingAJobAlsoStopsItsStagesButNotTheOtherWayRound() {
        val job = JobControl()
        val stage = job.stage(0f, 1f)
        assertFalse(stage.cancelled)
        stage.cancel()
        assertTrue(stage.cancelled)
        assertFalse(job.cancelled)
        val job2 = JobControl()
        val stage2 = job2.stage(0f, 0.5f)
        job2.cancel()
        assertTrue(stage2.cancelled)
        var stopped = false
        try { stage2.check() } catch (e: JobCancelled) { stopped = true }
        assertTrue(stopped)
    }
}
