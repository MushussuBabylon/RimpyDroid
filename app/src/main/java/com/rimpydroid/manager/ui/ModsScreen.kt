package com.rimpydroid.manager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.AppConfig
import com.rimpydroid.manager.core.CollectionOps
import com.rimpydroid.manager.core.CollectionRecord
import com.rimpydroid.manager.core.FileUtil
import com.rimpydroid.manager.core.GameVersion
import com.rimpydroid.manager.core.ModRow
import com.rimpydroid.manager.core.ModSearch
import com.rimpydroid.manager.core.ModSizes
import com.rimpydroid.manager.core.ModSort
import com.rimpydroid.manager.core.RegexPreset
import com.rimpydroid.manager.core.ModelOps
import com.rimpydroid.manager.core.ModsZip
import com.rimpydroid.manager.core.Severity
import com.rimpydroid.manager.core.SupportedVersions
import com.rimpydroid.manager.core.UpdateState
import com.rimpydroid.manager.service.JobKind

/** The "Mods" tab: the load order, search, banners for things that need attention. */
@Composable
fun ModsScreen(vm: AppViewModel, padding: PaddingValues, onGrantStorage: () -> Unit) {
    val lib by vm.library.collectAsState()
    val cfg by vm.config.collectAsState()
    val hasStorage by vm.hasStorageAccess.collectAsState()
    val newMods by vm.newMods.collectAsState()
    val selection by vm.selection.collectAsState()
    val page by vm.page.collectAsState()
    val sort by vm.modSort.collectAsState()
    val sizes by vm.modSizes.collectAsState()
    val measuring by vm.sizesMeasuring.collectAsState()
    var section by rememberSaveable { mutableIntStateOf(0) }
    var hideUntracked by rememberSaveable { mutableStateOf(false) }
    // the search text and the filter are kept by the ViewModel: the buttons that open them are in the top bar of the app
    val query by vm.modQuery.collectAsState()
    val regex by vm.modRegex.collectAsState()
    val searchOpen by vm.modSearchOpen.collectAsState()
    val collectionFilter by vm.modCollectionFilter.collectAsState()
    val filterSheet by vm.modFilterSheet.collectAsState()
    val collections by vm.collections.collectAsState()
    val membership = remember(collections) { CollectionOps.membership(collections) }
    val selecting = selection.isNotEmpty()
    val haptic = LocalHapticFeedback.current

    // Back leaves the selection first (not while a page covers the tab: that page is closed first)
    BackHandler(enabled = selecting && page == Page.None) { vm.clearSelection() }
    // ... then the search field
    BackHandler(enabled = searchOpen && !selecting && page == Page.None) { vm.closeModSearch() }
    // the selection is only for this screen: leaving the tab ends it
    DisposableEffect(Unit) { onDispose { vm.clearSelection() } }
    // a ticked mod that is no longer in any list (deleted, or the list was read again) is no longer ticked
    LaunchedEffect(lib.rows) {
        if (selection.isNotEmpty()) {
            val all = HashSet<String>()
            for (r in lib.rows.active) all.add(r.key)
            for (r in lib.rows.inactive) all.add(r.key)
            val kept = selection.filter { it in all }
            if (kept.size != selection.size) vm.selectKeys(kept)
        }
    }

    Column(Modifier.padding(padding).fillMaxSize()) {
        if (!hasStorage) {
            PermissionCard(onGrantStorage)
        } else if (!cfg.hasModsDir) {
            SetupCard(vm, cfg)
        } else if (lib.loading && lib.mods.isEmpty()) {
            LoadingBlock(lib.message.ifEmpty { tr("Reading mods…") })
        } else {
            if (lib.loading || lib.checkingUpdates) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

            if (selecting) {
                SelectionBar(vm, selection.size, section, collections.filter { it.own }, cfg.dataDirFile != null && hasStorage, lib.rows)
            } else {
                SummaryLine(vm, lib.activeInstalled, lib.rows.inactive.size, lib.game, lib.errorCount, lib.warningCount)
                if (lib.undoSteps > 0 || lib.redoSteps > 0 || lib.differsFromBaseline) {
                    HistoryBar(vm, lib.undoSteps, lib.redoSteps, lib.differsFromBaseline)
                }
            }

            val error = lib.error
            if (error != null) {
                Banner(
                    tr("Could not read the mods: {0}", error),
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    TextButton(onClick = { vm.reload() }) { Text(tr("Try again")) }
                }
            }
            if (cfg.configFile == null) {
                Banner(tr("RimWorld keeps the load order in ModsConfig.xml. Choose where that file is, otherwise changes cannot be saved.")) {
                    TextButton(onClick = { vm.openPage(Page.FolderPicker(PickPurpose.CONFIG)) }) { Text(tr("Choose")) }
                }
            } else if (!lib.configRead && lib.loaded) {
                Banner(tr("There is no ModsConfig.xml at {0} yet. It is created when you change the load order.", cfg.configPath))
            }
            if (lib.dirty && !cfg.autoSave) {
                Banner(tr("You have unsaved changes.")) {
                    TextButton(onClick = { vm.save() }) { Text(tr("Save")) }
                }
            }
            FileJobsBar(vm, kind = JobKind.INSTALL)
            // the ZIP that is being made from this tab (progress and Cancel); the ZIPs of collections show on their own pages
            FileJobsBar(vm, collectionId = ModsZip.JOB_ID, kind = JobKind.EXPORT)
            val newCount = remember(lib.rows, newMods) {
                lib.rows.inactive.count { r ->
                    val w = r.mod?.workshopId
                    w != null && w in newMods && r.canToggle
                }
            }
            if (newCount > 0) {
                Banner(if (newCount == 1) tr("1 new mod was installed.") else tr("{0} new mods were installed.", newCount)) {
                    TextButton(onClick = { vm.enableNewMods(false) }) { Text(tr("Enable")) }
                    TextButton(onClick = { vm.enableNewMods(true) }) { Text(tr("Enable and sort")) }
                    TextButton(onClick = { vm.dismissNewMods() }) { Text(tr("Dismiss")) }
                }
            }
            val summary = lib.updateSummary
            if (summary.available > 0) {
                Banner(if (summary.available == 1) tr("1 mod has an update.") else tr("{0} mods have updates.", summary.available)) {
                    TextButton(onClick = { vm.updateAll(false) }) { Text(tr("Update all")) }
                }
            }
            if (summary.untracked > 0 && summary.available == 0 && !hideUntracked) {
                Banner(
                    tr(
                        "{0} Workshop mods have no version record (they were not downloaded with this app). " +
                            "Fetch them once to enable update checks. Files that are already identical are not downloaded again.",
                        summary.untracked,
                    ),
                ) {
                    TextButton(onClick = { vm.updateAll(true) }) { Text(tr("Fetch")) }
                    TextButton(onClick = { hideUntracked = true }) { Text(tr("Hide")) }
                }
            }

            val applied = collections.firstOrNull { it.id == cfg.appliedCollection }
            if (applied != null) {
                val remembered = remember(applied, lib.active, lib.workshopInstalled) {
                    CollectionOps.orderIsRemembered(applied, lib.active, lib.workshopInstalled)
                }
                if (!remembered) {
                    Banner(
                        if (CollectionOps.hasSavedOrder(applied)) {
                            tr("The order of \"{0}\" is not the one you saved. Save this one to use it the next time you apply the collection.", applied.title)
                        } else {
                            tr("\"{0}\" is applied. Put its mods in your order, then save the order: the collection uses it from now on.", applied.title)
                        },
                    ) {
                        TextButton(onClick = { vm.saveCollectionOrder(applied.id) }) { Text(tr("Save order")) }
                        TextButton(onClick = { vm.dismissAppliedCollection() }) { Text(tr("Dismiss")) }
                    }
                }
            }

            TabRow(selectedTabIndex = section) {
                Tab(selected = section == 0, onClick = { section = 0 }, text = { Text(tr("Active ({0})", lib.rows.active.size)) })
                Tab(selected = section == 1, onClick = { section = 1 }, text = { Text(tr("Inactive ({0})", lib.rows.inactive.size)) })
            }
            // a collection that was deleted meanwhile no longer filters
            val activeFilter = if (collectionFilter == 0L || collectionFilter == NO_COLLECTION || collections.any { it.id == collectionFilter }) collectionFilter else 0L
            ActiveFilters(
                collectionTitle = when (activeFilter) {
                    0L -> null
                    NO_COLLECTION -> tr("In no collection")
                    else -> collections.firstOrNull { it.id == activeFilter }?.title
                },
                sort = sort,
                onClearCollection = { vm.setModCollectionFilter(0L) },
                onClearSort = { vm.setModSort(ModSort.ORDER) },
            )

            // the search is made once for a text and a mode (the last few are kept), then used for every row; a pattern that
            // cannot be used does not narrow the list, and the note below says why
            val search = remember(query, regex, cfg.regexPreset) { ModSearch.compile(query, regex, cfg.regexPreset) }
            val found = remember(lib.rows, section, search) {
                ModSearch.filter(if (section == 0) lib.rows.active else lib.rows.inactive, search)
            }
            val rows = remember(found, activeFilter, collections, sort, sizes) {
                val base = found.rows
                val filtered = when (activeFilter) {
                    0L -> base
                    NO_COLLECTION -> base.filter { r -> r.mod?.let { CollectionOps.memberIdOf(it) }?.let { it in membership } != true }
                    else -> {
                        val members = collections.firstOrNull { it.id == activeFilter }?.memberIds?.toHashSet().orEmpty()
                        base.filter { r -> r.mod?.let { CollectionOps.memberIdOf(it) }?.let { it in members } == true }
                    }
                }
                // the sort is only this display order of the rows: the load order itself is not touched
                ModSizes.sortRows(filtered, sizes, sort)
            }
            // the ready patterns: choosing one is all that is needed, the text that is typed afterwards is just the words to find
            if (regex && searchOpen) {
                RegexPresetBar(cfg.regexPreset, onSelect = { p -> vm.updateConfig { it.copy(regexPreset = p) } })
            }
            found.error?.let { SearchProblemNote(it) }
            // the load order can be changed by dragging only when the list shows all of it, in the order of the load order
            val canReorder = section == 0 && sort == ModSort.ORDER && query.isBlank() && activeFilter == 0L && !selecting

            val activeState = rememberLazyListState()
            val inactiveState = rememberLazyListState()
            val listState = if (section == 0) activeState else inactiveState
            val reorder = rememberModReorder(listState, rows) { moved, above, below ->
                if (above != null) vm.moveAfter(moved.id, above.id) else if (below != null) vm.moveBefore(moved.id, below.id)
            }
            val shown = if (canReorder || reorder.local != null) (reorder.local ?: rows) else rows

            // the row whose Disable/Enable button is shown (a swipe shows it); only one at a time, and it is put away when the list scrolls
            var openKey by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(section, selecting) { openKey = null }
            LaunchedEffect(listState) {
                snapshotFlow { listState.isScrollInProgress }.collect { scrolling -> if (scrolling) openKey = null }
            }

            if (rows.isEmpty()) {
                val narrowed = query.isNotBlank() || activeFilter != 0L
                CenteredMessage(
                    title = if (narrowed) tr("Nothing matches") else if (section == 0) tr("No active mods") else tr("No inactive mods"),
                    text = if (narrowed) "" else if (section == 0) tr("Enable mods on the Inactive tab, or download some from the Workshop tab.") else "",
                )
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
                    items(shown, key = { it.key }) { row ->
                        val ticked = row.key in selection
                        val size = row.mod?.let { sizes[it.key] }
                        val lifted = reorder.draggingKey == row.key
                        val item: @Composable () -> Unit = {
                            ModRowItem(
                                row = row,
                                game = lib.game,
                                inCollections = row.mod?.let { CollectionOps.memberIdOf(it) }?.let { membership[it] }.orEmpty(),
                                size = size,
                                selecting = selecting,
                                ticked = ticked,
                                handle = if (canReorder && !row.missing) Modifier.dragHandle(reorder, row.key) else null,
                                onOpen = {
                                    if (selecting) vm.toggleSelected(row.key) else vm.openPage(Page.ModDetails(row.key))
                                },
                                onLongPress = {
                                    if (row.mod != null) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (selecting) vm.toggleSelected(row.key) else vm.startSelection(row.key)
                                    }
                                },
                                onToggle = { vm.toggle(row) },
                                onRemoveMissing = { vm.deactivate(row.id) },
                            )
                        }
                        val body: @Composable () -> Unit = {
                            Column {
                                item()
                                HorizontalDivider()
                            }
                        }
                        Box(Modifier.reorderItem(reorder, this, row.key)) {
                            SwipeToToggleRow(
                                active = row.active,
                                enabled = row.canToggle && !selecting && !lifted && reorder.draggingKey == null,
                                open = openKey == row.key,
                                onOpenChange = { opened -> openKey = if (opened) row.key else if (openKey == row.key) null else openKey },
                                onToggle = { vm.toggle(row) },
                                content = body,
                            )
                        }
                    }
                }
            }
        }
    }
    if (filterSheet) {
        ModFilterSheet(
            collections = collections,
            collectionFilter = collectionFilter,
            sort = sort,
            measuring = measuring,
            onCollection = { vm.setModCollectionFilter(it) },
            onSort = { vm.setModSort(it) },
            onReset = { vm.resetModFilters() },
            onDismiss = { vm.showModFilterSheet(false) },
        )
    }
}

