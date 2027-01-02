package gr.thrylos.news.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import gr.thrylos.news.data.notifications.NotificationHelper
import gr.thrylos.news.data.prefs.AppPreferences
import gr.thrylos.news.data.repo.ArticleRepository
import gr.thrylos.news.data.repo.FilterRepository
import gr.thrylos.news.data.repo.SourceRepository
import gr.thrylos.news.data.widget.WidgetUpdater
import gr.thrylos.news.model.Article
import gr.thrylos.news.model.ArticleStub
import gr.thrylos.news.sources.dedup.Dedup
import gr.thrylos.news.sources.filter.FilterEngine
import gr.thrylos.news.sources.plugin.SourceKind
import gr.thrylos.news.sources.plugin.SourcePlugin
import gr.thrylos.news.sources.sync.SourceSyncCoordinator
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

/** Caps how many new articles are fetched per source per run so one very active
 * source can't starve the others or make a single sync run unbounded. */
private const val MAX_NEW_PER_SOURCE = 25
private const val MAX_CONCURRENT_SOURCES = 3
private const val DEDUP_WINDOW_MS = 24 * 60 * 60 * 1000L

/** Bounds how many already-known-but-empty articles get retried per source per run —
 *  see [SyncWorker.reextractEmptyArticles]. */
private const val MAX_REEXTRACT_PER_SOURCE = 5

/** Below this many characters of joined body text, an article is treated as an
 *  incomplete extraction worth retrying — see [SyncWorker.reextractEmptyArticles].
 *  Deliberately not "zero paragraphs": a page fetched mid-publish can still yield a
 *  single short paragraph (e.g. just a boilerplate copyright/legal notice, with the
 *  real body not rendered yet), which reads as "some content" but is really still
 *  broken. A genuine, fully-extracted article is essentially always longer than this. */
private const val MIN_BODY_CHARS = 400

/** WorkManager input key for [SyncWorker.doWork] — a set of source ids to sync,
 *  instead of every enabled source. See [gr.thrylos.news.data.sync.SyncScheduler.syncSource]. */
