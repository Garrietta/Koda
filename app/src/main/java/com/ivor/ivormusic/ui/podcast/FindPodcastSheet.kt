package com.ivor.ivormusic.ui.podcast

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.ApplePodcastSearch
import com.ivor.ivormusic.data.PodcastDirectoryShow
import com.ivor.ivormusic.data.sameFeed
import com.ivor.ivormusic.ui.components.AdaptiveModalSheet
import kotlinx.coroutines.delay

/** How long typing has to pause before a search goes out. */
private const val SEARCH_PAUSE_MILLIS = 350L

/** Shorter than this, a query is not searched. */
private const val SEARCH_MIN_CHARS = 2

private sealed interface FindState {
    data object Idle : FindState
    data object Searching : FindState
    data class Found(val shows: List<PodcastDirectoryShow>) : FindState
    data object Failed : FindState
}

/** Text that is a feed link rather than a show's name: followed as it is, not searched. */
internal fun looksLikeFeedLink(text: String): Boolean {
    val t = text.trim()
    if (t.isEmpty() || t.any { it.isWhitespace() }) return false
    if (t.contains("://") || t.startsWith("www.", ignoreCase = true)) return true
    // example.com/feed, feeds.example.org/show.xml
    return t.contains('.') && t.contains('/')
}

/**
 * Follow a show: one field that searches Apple Podcasts as it is typed in
 * and follows a feed link pasted into it. Picking a show follows its RSS
 * feed through [onFollow], exactly as a pasted link does, and closes the
 * sheet; shows already followed are marked and cannot be picked twice.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FindPodcastSheet(
    viewModel: PodcastsViewModel,
    onDismiss: () -> Unit,
    onFollow: (feedUrl: String) -> Unit,
) {
    val feeds by viewModel.feeds.collectAsState()
    var query by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<FindState>(FindState.Idle) }
    var retry by remember { mutableStateOf(0) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val link = looksLikeFeedLink(query)

    LaunchedEffect(query, retry) {
        val term = query.trim()
        if (link || term.length < SEARCH_MIN_CHARS) {
            state = FindState.Idle
            return@LaunchedEffect
        }
        delay(SEARCH_PAUSE_MILLIS)
        state = FindState.Searching
        state = try {
            FindState.Found(ApplePodcastSearch.search(term))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            com.ivor.ivormusic.util.KLog.w("FindPodcastSheet", "Apple Podcasts search failed", e)
            FindState.Failed
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun follow(feedUrl: String) {
        keyboard?.hide()
        onFollow(feedUrl)
    }

    AdaptiveModalSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(
                stringResource(R.string.podcast_follow_show),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
                    .focusRequester(focus),
                placeholder = { Text(stringResource(R.string.podcast_find_hint)) },
                leadingIcon = { Icon(if (link) Icons.Rounded.Link else Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.podcast_find_clear))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (link) KeyboardType.Uri else KeyboardType.Text,
                    imeAction = if (link) ImeAction.Go else ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(
                    onGo = { if (link) follow(query.trim()) },
                    onSearch = { keyboard?.hide() },
                ),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp),
        ) {
            when {
                link -> LinkRow(onClick = { follow(query.trim()) })
                else -> when (val s = state) {
                    FindState.Idle -> Message(stringResource(R.string.podcast_find_idle))
                    FindState.Searching -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.LoadingIndicator(Modifier.size(44.dp))
                    }
                    FindState.Failed -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            stringResource(R.string.podcast_find_failed),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        androidx.compose.material3.TextButton(onClick = { retry++ }) {
                            Text(stringResource(R.string.podcast_find_retry))
                        }
                    }
                    is FindState.Found ->
                        if (s.shows.isEmpty()) {
                            Message(stringResource(R.string.podcast_find_none, query.trim()))
                        } else {
                            LazyColumn(
                                Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                            ) {
                                items(s.shows, key = { it.id }) { show ->
                                    val followed = feeds.any { sameFeed(it.feedUrl, show.feedUrl) }
                                    ShowRow(show, followed, onFollow = { follow(show.feedUrl) })
                                }
                                item(key = "source") {
                                    Text(
                                        stringResource(R.string.podcast_find_source_apple),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                                    )
                                }
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
    )
}

@Composable
private fun LinkRow(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(56.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Link, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.podcast_find_link), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.podcast_find_link_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilledTonalButton(onClick = onClick) { Text(stringResource(R.string.podcast_find_follow)) }
    }
}

@Composable
private fun ShowRow(show: PodcastDirectoryShow, followed: Boolean, onFollow: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !followed, onClick = onFollow)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(56.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Podcasts, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (show.artworkUrl != null) {
                AsyncImage(
                    model = show.artworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(56.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                show.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = listOfNotNull(
                show.author.ifBlank { null },
                if (show.episodeCount > 0) pluralStringResource(R.plurals.podcast_find_episodes, show.episodeCount, show.episodeCount) else null,
            ).joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (followed) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.podcast_find_following), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        } else {
            FilledTonalButton(onClick = onFollow) { Text(stringResource(R.string.podcast_find_follow)) }
        }
    }
}