/** What is done with the ticked mods; replaces the summary line while mods are ticked. */
@Composable
private fun SelectionBar(
    vm: AppViewModel,
    count: Int,
    section: Int,
    ownCollections: List<com.rimpydroid.manager.core.CollectionRecord>,
    canRecycle: Boolean,
    rows: com.rimpydroid.manager.core.RowSet,
) {
    var deleting by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.clearSelection() }) { Icon(Icons.Default.Close, contentDescription = tr("Cancel")) }
            Text(
                tr("{0} selected", count),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.selectKeys((if (section == 0) rows.active else rows.inactive).filter { it.mod != null }.map { it.key }) }) {
                Text(tr("Select all"))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { vm.enableSelected() }) { Text(tr("Enable")) }
            TextButton(onClick = { vm.disableSelected() }) { Text(tr("Disable")) }
            // one ZIP with the ticked mods, to install in RimDroid or another launcher; the mods themselves stay as they are
            TextButton(onClick = { vm.askZip(ZipScope.TICKED) }) { Text(tr("Make ZIP…")) }
            TextButton(onClick = { vm.moveSelected(true) }) { Text(tr("Move to top")) }
            TextButton(onClick = { vm.moveSelected(false) }) { Text(tr("Move to bottom")) }
            TextButton(onClick = { adding = true }) { Text(tr("Add to a collection…")) }
            TextButton(onClick = { deleting = true }) { Text(tr("Delete…"), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (deleting) {
        DeleteChoiceDialog(
            title = if (count == 1) tr("Delete 1 mod?") else tr("Delete {0} mods?", count),
            canRecycle = canRecycle,
            onChoose = { permanent ->
                deleting = false
                vm.deleteSelected(permanent)
            },
            onDismiss = { deleting = false },
        ) {
            Text(tr("The folders of the ticked mods and everything in them are taken out of the Mods folder. Core and the DLC are not touched."), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (adding) {
        AddManyToCollectionDialog(
            count = count,
            own = ownCollections,
            onPick = { id ->
                adding = false
                vm.addSelectedToCollection(id)
            },
            onNew = { title ->
                adding = false
                vm.newCollectionFromSelected(title)
            },
            onDismiss = { adding = false },
        )
    }
}

/** Undo, Redo and "back to what ModsConfig.xml has" for the load order. */
@Composable
private fun HistoryBar(vm: AppViewModel, undo: Int, redo: Int, differs: Boolean) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = { vm.undo() }, enabled = undo > 0) { Text(if (undo > 1) tr("Undo ({0})", undo) else tr("Undo")) }
        TextButton(onClick = { vm.redo() }, enabled = redo > 0) { Text(if (redo > 1) tr("Redo ({0})", redo) else tr("Redo")) }
        TextButton(
            onClick = { vm.previewHistory(if (undo > 0) HistoryKind.UNDO else HistoryKind.REDO) },
            enabled = undo > 0 || redo > 0,
        ) { Text(tr("Preview")) }
        TextButton(onClick = { vm.restoreFromConfigFile() }, enabled = differs) { Text(tr("Back to ModsConfig.xml")) }
    }
}

/**
 * The ready patterns of the "Regex" button: a chip for each, with its sign (`^`, `$` ...) and what it does in two words,
 * and one line below that says what the chosen one finds. The text typed in the field is searched as plain text; the pattern
 * itself is made by [RegexPreset.pattern]. The chosen preset is kept, so the next search starts with it.
 */
@Composable
private fun RegexPresetBar(selected: RegexPreset, onSelect: (RegexPreset) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (preset in RegexPreset.values()) {
                FilterChip(
                    selected = preset == selected,
                    onClick = { onSelect(preset) },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            // a sign such as ^ or $ means nothing when it is read aloud: a screen reader says the words only
                            Text(
                                preset.symbol,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            Text(tr(preset.label))
                        }
                    },
                )
            }
        }
        Text(
            tr(selected.hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

/** Says why the regular expression of the search field is not used. Every mod is shown meanwhile; a screen reader reads the note when it appears. */
@Composable
private fun SearchProblemNote(text: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        Text(
            tr("All the mods are shown until the pattern is fixed."),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The filters that are on, as chips that take them off again; nothing is drawn while no filter is on. */
@Composable
private fun ActiveFilters(collectionTitle: String?, sort: ModSort, onClearCollection: () -> Unit, onClearSort: () -> Unit) {
    if (collectionTitle == null && sort == ModSort.ORDER) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (collectionTitle != null) {
            FilterChip(
                selected = true,
                onClick = onClearCollection,
                label = { Text(collectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
        }
        if (sort != ModSort.ORDER) {
            FilterChip(
                selected = true,
                onClick = onClearSort,
                label = { Text(tr("Order by") + ": " + tr(sort.label)) },
                trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
        }
    }
}

/** The sheet of the Filter button: which collection to show, and "Order by" (the load order, the name or the size on the phone). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModFilterSheet(
    collections: List<CollectionRecord>,
    collectionFilter: Long,
    sort: ModSort,
    measuring: Boolean,
    onCollection: (Long) -> Unit,
    onSort: (ModSort) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Filter"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onReset, enabled = collectionFilter != 0L || sort != ModSort.ORDER) { Text(tr("Reset")) }
            }
            if (collections.isNotEmpty()) {
                Text(
                    tr("Collection"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = collectionFilter == 0L, onClick = { onCollection(0L) }, label = { Text(tr("All mods")) })
                    for (c in collections) {
                        FilterChip(
                            selected = collectionFilter == c.id,
                            onClick = { onCollection(if (collectionFilter == c.id) 0L else c.id) },
                            label = { Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                    FilterChip(
                        selected = collectionFilter == NO_COLLECTION,
                        onClick = { onCollection(if (collectionFilter == NO_COLLECTION) 0L else NO_COLLECTION) },
                        label = { Text(tr("In no collection")) },
                    )
                }
            }
            Text(
                tr("Order by"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (s in ModSort.values()) {
                    FilterChip(
                        selected = sort == s,
                        onClick = { onSort(s) },
                        label = { Text(tr(s.label) + if (s == ModSort.SIZE && sort == s && measuring) " …" else "") },
                    )
                }
            }
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(top = 20.dp)) { Text(tr("Done")) }
        }
    }
}

@Composable
private fun SummaryLine(vm: AppViewModel, active: Int, inactive: Int, game: GameVersion?, errors: Int, warnings: Int) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val text = tr("{0} active, {1} inactive", active, inactive) + if (game != null) " · RimWorld ${game.short}" else ""
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (errors > 0) {
            Box(Modifier.clip(RoundedCornerShape(4.dp)).clickable { vm.openPage(Page.Issues) }) {
                Tag(if (errors == 1) tr("1 error") else tr("{0} errors", errors), MaterialTheme.colorScheme.error)
            }
        }
        if (warnings > 0) {
            Box(Modifier.clip(RoundedCornerShape(4.dp)).clickable { vm.openPage(Page.Issues) }) {
                Tag(if (warnings == 1) tr("1 warning") else tr("{0} warnings", warnings), warningColor())
            }
        }
    }
}

@Composable
private fun PermissionCard(onGrant: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(20.dp)) {
        Text(tr("Allow access to files"), style = MaterialTheme.typography.titleLarge)
        Text(
            tr("RimpyDroid reads and writes the RimWorld folder on your phone (Mods folder and ModsConfig.xml). " +
                "Android calls this permission \"All files access\"."),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp),
        )
        Button(onClick = onGrant, modifier = Modifier.padding(top = 16.dp)) { Text(tr("Allow access")) }
    }
}

@Composable
private fun SetupCard(vm: AppViewModel, cfg: AppConfig) {
    Column(Modifier.fillMaxWidth().padding(20.dp)) {
        Text(tr("Set up"), style = MaterialTheme.typography.titleLarge)
        Text(
            tr("Choose the RimWorld folder that Winlator or RimDroid uses: the folder that contains \"Data\" and \"Mods\". " +
                "Mods you download here go into its Mods folder."),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp),
        )
        Button(
            onClick = { vm.openPage(Page.FolderPicker(PickPurpose.GAME_DIR)) },
            modifier = Modifier.padding(top = 16.dp),
        ) { Text(tr("Choose RimWorld folder")) }
        if (cfg.gameDir.isNotEmpty()) {
            Text(
                tr("Chosen: {0}", cfg.gameDir),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Text(
            tr("You can also choose only a Mods folder in Settings."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

private enum class TagKind { PLAIN, GOOD, WARN, BAD, PRIMARY }

/** The id of the filter "In no collection" (a Workshop id is never negative, and an own collection's id is never this). */
internal const val NO_COLLECTION = Long.MIN_VALUE

private fun rowTags(row: ModRow, game: GameVersion?, inCollections: List<String>): List<Pair<String, TagKind>> {
    val mod = row.mod ?: return emptyList()
    val out = ArrayList<Pair<String, TagKind>>()
    if (mod.isOfficial) {
        out.add((if (row.id == ModelOps.CORE_ID) tr("Core") else tr("DLC")) to TagKind.PLAIN)
    } else if (mod.workshopId != null) {
        out.add(tr("Workshop") to TagKind.PLAIN)
    } else {
        out.add(tr("Local") to TagKind.PLAIN)
    }
    when (row.update) {
        UpdateState.UPDATE_AVAILABLE -> out.add(if (row.held) (tr("Update held back") to TagKind.WARN) else (tr("Update available") to TagKind.PRIMARY))
        UpdateState.UNTRACKED -> out.add(tr("Version unknown") to TagKind.WARN)
        UpdateState.UNAVAILABLE -> out.add(tr("Gone from Workshop") to TagKind.BAD)
        else -> {}
    }
    val supported = mod.meta.supportedVersions
    if (game != null && !mod.isOfficial && supported.isNotEmpty() && game.short !in supported) {
        out.add(tr("Not marked for {0}", game.short) to TagKind.WARN)
    }
    if (row.duplicate) out.add(tr("Duplicate") to TagKind.WARN)
    if (row.id.isEmpty()) out.add(tr("No package id") to TagKind.BAD)
    if (inCollections.isNotEmpty()) {
        val first = inCollections[0].let { if (it.length > 24) it.take(23) + "…" else it }
        out.add((if (inCollections.size > 1) "$first +${inCollections.size - 1}" else first) to TagKind.PRIMARY)
    }
    return out
}

@Composable
private fun ModRowItem(
    row: ModRow,
    game: GameVersion?,
    inCollections: List<String>,
    size: Long?,
    selecting: Boolean,
    ticked: Boolean,
    /** The modifier that makes the handle draggable; null when the list cannot be reordered now. */
    handle: Modifier?,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onToggle: () -> Unit,
    onRemoveMissing: () -> Unit,
) {
    val mod = row.mod
    val tags = remember(row, game, inCollections, size, Lang.code) {
        val list = rowTags(row, game, inCollections)
        if (size != null && size > 0L) list + (FileUtil.humanSize(size) to TagKind.PLAIN) else list
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (ticked) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) else Modifier)
            .combinedClickable(enabled = mod != null, onClick = onOpen, onLongClick = onLongPress)
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            // the whole row is the tap target; the box only shows the state
            Checkbox(checked = ticked, onCheckedChange = null, enabled = mod != null, modifier = Modifier.padding(end = 6.dp))
        }
        if (row.active) {
            Text(
                row.position.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.width(34.dp).padding(end = 6.dp),
            )
        } else if (!selecting) {
            Spacer(Modifier.width(6.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                row.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (mod == null && !row.unseenOfficial) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
            val sub = if (row.unseenOfficial) {
                // the game is not in a folder this app can see (RimDroid keeps it in its own storage)
                tr("Part of the game · {0}", row.id)
            } else if (mod == null) {
                tr("Not installed")
            } else {
                listOf(mod.meta.authors, row.id).filter { it.isNotBlank() }.joinToString(" · ")
            }
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // the RimWorld versions the mod says it supports (not the version of the mod); no line when it names none
            val versions = remember(mod?.meta?.supportedVersions, game) {
                mod?.meta?.supportedVersions?.let { SupportedVersions.list(it, game) }
            }
            if (versions != null && !versions.isEmpty) {
                // coloured: the versions are blue, the one of the installed game is green and bold
                Text(
                    supportedVersionsText(tr("For RimWorld {0}"), versions),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3, // a long list wraps instead of being cut after the first line
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (tags.isNotEmpty()) {
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((text, kind) in tags) {
                        val color = when (kind) {
                            TagKind.PLAIN -> MaterialTheme.colorScheme.onSurfaceVariant
                            TagKind.GOOD -> okColor()
                            TagKind.WARN -> warningColor()
                            TagKind.BAD -> MaterialTheme.colorScheme.error
                            TagKind.PRIMARY -> MaterialTheme.colorScheme.primary
                        }
                        Tag(text, color)
                    }
                }
            }
        }
        val severity = row.severity
        if (severity != null) {
            Icon(
                Icons.Default.Warning,
                contentDescription = if (severity == Severity.ERROR) tr("Has errors") else tr("Has warnings"),
                tint = severityColor(severity),
                modifier = Modifier.padding(horizontal = 4.dp).size(20.dp),
            )
        }
        if (!selecting) {
            if (mod == null && !row.unseenOfficial) {
                TextButton(onClick = onRemoveMissing) { Text(tr("Remove")) }
            } else {
                Switch(checked = row.active, onCheckedChange = { onToggle() }, enabled = row.canToggle)
            }
            if (handle != null) {
                // the handle is the only part that drags: the rest of the row scrolls the list
                DragHandleIcon(handle.padding(start = 6.dp).size(36.dp))
            }
        }
    }
}
