package com.ivor.ivormusic.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.MusicShelfItem
import com.ivor.ivormusic.data.PlaylistDisplayItem
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.ui.components.segmentedRowShape
import com.ivor.ivormusic.ui.library.songRowClick

/*
 * The Listen now layout's Search tab: the field at the top, then Charts, New
 * and Moods to look around in. Typing turns the page into results as it
 * goes, with a tab for each kind of thing found.
 */

/** What the results can be narrowed to. */
internal enum class SearchKind(val label: Int) {
    All(R.string.filter_all),
    Songs(R.string.cat_songs),
    Artists(R.string.cat_artists),
    Albums(R.string.cat_albums),
    Playlists(R.string.filter_playlists),
    Podcasts(R.string.filter_podcasts),
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ListenSearchTab(
    viewModel: HomeViewModel,
    songs: List<Song>,
    localOnly: Boolean,
    contentPadding: PaddingValues,
    listState: LazyListState,
    onPlaySongs: (List<Song>, Song?) -> Unit,
    onSongLongPress: ((Song) -> Unit)?,
    onOpenPage: (HomePage) -> Unit,
) {
    val liked by viewModel.likedSongs.collectAsState()
    val recent by viewModel.recentlyPlayed.collectAsState()
    val playlists by viewModel.userPlaylists.collectAsState()
    val history by viewModel.searchHistory.collectAsState()
    val browse by viewModel.musicBrowse.collectAsState()
    val feeds by viewModel.podcastFeeds.collectAsState()
    val podcasts: com.ivor.ivormusic.ui.podcast.PodcastsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val library = remember(songs, liked, recent) { (songs + liked + recent).distinctBy { it.id } }
    val own = remember(playlists) { playlists.filterNot { isAutoMix(it.name) } }
    val search = rememberHomeSearch(viewModel, library, own)

    var kind by rememberSaveable { mutableStateOf(SearchKind.All) }
    var place by rememberSaveable { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // A new search starts on everything it found.
    LaunchedEffect(search.active) { if (!search.active) kind = SearchKind.All }
    val key = when (place) {
        0 -> BROWSE_CHARTS
        1 -> BROWSE_NEW
        else -> BROWSE_EXPLORE
    }
    LaunchedEffect(key, localOnly) { if (!localOnly) viewModel.loadMusicBrowse(key) }

    fun leave() {
        search.query = ""
        focusManager.clearFocus()
    }
    androidx.activity.compose.BackHandler(enabled = search.active || focused) { leave() }

    val keepQuery: () -> Unit = { search.query.trim().takeIf { it.isNotEmpty() }?.let(viewModel::addToSearchHistory) }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(top = contentPadding.calculateTopPadding() + 8.dp),
    ) {
        val typing by animateFloatAsState(if (search.active || focused) 1f else 0f, label = "searchTyping")
        Box(Modifier.onFocusChanged { focused = it.hasFocus }) {
            SearchPill(
                progress = { typing },
                query = search.query,
                onQueryChange = { search.query = it },
                editable = true,
                // The badge is a back arrow while searching and the way in before.
                onBack = { if (search.active || focused) leave() else focus.requestFocus() },
                onClear = { search.query = "" },
                focusRequester = focus,
                onSubmit = {
                    keepQuery()
                    focusManager.clearFocus()
                },
            )
        }
        Spacer(Modifier.height(12.dp))
        if (search.active) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(SearchKind.entries) { _, entry ->
                    MenuPill(stringResource(entry.label), entry == kind) { kind = entry }
                }
            }
        } else if (!localOnly && !(focused && history.isNotEmpty())) {
            ConnectedTabs(
                labels = listOf(
                    stringResource(R.string.filter_charts),
                    stringResource(R.string.filter_new_releases),
                    stringResource(R.string.listen_moods),
                ),
                selected = place,
                onSelect = { place = it },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 8.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
        ) {
            when {
                search.active && kind == SearchKind.All -> homeSearchResults(
                    search,
                    onPlaySongs = { list, song ->
                        keepQuery()
                        onPlaySongs(list, song)
                    },
                    onSongLongPress = onSongLongPress,
                    onOpenPage = { page ->
                        keepQuery()
                        onOpenPage(page)
                    },
                    followedFeeds = feeds.map { it.feedUrl },
                    onFollowPodcast = { show -> podcasts.addFeed(show.feedUrl) },
                )
                search.active -> searchKindRows(
                    state = search,
                    kind = kind,
                    onPlaySongs = { list, song ->
                        keepQuery()
                        onPlaySongs(list, song)
                    },
                    onSongLongPress = onSongLongPress,
                    onOpenPage = { page ->
                        keepQuery()
                        onOpenPage(page)
                    },
                    followedFeeds = feeds.map { it.feedUrl },
                    onFollowPodcast = { show -> podcasts.addFeed(show.feedUrl) },
                )
                (focused || localOnly) && history.isNotEmpty() -> searchHistoryRows(
                    history = history,
                    onPick = { search.query = it },
                    onForget = { viewModel.removeFromSearchHistory(it) },
                )
                !localOnly -> {
                    val mood = browse[BROWSE_MOOD]
                    val inMood = place == 2 && mood != null
                    val state = if (inMood) mood else browse[key]
                    musicBrowseItems(
                        // The moods come first on their own tab, ahead of the
                        // releases YouTube Music lists above them.
                        state = if (place == 2 && !inMood) {
                            state?.copy(shelves = state.shelves.sortedByDescending { shelf -> shelf.items.any { it is MusicShelfItem.Mood } })
                        } else {
                            state
                        },
                        moodTitle = if (inMood) mood?.title else null,
                        onCloseMood = { viewModel.closeMood() },
                        onRetry = { viewModel.loadMusicBrowse(if (inMood) BROWSE_MOOD else key, force = true) },
                        onLoadMore = { viewModel.loadMoreMusicBrowse(if (inMood) BROWSE_MOOD else key) },
                        onPlaylistClick = { onOpenPage(HomePage.Playlist(it)) },
                        onArtistClick = { onOpenPage(HomePage.Artist(it.name, it.id.takeIf { id -> id.startsWith("UC") })) },
                        onPlayTracks = onPlaySongs,
                        onMoodClick = { viewModel.openMood(it) },
                        onSongLongPress = onSongLongPress,
                        ranked = place == 0,
                    )
                }
            }
        }
    }
}

