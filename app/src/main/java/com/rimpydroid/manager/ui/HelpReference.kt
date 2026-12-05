package com.rimpydroid.manager.ui

/** One line of the help: a name (as written on the screen, or a short description) and what it does. */
internal class HelpTopic(val id: Int, val title: String, val body: String, val group: String = "")

/** A title that names buttons ("Enable / Disable"): each name is translated like the button it names. */
private fun lbl(names: String): String = names.split(" / ").joinToString(" / ") { tr(it) }

/**
 * Every tab, button, menu item and setting of the app, group by group. Names that the screen itself writes in English
 * (the screens that are not translated yet) are written as they appear there, so that they can be found on the screen.
 */
internal fun helpReference(): List<HelpTopic> {
    val out = ArrayList<HelpTopic>()
    var next = 100
    fun group(name: String, vararg entries: Pair<String, String>) {
        for ((title, body) in entries) out.add(HelpTopic(next++, title, body, name))
    }

    group(
        tr("The four tabs"),
        tr("Mods") to tr("Your installed mods and the load order. Switch, search, sort, fix."),
        tr("Workshop") to tr("Find mods on the Steam Workshop and download them."),
        tr("Lists") to tr("Saved load orders to apply, share or import."),
        tr("Settings") to tr("Folders, downloads, language, look and maintenance."),
    )
    group(
        tr("Mods tab: top bar"),
        tr("Save") to tr("Writes ModsConfig.xml. Appears only when automatic saving is off."),
        tr("Search") to tr("The magnifier opens a search field in place of the title and filters the list as you type. The .* button offers ready patterns: starts with, ends with, exact match or any word. The arrow closes it."),
        tr("Filter") to tr("Shows only the mods of one collection and chooses the order: load order, name or size. A dot on the button means a filter is on; the chips under the tabs take it off again."),
        tr("Sort") to tr("Orders the active mods using their own rules and the community rules."),
        tr("More") to tr("Opens the menu of actions below."),
        tr("Problems ({0})", "N") to tr("Shows missing mods, wrong order and incompatibilities, with fixes."),
        tr("Check for updates") to tr("Asks Steam for newer versions. Update all then downloads them (changed files only)."),
        tr("Fix problems automatically") to tr("Enables needed mods, removes gone ones and sorts the list."),
        tr("Clean up mods…") to tr("Delete or disable incompatible, inactive and duplicate mods, after a preview."),
        tr("Reload from disk") to tr("Reads the Mods folder and ModsConfig.xml again."),
        tr("Reset to Core and DLC") to tr("Starts the load order again with only the game's own content."),
        tr("ModsConfig.xml backups") to tr("Opens saved copies of ModsConfig.xml to go back to."),
    )
    group(
        tr("Mods tab: the list"),
        lbl("Active / Inactive") to tr("Active: mods in the load order, numbered. Inactive: installed mods that are off."),
        tr("Mod row") to tr("Tap to open the mod's page. The number is its place in the load order."),
        tr("Switch and Remove") to tr("The switch turns a mod on or off. Remove drops an entry of a mod that is gone."),
        tr("Tags and warning sign") to tr("Labels show where a mod comes from and what needs attention. The triangle marks a problem."),
        tr("Error and warning counts") to tr("Tap them to open the Problems page."),
        tr("Notices at the top") to tr("Banners with one-tap buttons such as Enable, Update all, Fetch (records versions for update checks) and Save."),
        tr("Select several mods") to tr("Press and hold a mod, then tick more. The bar at the top enables, disables, moves, adds to a collection or deletes all the ticked mods."),
        tr("Drag handle") to tr("Drag the three lines on an enabled mod to move it. It works when the list is ordered by load order, with no search or filter."),
        tr("Swipe a mod") to tr("Swipe a row sideways to show Disable (or Enable), then tap that button to switch the mod. A swipe alone never switches a mod."),
        lbl("Undo / Redo / Back to ModsConfig.xml") to tr("Undo and Redo step through your changes to the load order. Back to ModsConfig.xml returns to the list that is in the file."),
    )
    group(
        tr("A mod's page"),
        lbl("Enable / Disable") to tr("Switches the mod on or off."),
        lbl("Update / Re-download") to tr("Update gets the newer version. Re-download repairs the mod."),
        lbl("Open on Steam") to tr("Opens the mod's Workshop page."),
        lbl("To top / Up / Down / To bottom / Move after… / Move before…") to tr("Move the mod in the load order (enabled mods only)."),
        lbl("Problems / Requires") to tr("What is wrong with the mod, and the mods it needs: Enable or Download them."),
        lbl("Details") to tr("Package id, versions, folder, size, link and description."),
        tr("Required by") to tr("The enabled mods that need this one. Turning it off or deleting it offers to turn those off too."),
        lbl("Hold back updates") to tr("Keeps the mod at the version it has: it is not offered as an update any more. The change notes show what a newer version changes."),
        lbl("Ignore / Show again") to tr("On a problem, Ignore hides that warning for that mod only. Show again brings it back."),
        lbl("Delete mod folder…") to tr("Deletes the mod from your phone after you confirm. This cannot be undone."),
    )
    group(
        tr("Problems page"),
        lbl("Fix automatically") to tr("Applies all safe fixes at once. Download missing fetches mods that have a Workshop link."),
        tr("Buttons on a problem") to tr("Each problem has one button: Enable, Sort load order, Remove from list, Disable or Download."),
        lbl("Errors / Warnings / Notes") to tr("Errors need fixing, warnings are likely trouble, notes are hints."),
        lbl("Sorting notes") to tr("Shown when mods' rules contradict each other. The sorter followed the mods' own rules."),
        tr("Hidden problems") to tr("The warnings you ignored. Show all again brings every one of them back."),
    )
    group(
        tr("Clean up mods"),
        lbl("Incompatible with your game version") to tr("Mods made only for other RimWorld versions. Delete removes them, Disable switches them off."),
        lbl("Inactive mods") to tr("Installed but not in the load order. Core and DLC are never deleted."),
        lbl("Duplicate copies") to tr("Extra copies in other folders. The copy the app uses stays."),
    )
    group(
        tr("Workshop tab"),
        lbl("Search mods by name, or paste Workshop links") to tr("Type a mod name, or paste Workshop or collection links, then tap the magnifier."),
        tr("Browse") to tr("Opens the Steam Workshop inside the app like a browser, with Download buttons."),
        tr("Refresh") to tr("Runs the search again."),
        lbl("Sort / Collections / Any version") to tr("Sort chooses the order. Collections shows collections. Version buttons show mods for that RimWorld version."),
        lbl("Download / Update / Re-download / Installed") to tr("Download gets a mod, Update a newer version, Re-download repairs. Installed: already here."),
        lbl("Show mods / Steam page / Cancel / Load more") to tr("Show mods opens a collection, Steam page opens Steam, Cancel stops a download, Load more adds results."),
        lbl("Downloads") to tr("Cancel all stops everything, Retry failed tries again, Clear finished tidies the list."),
        tr("Progress bar above the tabs") to tr("Shows all downloads. Tap it to open the Workshop tab."),
        tr("Recent searches") to tr("Your last searches show under the search bar. Tap one to run it again, or its cross to forget it."),
        tr("Share a link to the app") to tr("Share a Workshop or collection link to RimpyDroid from the browser or from Steam. It opens here with a Download button."),
        tr("Size check and resuming") to tr("Before a big download the app says how much it is and how much room is free. A download that stops when the network drops goes on by itself."),
    )
    group(
        tr("Browse page"),
        tr("Popular") + ", " + tr("Newest") + ", " + tr("Collections") to tr("Jump to those lists of the Workshop."),
        tr("Download") to tr("Under every mod and on a mod's page: gets that mod, or a whole collection."),
        tr("Back") + ", " + tr("Refresh") to tr("Back goes to the previous page, then closes the browser. Refresh reloads the page."),
    )
    group(
        tr("Lists tab"),
        lbl("Save current…") to tr("Saves the load order as a named list."),
        lbl("Import…") to tr("Pastes or opens a list from RimPy, RimSort, this app, ModsConfig.xml or Workshop links."),
        tr("A saved list") to tr("Tap it to see its actions: Apply list, Download missing then apply, Replace with current order, Share, Copy, Rename, Delete."),
        lbl("Apply list") to tr("Switches on the list's installed mods in its order. You can undo it."),
        lbl("Share / Copy / Rename / Delete") to tr("Share and Copy send the list out, Rename renames it, Delete removes it but not your mods."),
        lbl("Check a save file…") to tr("Reads a RimWorld save (.rws): the mods it was made with, the missing ones and the extra ones. One tap makes a list or a collection from it and downloads the missing mods."),
        lbl("Install mods from a ZIP…") to tr("Unpacks a ZIP of mods into your Mods folder, for example one made by Make ZIP or taken from GitHub. Unsafe files are skipped."),
    )
    group(
        tr("ModsConfig.xml backups"),
        lbl("Load / Delete") to tr("Load takes that backup's load order (you can undo it). Delete removes the backup."),
    )
    group(
        tr("Settings"),
        tr("File access") to tr("RimpyDroid needs All files access to read and write your mods and load order."),
        tr("Where your files live") to tr("Settings, Storage: use the RimpyDroid folder (Download/RimpyDroid), your RimWorld folder, or a RimpyDroid folder made somewhere else. You can switch at any time."),
        tr("RimWorld folder") + ", " + tr("Mods folder") + ", ModsConfig.xml" to tr("Choose… sets one by hand, Clear goes back to the default."),
        tr("RimWorld version") to tr("Used to spot mods made for another version. Not needed when a RimWorld folder is chosen."),
        tr("Backups and lists") to tr("Lists are copied to Download/RimpyDroid/Lists. ModsConfig backups sit next to ModsConfig.xml. Both survive removing the app."),
        tr("Save changes automatically") to tr("A moment after every change. A backup of the old file is kept."),
        tr("Keep the current order when sorting") to tr("Mods without a rule stay where they are instead of being sorted by name."),
        tr("Check for mod updates on start") to tr("Asks Steam which of your Workshop mods changed."),
        tr("Update all in the notification") to tr("The notification of the daily check has an Update all button. It opens the app and downloads the updates, except for the mods you hold back."),
        tr("Mods downloaded at the same time") + " / " + tr("Download connections") to tr("Mods at once: 1 to 5. Connections: 2 to 16. Use fewer on weak Wi-Fi. Reset to defaults gives 5 and 16."),
        tr("Language") to tr("Chooses the language of the app. Automatic follows the phone."),
        tr("Text size") to tr("Makes the text of the whole app smaller or larger."),
        tr("Offer Workshop links from the clipboard") to tr("When you copy a Workshop link and open the app, it offers to open that link."),
        tr("Biggest mods") to tr("In Storage: the biggest mods with a Delete button."),
        tr("App icon shortcuts") to tr("Press and hold the app icon on the home screen for the Workshop, Collections and Lists tabs and for Check for updates."),
        tr("White") + ", " + tr("Black") + ", " + tr("Follow system") to tr("Chooses the theme: white, black or the phone's setting."),
        tr("Accent colour") to tr("White and black. The black can be any colour."),
        tr("Community sorting rules") to tr("From the RimSort community database. Tells the sorter which mods need a special place."),
        tr("Rescan mods") to tr("Reads the Mods folder and ModsConfig.xml again."),
        tr("View log") + ", " + tr("Last crash") to tr("Copy or Share the log or crash report when you ask for help. Clear and Delete remove them."),
        tr("The (?) button") to tr("Opens this help. Show the welcome guide again replays the first steps."),
    )
    group(
        tr("Choosing a folder"),
        lbl("Use this folder") to tr("Picks the folder you are in. Tap a folder to open it, Up to go back."),
        lbl("Find automatically") to tr("Searches your phone for RimWorld, Mods or ModsConfig.xml. Use picks a result."),
    )
    group(
        tr("Welcome guide"),
        tr("Skip") + ", " + tr("Back") + ", " + tr("Next") + ", " + tr("Start") to tr("Skip closes the guide, Back and Next move between steps, Start finishes it."),
    )
    return out
}