const val KEY_SOURCE_IDS = "sourceIds"

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sourceRepository: SourceRepository,
    private val articleRepository: ArticleRepository,
    private val filterRepository: FilterRepository,
    private val appPreferences: AppPreferences,
    private val notificationHelper: NotificationHelper,
    private val coordinator: SourceSyncCoordinator,
    private val widgetUpdater: WidgetUpdater,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val syncPrefs = appPreferences.currentSyncPrefs()
        if (!NetworkUtil.isOnline(applicationContext)) {
            appPreferences.recordSyncAttempt("Καμία σύνδεση δικτύου")
            return@withContext Result.retry()
        }
        if (syncPrefs.syncOnlyOnWifi && !NetworkUtil.isOnWifi(applicationContext)) {
            appPreferences.recordSyncAttempt("Ρύθμιση \"Μόνο σε Wi-Fi\" ενεργή, όχι σε Wi-Fi")
            return@withContext Result.success()
        }

        // A source's own manual refresh (SyncScheduler.syncSource) scopes this to just
        // that source's plugin(s) instead of every enabled one — absent for the
        // regular scheduled/pull-to-refresh sync, which still covers everything.
        val sourceIdFilter = inputData.getStringArray(KEY_SOURCE_IDS)?.toSet()
        val plugins = sourceRepository.getEnabledPlugins()
            .let { all -> if (sourceIdFilter != null) all.filter { it.id in sourceIdFilter } else all }
        val filters = filterRepository.getEnabled()
        val cutoff = articleRepository.cleanupCutoff(syncPrefs.offlineRetentionDays, syncPrefs.offlineMaxArticles)
        val semaphore = Semaphore(MAX_CONCURRENT_SOURCES)

        val newArticles = coroutineScope {
            plugins.map { plugin ->
                async {
                    semaphore.withPermit {
                        runCatching { syncOneSource(plugin, filters, cutoff) }
                            .onSuccess { sourceRepository.recordSyncResult(plugin.id, error = null) }
                            .onFailure { e -> sourceRepository.recordSyncResult(plugin.id, error = e.message ?: e.toString()) }
                            .getOrElse { emptyList() }
                    }
                }
            }.flatMap { it.await() }
        }

        appPreferences.recordSyncAttempt("Ολοκληρώθηκε")
        recomputeDedupGroups()

        // Quiet hours mute notifications only — sync itself must keep running, or the
        // feed simply stops updating (silently, from the user's point of view) for
        // however long the quiet window lasts.
        val now = Calendar.getInstance()
        val minuteOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val isQuiet = syncPrefs.isQuietAt(minuteOfDay)

        if (newArticles.isNotEmpty()) {
            val notificationPrefs = appPreferences.currentNotificationPrefs()
            if (notificationPrefs.enabled && !isQuiet) {
                val eligible = newArticles.filter { article ->
                    (notificationPrefs.onlySourceIds.isEmpty() || article.sourceId in notificationPrefs.onlySourceIds) &&
                        (notificationPrefs.onlyKeywords.isEmpty() || notificationPrefs.onlyKeywords.any { article.title.contains(it, ignoreCase = true) }) &&
                        (!notificationPrefs.onlyImportant || FilterEngine.isImportant(article, filters)) &&
                        FilterEngine.isVisible(article, filters)
                }
                notificationHelper.notifyNewArticles(eligible, notificationPrefs.groupIntoSummary)
            }
        }

        articleRepository.runOfflineCleanup(syncPrefs.offlineRetentionDays, syncPrefs.offlineMaxArticles)
        widgetUpdater.requestUpdate()
        Result.success()
    }

    private suspend fun syncOneSource(plugin: SourcePlugin, filters: List<gr.thrylos.news.model.FilterRule>, cutoff: Long): List<Article> {
        val known = articleRepository.existingUrls(plugin.id)
        val stubs = coordinator.discoverNew(plugin, known)
            .filterNot { stub -> stub.publishedAt?.let { it < cutoff } == true }
            .filterNot { FilterEngine.isHiddenStub(it.title, plugin.id, plugin.name, it.url, filters) }
            .take(MAX_NEW_PER_SOURCE)

        val extracted = stubs.mapNotNull { stub ->
            runCatching { coordinator.extractArticle(plugin, stub) }.getOrNull()
        }.filter { (it.publishedAt ?: it.fetchedAt) >= cutoff } // some dates only show on the page
        val reextracted = reextractEmptyArticles(plugin)
        val upserts = extracted + reextracted
        if (upserts.isNotEmpty()) articleRepository.upsertAll(upserts)

        return extracted.filter { FilterEngine.isVisible(it, filters) }
    }

    /** Some publishers briefly publish a "developing story" page — a headline (or
     *  even a partial one, mid-render) with no real body yet, sometimes just a
     *  boilerplate copyright notice where the article should be — then fill it in
     *  properly within minutes. A URL that's already known is never revisited by
     *  [coordinator]'s discovery though, so an article synced during that broken
     *  window stays that way permanently. Retries extraction for a bounded number of
     *  the most recently fetched already-known articles whose body text is
     *  suspiciously short, keeping the stored read/bookmark/dedup state and only
     *  overwriting when the retry actually found substantially more content this
     *  time (an article that's genuinely just short, or a source whose selectors are
     *  broken, isn't retried forever — only up to [MAX_REEXTRACT_PER_SOURCE] per run). */
    private suspend fun reextractEmptyArticles(plugin: SourcePlugin): List<Article> {
        // Doesn't apply to a YOUTUBE-kind plugin, for two independent reasons: its
        // "article" is built entirely from feed data already final at discovery time
        // (there's no page fetched mid-publish to retry), and — more importantly — the
        // 3-arg ArticleStub built below carries neither imageUrl nor description, so
        // "retrying" one would silently strip its thumbnail. A short (or missing) video
        // description is completely normal and isn't "broken" the way a truncated news
        // article is, so it would also dominate MAX_REEXTRACT_PER_SOURCE every run.
        if (plugin.kind == SourceKind.YOUTUBE) return emptyList()

        // Scoped to this source, and already ordered by the query: this runs once per
        // source per sync, so reading (and JSON-decoding) every stored article's body
        // here meant doing that work once per source, over the whole table, every sync.
        val broken = articleRepository.getBySourceOnce(plugin.id)
            .filter { FilterEngine.bodyText(it).trim().length < MIN_BODY_CHARS }
            .take(MAX_REEXTRACT_PER_SOURCE)
        if (broken.isEmpty()) return emptyList()

        return broken.mapNotNull { existing ->
            runCatching {
                val stub = ArticleStub(plugin.id, existing.url, existing.title)
                val fresh = coordinator.extractArticle(plugin, stub)
                fresh.copy(isRead = existing.isRead, isBookmarked = existing.isBookmarked, dedupGroupId = existing.dedupGroupId)
            }.getOrNull()
        }.filter { FilterEngine.bodyText(it).trim().length >= MIN_BODY_CHARS }
    }

    private suspend fun recomputeDedupGroups() {
        // Dedup groups articles by title similarity and timestamp only — no body — so
        // this deliberately reads summaries rather than pulling every stored article's
        // full content JSON into memory once per sync.
        val recent = articleRepository.getAllSummariesOnce().filter {
            val time = it.publishedAt ?: it.fetchedAt
            System.currentTimeMillis() - time <= DEDUP_WINDOW_MS
        }
        if (recent.size < 2) return
        val groups = Dedup.groupDuplicates(recent, windowMs = DEDUP_WINDOW_MS)
        val changed = recent.mapNotNull { article ->
            val groupId = groups[article.id]?.takeIf { it != article.id }
            if (groupId != article.dedupGroupId) article.id to groupId else null
        }
        articleRepository.setDedupGroups(changed)
    }
}
