package gr.thrylos.news.feed

import androidx.compose.ui.text.style.TextOverflow
import android.text.format.DateUtils
import gr.thrylos.news.R
import gr.thrylos.news.settings.sources.SourceKindIcon
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Menu
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.BorderStroke
import kotlin.math.abs
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FeedScreen(
    onOpenArticle: (String) -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSourceProfile: (sourceName: String) -> Unit,
    onOpenMatches: () -> Unit,
    viewModel: FeedViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val syncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val lastSyncAt by viewModel.lastSyncAt.collectAsStateWithLifecycle()
    val lastSyncOutcome by viewModel.lastSyncOutcome.collectAsStateWithLifecycle()
    val hasUnread by viewModel.hasUnread.collectAsStateWithLifecycle()
    val hasMatchSoon by viewModel.hasMatchSoon.collectAsStateWithLifecycle()
    var showSourcePicker by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    // The source picker doubles as the screen title.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clip(FilterBarShape).clickable { showSourcePicker = true }.padding(vertical = 8.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.olympiacos_logo),
                            contentDescription = null,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            state.selectedSourceName?.let(::stripSourceSuffix) ?: "Όλες οι πηγές",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 10.dp).weight(1f, fill = false),
                        )
                        Icon(Icons.Filled.ExpandMore, contentDescription = "Επιλογή πηγής")
                    }
                },
                actions = {
                    // Tap: this page only. Long press: every page of the current tab/source.
                    // IconButton has no long-click, hence a hand-rolled equivalent with the
                    // same 48dp circular touch target and ripple.
                    val haptics = LocalHapticFeedback.current
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .combinedClickable(
                                enabled = hasUnread,
                                role = Role.Button,
                                onClickLabel = "Μαρκάρισμα της σελίδας ως διαβασμένης",
                                onClick = { viewModel.markAllRead() },
                                onLongClickLabel = "Μαρκάρισμα όλων των σελίδων ως διαβασμένων",
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    viewModel.markAllPagesRead()
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.DoneAll,
                            contentDescription = "Μαρκάρισμα ως διαβασμένα (παρατεταμένο πάτημα: όλες οι σελίδες)",
                            tint = LocalContentColor.current.copy(alpha = if (hasUnread) 1f else 0.38f),
                        )
                    }
                    Box {
                        IconButton(onClick = onOpenMatches) {
                            Icon(Icons.Filled.CalendarMonth, contentDescription = "Πρόγραμμα αγώνων")
                        }
                        if (hasMatchSoon) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 8.dp, end = 8.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Περισσότερα")
                        }
                        DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Bookmarks") },
                                leadingIcon = { Icon(Icons.Filled.Bookmarks, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenBookmarks()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Ρυθμίσεις") },
                                leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenSettings()
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            // Both controls sit together on the right, within reach of the thumb.
            Row(verticalAlignment = Alignment.CenterVertically) {
                UnreadOnlyToggle(
                    unreadOnly = state.unreadOnly,
                    onSetUnreadOnly = viewModel::setUnreadOnly,
                    modifier = Modifier.padding(end = 12.dp),
                )
                FloatingActionButton(onClick = { viewModel.refresh() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Ανανέωση")
                }
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = syncing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            Column(Modifier.fillMaxSize()) {
                FeedStatusRow(
                    state = state,
                    lastSyncAt = lastSyncAt,
                    lastSyncOutcome = lastSyncOutcome,
                    onSetPage = viewModel::setPage,
                )

                if (!state.loaded) {
                    // Not "no articles" — not read from the database yet. Rendering the
                    // normal (empty) list here is what made every cold start look like
                    // the feed had lost everything.
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (state.isEmpty) {
                    // PullToRefreshBox only detects the pull gesture through nested
                    // scroll deltas dispatched by a scrollable child — a plain static
                    // Box never dispatches any, so the pull silently does nothing here
                    // unless this is itself scrollable too.
                    Box(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Δεν υπάρχουν άρθρα ακόμα — τράβηξε για ανανέωση.")
                    }
                } else {
                    val listState = rememberLazyListState()
                    // Only scroll to top when the page number actually changes (real
                    // pagination) — not on every recomposition, which also happens when
                    // returning here from the reader. previousPage is rememberSaveable so
                    // it (and listState) survive that round trip with their real prior
                    // values instead of resetting to page 0 / scroll 0 every time.
                    var previousPage by rememberSaveable { mutableStateOf(state.page) }
                    LaunchedEffect(state.page) {
                        if (state.page != previousPage) listState.scrollToItem(0)
                        previousPage = state.page
                    }

                    val newCount = state.items.takeWhile { it.isNew }.size
                    val showNewSection = newCount in 1 until state.items.size

                    val swipeThreshold = with(LocalDensity.current) { 56.dp.toPx() }
                    var dragTotal by remember { mutableStateOf(0f) }
                    LazyColumn(
                        state = listState,
                        // Swipe left = next page, right = previous. Horizontal-only
                        // detection, so vertical scrolling and pull-to-refresh are unaffected.
                        modifier = Modifier.weight(1f).pointerInput(state.page, state.pageCount) {
                            detectHorizontalDragGestures(
                                onDragStart = { dragTotal = 0f },
                                onHorizontalDrag = { change, dragAmount ->
                                    dragTotal += dragAmount
                                    change.consume()
                                },
                                onDragEnd = {
                                    val target = state.page + if (dragTotal < 0) 1 else -1
                                    if (abs(dragTotal) >= swipeThreshold && target in 0 until state.pageCount) {
                                        viewModel.setPage(target)
                                    }
                                },
                            )
                        },
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(
                            state.items,
                            key = { _, item -> item.article.id },
                            contentType = { _, _ -> "article" },
                        ) { index, item ->
                            ArticleCard(item = item, onClick = {
                                viewModel.openArticle(item.article.id)
                                onOpenArticle(item.article.id)
                            })
                            if (showNewSection && index == newCount - 1) {
                                HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSourcePicker) {
        ModalBottomSheet(onDismissRequest = { showSourcePicker = false }) {
            SourcePickerSheet(
                state = state,
                onSelect = { name ->
                    viewModel.selectSource(name)
                    showSourcePicker = false
                },
                onOpenProfile = { name ->
                    showSourcePicker = false
                    onOpenSourceProfile(name)
                },
            )
        }
    }
}

/** The day of the first card on the left, the pager on the right; a sync problem, the
 *  only status worth a line of its own, shows underneath. */
@Composable
private fun FeedStatusRow(state: FeedUiState, lastSyncAt: Long?, lastSyncOutcome: String?, onSetPage: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            val first = state.items.firstOrNull()?.article
            Text(
                first?.let { dayLabel(it.publishedAt ?: it.fetchedAt) }.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (state.pageCount > 1) CompactPager(state = state, onSetPage = onSetPage)
        }
        if (lastSyncOutcome != null && lastSyncOutcome != "Ολοκληρώθηκε") {
            Text(
                "Τελευταία προσπάθεια${lastSyncAt?.let { ": " + lastSyncLabel(it) }.orEmpty()} — $lastSyncOutcome",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
    }
}

private fun dayLabel(millis: Long): String = when {
    DateUtils.isToday(millis) -> "ΣΗΜΕΡΑ"
    DateUtils.isToday(millis + DateUtils.DAY_IN_MILLIS) -> "ΧΘΕΣ"
    else -> java.text.SimpleDateFormat("d/M/yyyy", java.util.Locale("el", "GR")).format(java.util.Date(millis))
}

/** "12:34" if it happened today, "χθες 12:34" if yesterday, else "24/8 12:34". */
private fun lastSyncLabel(millis: Long): String {
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val timeFmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
    return when {
        now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
            now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR) -> timeFmt.format(then.time)
        now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
            now.get(java.util.Calendar.DAY_OF_YEAR) - then.get(java.util.Calendar.DAY_OF_YEAR) == 1 -> "χθες ${timeFmt.format(then.time)}"
        else -> java.text.SimpleDateFormat("d/M HH:mm", java.util.Locale.getDefault()).format(then.time)
    }
}

/** Shared with [UnreadOnlyToggle] and [CompactPager] so every control in the filter
 *  bar — including the "Όλες οι πηγές" [FilterChip] — has the same squared corners
 *  and the same 32dp height. */
private val FilterBarShape = RoundedCornerShape(8.dp)
private val FilterBarHeight = 32.dp

/** A single control housing "Όλα"/"Νέα" as two joined segments, rather than two
 *  separate chips with a gap between them. */
@Composable
private fun UnreadOnlyToggle(unreadOnly: Boolean, onSetUnreadOnly: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 4.dp,
    ) {
        Row(Modifier.padding(4.dp).selectableGroup()) {
            UnreadOnlySegment(Icons.Filled.Menu, "Όλα", selected = !unreadOnly, onClick = { onSetUnreadOnly(false) })
            UnreadOnlySegment(Icons.Filled.MarkEmailUnread, "Νέα", selected = unreadOnly, onClick = { onSetUnreadOnly(true) })
        }
    }
}

@Composable
private fun UnreadOnlySegment(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 60.dp, height = 48.dp)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CompactPager(state: FeedUiState, onSetPage: (Int) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(FilterBarHeight)
            .clip(FilterBarShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, FilterBarShape),
    ) {
        IconButton(
            onClick = { onSetPage(state.page - 1) },
            enabled = state.page > 0,
            modifier = Modifier.size(FilterBarHeight),
        ) {
            Icon(Icons.Filled.ChevronLeft, contentDescription = "Προηγούμενη σελίδα")
        }
        Text(
            "${state.page + 1}/${state.pageCount}",
            style = MaterialTheme.typography.labelLarge,
        )
        IconButton(
            onClick = { onSetPage(state.page + 1) },
            enabled = state.page < state.pageCount - 1,
            modifier = Modifier.size(FilterBarHeight),
        ) {
            Icon(Icons.Filled.ChevronRight, contentDescription = "Επόμενη σελίδα")
        }
    }
}

@Composable
private fun SourcePickerSheet(state: FeedUiState, onSelect: (String?) -> Unit, onOpenProfile: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        ListItem(
            headlineContent = { Text("Όλα") },
            modifier = Modifier.fillMaxWidth().clickable { onSelect(null) },
        )
        state.sources.forEach { source ->
            ListItem(
                leadingContent = { SourceKindIcon(source.kind) },
                headlineContent = { Text(stripSourceSuffix(source.name)) },
                trailingContent = {
                    IconButton(onClick = { onOpenProfile(source.name) }) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = "Αρχική ${source.name}")
                    }
                },
                modifier = Modifier.fillMaxWidth().clickable { onSelect(source.name) },
            )
        }
    }
}