/** Recent searches, each a tap from being searched again. */
private fun LazyListScope.searchHistoryRows(history: List<String>, onPick: (String) -> Unit, onForget: (String) -> Unit) {
    item(key = "history-header") { SpotlightSectionHeader(title = stringResource(R.string.search_recent)) }
    itemsIndexed(history, key = { _, query -> "history-$query" }) { index, query ->
        ListRow(index, history.size, query, null, onClick = { onPick(query) }, leading = {
            Icon(
                Icons.Rounded.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp).size(24.dp),
            )
        }) {
            IconButton(onClick = { onForget(query) }) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.search_forget), modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** One kind of result on its own, as a list down the page. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun LazyListScope.searchKindRows(
    state: HomeSearchState,
    kind: SearchKind,
    onPlaySongs: (List<Song>, Song?) -> Unit,
    onSongLongPress: ((Song) -> Unit)?,
    onOpenPage: (HomePage) -> Unit,
    followedFeeds: List<String>,
    onFollowPodcast: (com.ivor.ivormusic.data.PodcastDirectoryShow) -> Unit,
) {
    val count = when (kind) {
        SearchKind.All, SearchKind.Songs -> state.songs.size
        SearchKind.Artists -> state.artists.size
        SearchKind.Albums -> state.albums.size
        SearchKind.Playlists -> state.playlists.size
        SearchKind.Podcasts -> state.podcasts.size
    }
    when (kind) {
        SearchKind.All, SearchKind.Songs -> itemsIndexed(state.songs, key = { _, song -> "kind-song-${song.id}" }) { index, song ->
            SongListRow(song, index, count, onLongClick = onSongLongPress?.let { press -> { press(song) } }) { onPlaySongs(state.songs, song) }
        }
        SearchKind.Artists -> itemsIndexed(state.artists, key = { _, artist -> "kind-artist-${artist.id ?: artist.name}" }) { index, artist ->
            ListRow(index, count, artist.name, null, onClick = { onOpenPage(HomePage.Artist(artist.name, artist.id)) }, leading = {
                RowArt(artist.photo, CircleShape, Icons.Rounded.Person)
            })
        }
        SearchKind.Albums -> itemsIndexed(state.albums) { index, page ->
            val (cover, artist) = state.albumCovers[page] ?: ("" to null)
            val title = when (page) {
                is HomePage.Playlist -> page.item.name
                is HomePage.DeviceAlbum -> page.name
                else -> ""
            }
            ListRow(index, count, title, artist, onClick = { onOpenPage(page) }, leading = {
                RowArt(cover.ifBlank { null }, RoundedCornerShape(14.dp), Icons.Rounded.Album)
            })
        }
        SearchKind.Playlists -> itemsIndexed(state.playlists, key = { _, list -> "kind-list-${list.id}" }) { index, list: PlaylistDisplayItem ->
            ListRow(index, count, list.name, list.uploaderName, onClick = { onOpenPage(HomePage.Playlist(list)) }, leading = {
                RowArt(list.thumbnailUrl, RoundedCornerShape(14.dp), Icons.AutoMirrored.Rounded.QueueMusic)
            })
        }
        SearchKind.Podcasts -> itemsIndexed(state.podcasts, key = { _, show -> "kind-show-${show.id}" }) { index, show ->
            val followed = followedFeeds.any { com.ivor.ivormusic.data.sameFeed(it, show.feedUrl) }
            ListRow(index, count, show.title, show.author, onClick = { if (!followed) onFollowPodcast(show) }, leading = {
                RowArt(show.artworkUrl, RoundedCornerShape(14.dp), Icons.Rounded.Podcasts)
            }) {
                IconButton(onClick = { onFollowPodcast(show) }, enabled = !followed) {
                    Icon(
                        if (followed) Icons.Rounded.Check else Icons.Rounded.Add,
                        contentDescription = stringResource(if (followed) R.string.podcast_find_following else R.string.podcast_find_follow),
                    )
                }
            }
        }
    }
    if (state.loading) {
        item(key = "kind-loading") {
            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
        }
    } else if (count == 0) {
        item(key = "kind-empty") {
            Text(
                stringResource(R.string.search_no_results),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            )
        }
    }
}

/**
 * A row of the Listen now pages' lists: its own segment of a group, the
 * group's outer corners round. [number] is its place in a chart.
 */
@Composable
internal fun SongListRow(
    song: Song,
    index: Int,
    count: Int,
    number: Int? = null,
    subtitle: String = song.artist,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val playing = com.ivor.ivormusic.ui.components.LocalNowPlaying.current.songId == song.id
    ListRow(
        index, count, song.title, subtitle,
        onClick = onClick,
        onLongClick = onLongClick,
        highlighted = playing,
        leading = {
            if (number != null) {
                Text(
                    "$number",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.width(30.dp),
                )
            }
            com.ivor.ivormusic.ui.components.SongArtwork(
                song,
                contentDescription = null,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
        },
    )
}

@Composable
internal fun ListRow(
    index: Int,
    count: Int,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
    subtitleLines: Int = 1,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val shape = if (highlighted) RoundedCornerShape(26.dp) else segmentedRowShape(index, count)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = if (index < count - 1) 2.dp else 0.dp)
            .clip(shape)
            .background(if (highlighted) scheme.secondaryContainer else scheme.surfaceContainer)
            .songRowClick(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val ink = if (highlighted) scheme.onSecondaryContainer else scheme.onSurface
            Text(title, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (highlighted) ink else scheme.onSurfaceVariant,
                    maxLines = subtitleLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

@Composable
private fun RowArt(url: String?, shape: Shape, placeholder: ImageVector) {
    com.ivor.ivormusic.ui.components.VideoThumbnail(
        thumbnailUrl = url,
        contentDescription = null,
        modifier = Modifier.size(52.dp).clip(shape),
        contentScale = ContentScale.Crop,
        showProgress = false,
        emptyIcon = placeholder,
        placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}
