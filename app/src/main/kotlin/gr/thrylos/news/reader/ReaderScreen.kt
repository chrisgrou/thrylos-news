package gr.thrylos.news.reader

import coil.compose.AsyncImage
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.BorderStroke
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import gr.thrylos.news.feed.stripSourceSuffix
import gr.thrylos.news.model.ContentBlock
import gr.thrylos.news.reader.media.mediaItems
import gr.thrylos.news.theme.READER_BASE_HEADING_SP
import gr.thrylos.news.theme.colorsFor
import gr.thrylos.news.theme.fontFamilyFor
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    onBack: () -> Unit,
    onOpenMedia: (articleId: String, index: Int) -> Unit,
    onOpenSourceProfile: (sourceName: String) -> Unit,
    onOpenAuthorProfile: (author: String) -> Unit,
    viewModel: ReaderViewModel = hiltViewModel(),
) {
    val prefs by viewModel.readerPrefs.collectAsStateWithLifecycle()
    val colors = colorsFor(prefs.theme)
    val pagerState = rememberPagerState(initialPage = viewModel.startIndex) { viewModel.idList.size }
    var showSettings by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val refetching by viewModel.refetching.collectAsStateWithLifecycle()

    val currentId = viewModel.idList.getOrElse(pagerState.currentPage) { viewModel.idList.first() }
    val currentArticle by viewModel.articleFlow(currentId).collectAsStateWithLifecycle()
    val mediaCount = currentArticle?.mediaItems()?.size ?: 0

    LaunchedEffect(currentId) {
        delay(3000)
        viewModel.markRead(currentId)
    }

    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω", tint = colors.text) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable(enabled = currentArticle != null) { currentArticle?.let { onOpenSourceProfile(it.sourceName) } }
                        .padding(horizontal = 4.dp),
                ) {
                    Text(currentArticle?.sourceName?.let(::stripSourceSuffix).orEmpty(), color = colors.secondaryText)
                    Icon(Icons.Filled.ExpandMore, contentDescription = "Πηγή", tint = colors.secondaryText, modifier = Modifier.padding(start = 2.dp))
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Επιλογές", tint = colors.text)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Επαναφόρτωση άρθρου") },
                            leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                            enabled = !refetching,
                            onClick = {
                                showMenu = false
                                viewModel.refetch(currentId)
                            },
                        )
                        if (mediaCount > 0) {
                            DropdownMenuItem(
                                text = { Text("Φωτογραφίες & video ($mediaCount)") },
                                leadingIcon = { Icon(Icons.Filled.PermMedia, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    onOpenMedia(currentId, 0)
                                },
                            )
                        }
                    }
                }
            }

            if (refetching) LinearProgressIndicator(Modifier.fillMaxWidth())

            HorizontalPager(state = pagerState, modifier = Modifier.weight(1f)) { page ->
                val id = viewModel.idList[page]
                val article by viewModel.articleFlow(id).collectAsStateWithLifecycle()
                val a = article
                if (a == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    val mediaIndexByContentIndex = remember(a.content) {
                        val map = mutableMapOf<Int, Int>()
                        var counter = 0
                        a.content.forEachIndexed { i, block ->
                            if (block is ContentBlock.Image || block is ContentBlock.Video) {
                                map[i] = counter
                                counter++
                            }
                        }
                        map
                    }
                    SelectionContainer {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = (12 + prefs.marginWidth * 12).dp, vertical = 10.dp),
                        ) {
                            item {
                                // Only when the body brings no picture of its own, so it isn't shown twice.
                                if (a.leadImageUrl != null && a.content.none { it is ContentBlock.Image }) {
                                    AsyncImage(
                                        model = a.leadImageUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                            .clip(RoundedCornerShape(14.dp)),
                                    )
                                    Spacer(Modifier.height(14.dp))
                                }
                                Text(
                                    a.title,
                                    color = colors.text,
                                    style = TextStyle(
                                        fontFamily = fontFamilyFor(prefs.fontFamily),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = (READER_BASE_HEADING_SP * 1.15f * prefs.fontScale).sp,
                                        lineHeight = (READER_BASE_HEADING_SP * 1.15f * 1.2f * prefs.fontScale).sp,
                                    ),
                                )
                                val author = a.author
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 14.dp),
                                ) {
                                    if (author != null) {
                                        Text(
                                            author,
                                            color = colors.secondaryText,
                                            modifier = Modifier
                                                .border(1.dp, colors.secondaryText, RoundedCornerShape(50))
                                                .clickable { onOpenAuthorProfile(author) }
                                                .padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    Text(
                                        formatDateTime(a.publishedAt ?: a.fetchedAt) + " · ${readingMinutes(a.content)}′ ανάγνωση",
                                        color = colors.secondaryText,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                            itemsIndexed(a.content) { index, block ->
                                ContentBlockView(
                                    block = block,
                                    prefs = prefs,
                                    colors = colors,
                                    articleUrl = a.url,
                                    onMediaClick = mediaIndexByContentIndex[index]?.let { mediaIndex -> { onOpenMedia(id, mediaIndex) } },
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(50),
                color = colors.background,
                border = BorderStroke(1.dp, colors.secondaryText.copy(alpha = 0.35f)),
            ) {
                Row(Modifier.padding(horizontal = 8.dp)) {
                    val bookmarked = currentArticle?.isBookmarked == true
                    ReaderAction(
                        if (bookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                        if (bookmarked) "Αποθηκευμένο" else "Αποθήκευση",
                        colors.text,
                    ) { viewModel.toggleBookmark(currentId, bookmarked) }
                    ReaderAction(Icons.Filled.TextFields, "Κείμενο", colors.text) { showSettings = true }
                    ReaderAction(Icons.Filled.Share, "Κοινοποίηση", colors.text) {
                        val a = currentArticle ?: return@ReaderAction
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "${a.title}\n${a.url}")
                        }
                        context.startActivity(Intent.createChooser(intent, null))
                    }
                    ReaderAction(Icons.Filled.OpenInBrowser, "Site", colors.text) {
                        val a = currentArticle ?: return@ReaderAction
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.url)))
                    }
                }
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }) {
            ReadingSettingsSheet(prefs = prefs, onUpdate = viewModel::updateReaderPrefs)
        }
    }
}

@Composable
private fun RowScope.ReaderAction(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(
        modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(label, color = tint, fontSize = 11.sp, maxLines = 1)
    }
}

private fun readingMinutes(content: List<ContentBlock>): Int {
    val words = content.sumOf { block ->
        val text = when (block) {
            is ContentBlock.Paragraph -> block.text
            is ContentBlock.Heading -> block.text
            is ContentBlock.Quote -> block.text
            is ContentBlock.ListBlock -> block.items.joinToString(" ")
            else -> ""
        }
        text.split(' ').count { it.isNotBlank() }
    }
    return maxOf(1, (words + 199) / 200)
}

private fun formatDateTime(millis: Long): String =
    SimpleDateFormat("d MMM yyyy, HH:mm", Locale("el", "GR")).format(Date(millis))
