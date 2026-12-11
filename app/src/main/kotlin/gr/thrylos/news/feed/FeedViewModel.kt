package gr.thrylos.news.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import gr.thrylos.news.data.prefs.AppPreferences
import gr.thrylos.news.data.prefs.NewArticlesBoundary
import gr.thrylos.news.data.repo.ArticleRepository
import gr.thrylos.news.data.repo.FilterRepository
import gr.thrylos.news.data.repo.SourceRepository
import gr.thrylos.news.data.sync.SyncScheduler
import gr.thrylos.news.model.Article
import gr.thrylos.news.model.FilterRule
import gr.thrylos.news.model.MatchStatus
import gr.thrylos.news.model.SyncPrefs
import gr.thrylos.news.sources.filter.FilterEngine
import gr.thrylos.news.sources.plugin.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Strips the " — Ολυμπιακός"-style suffix bundled plugins add to their display name. */
fun stripSourceSuffix(name: String): String = name.substringBefore(" — ").trim()

/** Displayed source "chip". Two plugins sharing the same [name] (e.g. Sportal's
 *  separate football/basketball scrapers) collapse into a single chip whose
 *  selection filters by any of [memberSourceIds] — so the feed shows them as
 *  one unified source even though they're distinct plugins under the hood. [kind]
 *  is whichever member's is found first — collapsed sources are always the same
 *  kind as each other in practice (a site plugin never shares a display name with
 *  a YouTube one). */
data class SourceChip(val name: String, val memberSourceIds: Set<String>, val kind: SourceKind)

data class FeedItem(
    val article: Article,
    val extraSourceCount: Int,
    val isImportant: Boolean = false,
    /** Fetched after the app was last opened — see [NewArticlesBoundary]. */
    val isNew: Boolean = false,
)

data class FeedUiState(
    val items: List<FeedItem> = emptyList(),
    val sources: List<SourceChip> = emptyList(),
    val selectedSourceName: String? = null,
    val unreadOnly: Boolean = false,
    val isEmpty: Boolean = false,
    val page: Int = 0,
    val pageCount: Int = 1,
    /** False until the stored articles have actually been read once. Distinguishes
     *  "nothing here" from "not known yet" — without it, the initial state was
     *  indistinguishable from a genuinely empty feed and rendered as a blank list on
     *  every cold start. */
    val loaded: Boolean = false,
)

/** Everything that depends on articles/filters/sources/selected-source but NOT on the
 *  Όλα/Νέα toggle — kept as its own stage so flipping that toggle doesn't re-run
 *  FilterEngine (rule matching over every article) and dedup-collapse from scratch. */
private data class DedupedFeed(
    val items: List<FeedItem>,
    val sources: List<SourceChip>,
    val selectedSourceName: String?,
    val loaded: Boolean = true,
)

private data class ComputedFeed(
    val items: List<FeedItem>,
    val sources: List<SourceChip>,
    val selectedSourceName: String?,
    val unreadOnly: Boolean,
    val loaded: Boolean,
)

private data class FilterResult(val visible: Boolean, val important: Boolean)

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val articleRepository: ArticleRepository,
    private val filterRepository: FilterRepository,
    sourceRepository: SourceRepository,
    private val syncScheduler: SyncScheduler,
    private val cursor: ArticleListCursor,
    appPreferences: AppPreferences,
    newArticlesBoundary: NewArticlesBoundary,
) : ViewModel() {

    private val selectedSourceName = MutableStateFlow<String?>(null)
    private val unreadOnly = MutableStateFlow(false)
    private val page = MutableStateFlow(0)

    /** What the user perceives has to change the instant they act, not once a DB
     *  write round-trips through Room's invalidation tracker and this whole
     *  filter/dedup/sort pipeline re-runs — that gap is exactly what made "mark all
     *  as read" feel laggy despite the write itself being fast. Ids added here render
     *  as read (and, under "Νέα", disappear) immediately; the real [setRead]/
     *  [setReadBatch] write still happens, it just isn't what the UI waits on. */
    private val optimisticReadIds = MutableStateFlow<Set<String>>(emptySet())

    /** Article rows are effectively immutable once synced — only isRead/isBookmarked/
     *  dedupGroupId change afterward via targeted UPDATEs, never contentJson, except
     *  when a broken article is re-extracted (which does bump fetchedAt). So keying on
     *  (id, fetchedAt) and rebuilding this map fresh each pass (reusing old entries,
     *  dropping ones for articles no longer present) skips re-decoding/re-joining a
     *  BODY/ANYWHERE rule's text for every already-seen article on every recomputation
     *  — including the several that fire back-to-back right after a sync starts, which
     *  was real, repeated cost behind both the sluggish-on-open feed and choppy
     *  scrolling while a sync is still catching up in the background. */
    private var filterResultCache: Map<String, FilterResult> = emptyMap()
    private var filterResultCacheFilters: List<FilterRule>? = null

    private val sourcesFlow = sourceRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** (highlight enabled, boundary timestamp — null until [NewArticlesBoundary] initializes,
     *  configured articles-per-page).
     *
     *  Deliberately a StateFlow with a defaults-based initial value rather than a plain
     *  combine: [uiState] combines this with the articles, and a combine emits nothing
     *  until *every* input has. Both of these come from DataStore, whose first emission
     *  waits on reading the preferences file — and, at startup, on
     *  [NewArticlesBoundary.initializeOnce]'s read-modify-write of that same file
     *  finishing first. So the already-cached articles sat there fully loaded while the
     *  feed rendered an empty list, waiting on a preference. Nothing here decides
     *  *which* articles exist — only how many go on a page and whether new ones get a
     *  divider — so it starts from the defaults and corrects itself a moment later. */
    private val highlightConfig: StateFlow<Triple<Boolean, Long?, Int>> = combine(
        appPreferences.syncPrefs,
        newArticlesBoundary.threshold,
    ) { prefs, threshold -> Triple(prefs.highlightNewSinceRefresh, threshold, prefs.feedPageSize) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            SyncPrefs().let { Triple(it.highlightNewSinceRefresh, null, it.feedPageSize) },
        )

    private val dedupedFeed: StateFlow<DedupedFeed> = combine(
        articleRepository.observeAllSummaries(),
        filterRepository.observeAll(),
        sourcesFlow,
        selectedSourceName,
        optimisticReadIds,
    ) { articles, filters, sources, sourceName, optimisticIds ->
        val chips = sources.groupBy { it.name }.map { (name, group) ->
            SourceChip(name, group.map { it.id }.toSet(), group.firstNotNullOfOrNull { it.plugin?.kind } ?: SourceKind.SITE)
        }
        val selectedIds = chips.firstOrNull { it.name == sourceName }?.memberSourceIds

        // A BODY/ANYWHERE filter rule needs an article's full joined body text, which —
        // for an article read back from Room — means decoding its stored content JSON.
        // Only recompute (id, fetchedAt) pairs not already in the cache from the last
        // pass; a real filter-rule edit invalidates the whole thing (new filters
        // instance), everything else (isRead toggles, a sync writing more articles)
        // reuses what's already known.
        if (filters !== filterResultCacheFilters) filterResultCache = emptyMap()
        filterResultCacheFilters = filters
        val needsBody = FilterEngine.rulesNeedBody(filters)

        // These articles carry no body (see ArticleSummary) — so when, and only when,
        // a rule actually looks at body text, load it for the articles whose verdict
        // isn't already cached. With no such rule (the common case) no article body is
        // ever read here at all; with one, each article's is read once, ever, rather
        // than on every emission.
        val uncachedIds = if (!needsBody) emptyList() else articles.mapNotNull { article ->
            article.id.takeIf { "${article.id}:${article.fetchedAt}" !in filterResultCache }
        }
        val bodyById = articleRepository.bodyTextByIds(uncachedIds)

        val importantById = HashMap<String, Boolean>(articles.size)
        val newCache = HashMap<String, FilterResult>(articles.size)
        val visible = articles.filter { article ->
            // Evaluated (and cached) for every article, including ones the current
            // source chip hides: a rule's verdict doesn't depend on which chip is
            // selected, and dropping those from the cache would mean re-deciding —
            // and, for a BODY rule, re-loading the body of — every article of every
            // other source each time the selection changes.
            val cacheKey = "${article.id}:${article.fetchedAt}"
            val result = filterResultCache[cacheKey] ?: run {
                val body = if (needsBody) bodyById[article.id].orEmpty() else null
                FilterResult(FilterEngine.isVisible(article, filters, body), FilterEngine.isImportant(article, filters, body))
            }
            newCache[cacheKey] = result
            if (selectedIds != null && article.sourceId !in selectedIds) return@filter false
            if (!result.visible) return@filter false
            importantById[article.id] = result.important
            true
        }
        filterResultCache = newCache

        // Collapse dedup groups: an article whose dedupGroupId points at another
        // article is a duplicate — only the group's primary (or an ungrouped
        // article) becomes its own card, tagged with how many others it absorbed.
        val byId = articles.associateBy { it.id }
        val visibleIds = visible.mapTo(HashSet(visible.size)) { it.id }
        val primaries = visible.filter { it.dedupGroupId == null || byId[it.dedupGroupId] == null || it.dedupGroupId !in visibleIds }
        val groupCounts = visible.groupingBy { it.dedupGroupId ?: it.id }.eachCount()

        val items = primaries
            .sortedWith(
                // Important articles are pinned to the top only while unread — once
                // read, they drop back into normal chronological order.
                compareByDescending<Article> { importantById[it.id] == true && it.id !in optimisticIds && !it.isRead }
                    .thenByDescending { it.publishedAt ?: it.fetchedAt },
            )
            .map { article ->
                // Reflects an in-flight optimistic mark-as-read immediately, even
                // though the DB row (and thus this Article, straight from Room) may
                // not have caught up to it yet.
                val effective = if (!article.isRead && article.id in optimisticIds) article.copy(isRead = true) else article
                FeedItem(effective, (groupCounts[article.id] ?: 1) - 1, importantById[article.id] == true)
            }

        DedupedFeed(items = items, sources = chips, selectedSourceName = sourceName)
    }
        // This recomputes the full filter/dedup/sort pass over every stored article on
        // every single database change — combine()'s default dispatcher is whatever the
        // collector uses, which for viewModelScope is the main thread, so without this
        // it runs (and can jank scrolling/navigation animations) on the UI thread.
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DedupedFeed(emptyList(), emptyList(), null, loaded = false))

    /** Separate stage so toggling Όλα/Νέα is a cheap O(n) re-filter of the already
     *  deduped/sorted list instead of re-running FilterEngine + dedup from scratch —
     *  the Όλα/Νέα toggle doesn't change which articles pass the filter rules. */
    private val computedFeed: StateFlow<ComputedFeed> = combine(dedupedFeed, unreadOnly) { deduped, onlyUnread ->
        ComputedFeed(
            items = deduped.items.filter { !onlyUnread || !it.article.isRead },
            sources = deduped.sources,
            selectedSourceName = deduped.selectedSourceName,
            unreadOnly = onlyUnread,
            loaded = deduped.loaded,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ComputedFeed(emptyList(), emptyList(), null, false, loaded = false))

    /** Caps how many cards render at once — a long feed makes scrolling sluggish, so
     *  results are paged (configurable page size, see [gr.thrylos.news.model.SyncPrefs.feedPageSize]). */
    val uiState: StateFlow<FeedUiState> = combine(computedFeed, page, highlightConfig) { computed, requestedPage, (highlightEnabled, threshold, pageSize) ->
        val items = if (highlightEnabled && threshold != null) {
            computed.items.map { it.copy(isNew = it.article.fetchedAt > threshold) }
        } else {
            computed.items
        }
        val pageCount = maxOf(1, (items.size + pageSize - 1) / pageSize)
        val clampedPage = requestedPage.coerceIn(0, pageCount - 1)
        FeedUiState(
            items = items.drop(clampedPage * pageSize).take(pageSize),
            sources = computed.sources,
            selectedSourceName = computed.selectedSourceName,
            unreadOnly = computed.unreadOnly,
            isEmpty = computed.loaded && items.isEmpty(),
            page = clampedPage,
            pageCount = pageCount,
            loaded = computed.loaded,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FeedUiState())

    val isSyncing: StateFlow<Boolean> = syncScheduler.observeSyncing()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** Whether anything unread is in the current selection (filtered, current tab and
     *  source) on *any* page — not just the one on screen, since the long-press action
     *  ([markAllPagesRead]) covers every page and should stay available when the
     *  current page happens to be fully read already. */
    val hasUnread: StateFlow<Boolean> = computedFeed
        .map { feed -> feed.items.any { !it.article.isRead } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val lastSyncAt: StateFlow<Long?> = appPreferences.lastSyncCompletedAt
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val lastSyncOutcome: StateFlow<String?> = appPreferences.lastSyncOutcome
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** True when the last cached Πρόγραμμα αγώνων snapshot has a match today or
     *  tomorrow that hasn't finished yet — drives the colored dot on the feed's
     *  calendar icon. Reuses whatever MatchesViewModel last cached rather than
     *  fetching anything itself; can lag behind "reality" by however stale that
     *  cache is, same as the matches screen itself. */
    val hasMatchSoon: StateFlow<Boolean> = appPreferences.cachedMatchesFlow
        .map { matches -> matches.any { it.status != MatchStatus.FINISHED && isTodayOrTomorrow(it.kickoffAt) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun refresh() = syncScheduler.syncNow()

    /** Marks only what's actually on screen right now (current tab, filters, source
     *  selection, and page) as read — not every unread article in the database,
     *  including ones on other pages or hidden by the current filters. */
    fun markAllRead() {
        val ids = uiState.value.items.map { it.article.id }
        optimisticReadIds.value = optimisticReadIds.value + ids
        viewModelScope.launch { articleRepository.setReadBatch(ids) }
    }

    /** Same selection as [markAllRead] (current tab, filters and source) but across
     *  every page of it instead of only the one on screen — the long-press action. */
    fun markAllPagesRead() {
        val ids = computedFeed.value.items.filter { !it.article.isRead }.map { it.article.id }
        if (ids.isEmpty()) return
        optimisticReadIds.value = optimisticReadIds.value + ids
        viewModelScope.launch { articleRepository.setReadBatch(ids) }
    }

    fun markRead(id: String) {
        optimisticReadIds.value = optimisticReadIds.value + id
        viewModelScope.launch { articleRepository.setRead(id, true) }
    }

    fun selectSource(name: String?) {
        selectedSourceName.value = name
        page.value = 0
    }

    fun setUnreadOnly(value: Boolean) {
        unreadOnly.value = value
        page.value = 0
    }

    fun setPage(index: Int) {
        page.value = index.coerceAtLeast(0)
    }

    fun openArticle(id: String) {
        cursor.setContext(uiState.value.items.map { it.article.id })
        optimisticReadIds.value = optimisticReadIds.value + id
        viewModelScope.launch { articleRepository.setRead(id, true) }
    }
}

private fun isTodayOrTomorrow(millis: Long): Boolean {
    val target = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val today = java.util.Calendar.getInstance()
    val tomorrow = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, 1) }
    fun sameDay(a: java.util.Calendar, b: java.util.Calendar) =
        a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
    return sameDay(target, today) || sameDay(target, tomorrow)
}
