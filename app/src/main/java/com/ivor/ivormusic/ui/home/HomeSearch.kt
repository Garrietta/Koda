package com.ivor.ivormusic.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import com.ivor.ivormusic.ui.components.pressSpring
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.ArtistItem
import com.ivor.ivormusic.data.PlaylistDisplayItem
import com.ivor.ivormusic.data.Song
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** An artist among the search results: one the library holds, or one YouTube Music found. */
internal data class SearchArtist(val name: String, val id: String?, val photo: String?)

/**
 * Home's search: what is typed, and what it finds. Results come from the
 * library at once and from YouTube Music once typing pauses; while there
 * is a query they take the place of the tiles.
 */
@Stable
internal class HomeSearchState {
    var query by mutableStateOf("")
    var loading by mutableStateOf(false)
    var songs by mutableStateOf<List<Song>>(emptyList())
    var artists by mutableStateOf<List<SearchArtist>>(emptyList())
    var albums by mutableStateOf<List<HomePage>>(emptyList())
    var albumCovers by mutableStateOf<Map<HomePage, Pair<String, String?>>>(emptyMap())
    var playlists by mutableStateOf<List<PlaylistDisplayItem>>(emptyList())
    var podcasts by mutableStateOf<List<com.ivor.ivormusic.data.PodcastDirectoryShow>>(emptyList())

    /** The search page is open over Home: the field has risen to the top and takes the typing. */
    var open by mutableStateOf(false)

    /** Where Home's own field sits, in the window, so the page's field can rise from there. */
    var fieldTop by mutableStateOf(0f)

    /** The page is on screen at all, opening, open or previewed by a pull: Home's own pill stands aside. */
    var peek by mutableStateOf(false)

    /** How far the pill was stretched down, in pixels, when a pull opened the page, so the opening grows on from there. */
    var openStretch = 0f

    val active: Boolean get() = query.isNotBlank()

    fun close() {
        open = false
        query = ""
    }
}

/** How long typing has to pause before YouTube Music is asked. */
private const val SEARCH_DEBOUNCE_MS = 350L

/**
 * Keeps [HomeSearchState]'s results in step with its query: the library's
 * own matches straight away, YouTube Music's after a pause, the slower
 * answer to an older query never replacing a newer one.
 */
@Composable
internal fun rememberHomeSearch(
    viewModel: HomeViewModel,
    library: List<Song>,
    playlists: List<PlaylistDisplayItem>,
): HomeSearchState {
    val state = remember { HomeSearchState() }
    val query = state.query.trim()
    LaunchedEffect(query, library, playlists) {
        if (query.isBlank()) {
            state.songs = emptyList(); state.artists = emptyList(); state.albums = emptyList()
            state.playlists = emptyList(); state.podcasts = emptyList(); state.loading = false
            return@LaunchedEffect
        }
        val local = librarySearch(query, library, playlists)
        state.songs = local.songs
        state.artists = local.artists
        state.albums = local.albums.map { it.page() }
        state.albumCovers = local.albums.associate { it.page() to ((it.cover ?: "") to it.artist) }
        state.playlists = local.playlists
        state.loading = true
        delay(SEARCH_DEBOUNCE_MS)
        val remote = coroutineScope {
            val songs = async { viewModel.searchYouTube(query) }
            val artists = async { viewModel.searchArtists(query) }
            val albums = async { viewModel.searchAlbums(query) }
            val lists = async { viewModel.searchPlaylists(query) }
            // Shows from Apple Podcasts, followed by their RSS feeds.
            val shows = async {
                try {
                    com.ivor.ivormusic.data.ApplePodcastSearch.search(query).take(SEARCH_SHELF)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    com.ivor.ivormusic.util.KLog.w("HomeSearch", "Podcast search failed", e)
                    emptyList()
                }
            }
            RemoteResults(songs.await(), artists.await(), albums.await(), lists.await(), shows.await())
        }
        if (state.query.trim() != query) return@LaunchedEffect
        state.songs = (local.songs + remote.songs).distinctBy { it.id }.take(SEARCH_SONGS)
        val knownArtists = local.artists.mapTo(HashSet()) { it.name.lowercase() }
        state.artists = (local.artists + remote.artists.filter { it.name.lowercase() !in knownArtists }
            .map { SearchArtist(it.name, it.id.takeIf { id -> id.startsWith("UC") }, it.thumbnailUrl) }).take(SEARCH_SHELF)
        val knownAlbums = local.albums.mapTo(HashSet()) { it.name.lowercase() }
        val remoteAlbums = remote.albums.filter { it.name.lowercase() !in knownAlbums }
        state.albums = (local.albums.map { it.page() } + remoteAlbums.map { HomePage.Playlist(it) }).take(SEARCH_SHELF)
        state.albumCovers = local.albums.associate { it.page() to ((it.cover ?: "") to it.artist) } +
            remoteAlbums.associate { HomePage.Playlist(it) to ((it.thumbnailUrl ?: "") to it.uploaderName) }
        val knownLists = local.playlists.mapTo(HashSet()) { it.id }
        state.playlists = (local.playlists + remote.playlists.filter { it.id !in knownLists }).take(SEARCH_SHELF)
        state.podcasts = remote.podcasts
        state.loading = false
    }
    return state
}

private class RemoteResults(
    val songs: List<Song>,
    val artists: List<ArtistItem>,
    val albums: List<PlaylistDisplayItem>,
    val playlists: List<PlaylistDisplayItem>,
    val podcasts: List<com.ivor.ivormusic.data.PodcastDirectoryShow>,
)

/** What the library itself holds that matches a query, before anything is asked of the network. */
internal class LocalResults(
    val songs: List<Song>,
    val artists: List<SearchArtist>,
    val albums: List<LibraryAlbum>,
    val playlists: List<PlaylistDisplayItem>,
)

private const val SEARCH_SONGS = 12
private const val SEARCH_SHELF = 12

/** The library's own matches for [query]: songs by title or artist, artists, albums and playlists by name. */
internal fun librarySearch(query: String, library: List<Song>, playlists: List<PlaylistDisplayItem>): LocalResults {
    val q = query.trim()
    if (q.isBlank()) return LocalResults(emptyList(), emptyList(), emptyList(), emptyList())
    val songs = library.filter { it.title.contains(q, true) || it.artist.contains(q, true) }
        .distinctBy { it.id }.take(SEARCH_SONGS)
    val artists = libraryArtists(library.filter { it.artist.contains(q, true) }, emptyList(), emptyMap(), emptyMap())
        .map { SearchArtist(it.name, it.id, it.photo) }.take(SEARCH_SHELF)
    val albums = libraryAlbums(library.filter { it.album.contains(q, true) }, emptyMap()).take(SEARCH_SHELF)
    val lists = playlists.filter { it.name.contains(q, true) }.take(SEARCH_SHELF)
    return LocalResults(songs, artists, albums, lists)
}

/** The search pill's height, on Home and at the top of the search page alike. */
private val SEARCH_FIELD_HEIGHT = 64.dp

/**
 * The search field at the top of Home, a pill with the search badge in
 * it. A tap opens the search page: the pill rises from here to the top of
 * the screen and takes the typing ([HomeSearchPage]); while it is open
 * this one stands aside, invisible, keeping its place.
 */
@Composable
internal fun HomeSearchField(state: HomeSearchState, modifier: Modifier = Modifier) {
    Box(
        modifier
            .onGloballyPositioned { state.fieldTop = it.positionInWindow().y }
            .graphicsLayer { alpha = if (state.open || state.peek) 0f else 1f },
    ) {
        SearchPill(
            progress = { 0f },
            query = "",
            onQueryChange = {},
            editable = false,
            onBack = {},
            onClear = {},
            modifier = Modifier.clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClickLabel = stringResource(R.string.search_hint),
                role = Role.Button,
            ) { state.open = true },
        )
    }
}

/**
 * The pill itself: the badge, then the hint or the query. On the search
 * page the badge turns into a back arrow as the pill rises ([progress] 0
 * on Home, 1 at the top).
 */
@Composable
internal fun SearchPill(
    progress: () -> Float,
    query: String,
    onQueryChange: (String) -> Unit,
    editable: Boolean,
    onBack: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    onSubmit: () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val (badge, onBadge) = BlockKind.Explore.colors(scheme)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .height(SEARCH_FIELD_HEIGHT)
            .clip(CircleShape)
            .background(scheme.surfaceContainer)
            .padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(badge)
                .then(if (editable) Modifier.clickable(onClickLabel = stringResource(R.string.action_back), role = Role.Button, onClick = onBack) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Search,
                contentDescription = null,
                tint = onBadge,
                modifier = Modifier.size(24.dp).graphicsLayer {
                    val p = progress().coerceIn(0f, 1f)
                    alpha = 1f - p
                    rotationZ = -90f * p
                },
            )
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = if (editable) stringResource(R.string.action_back) else null,
                tint = onBadge,
                modifier = Modifier.size(24.dp).graphicsLayer {
                    val p = progress().coerceIn(0f, 1f)
                    alpha = p
                    rotationZ = 90f * (1f - p)
                },
            )
        }
        Spacer(Modifier.width(14.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    stringResource(R.string.search_hint),
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (editable) {
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleSmall.copy(color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
                )
            }
        }
        if (editable && query.isNotEmpty()) {
            IconButton(onClick = onClear) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_clear))
            }
        }
    }
}

/** The search page's spring: a little give at the top, Material 3 Expressive's way. */
private val SEARCH_PAGE_SPRING = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.78f, stiffness = 420f)

/**
 * The search page, over Home. Opening it, Home's pill rises to the top
 * of the screen on a spring while the page comes up behind it; with
 * nothing typed it is a place to start (recent searches, places to
 * browse, what was just played), and as soon as something is typed live
 * results take its place, changing with every letter. Back, or the arrow
 * the badge turned into, closes it and the pill settles back into Home.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun HomeSearchPage(
    state: HomeSearchState,
    topInset: androidx.compose.ui.unit.Dp,
    bottomInset: androidx.compose.ui.unit.Dp,
    history: List<String>,
    onRemember: (String) -> Unit,
    onForget: (String) -> Unit,
    recent: List<Song>,
    onRecent: (Song) -> Unit,
    onBrowse: (BlockKind, androidx.compose.ui.geometry.Rect?) -> Unit,
    onPlaySongs: (List<Song>, Song?) -> Unit,
    onSongLongPress: ((Song) -> Unit)?,
    onOpenPage: (HomePage) -> Unit,
    followedFeeds: List<String>,
    onFollowPodcast: (com.ivor.ivormusic.data.PodcastDirectoryShow) -> Unit,
    /**
     * How far, in pixels, a pull down on Home has stretched the pill: its
     * container drops into the room the pulled blocks leave, like a tile
     * being drawn down into its page.
     */
    stretch: () -> Float = { 0f },
) {
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(state.open) {
        progress.animateTo(if (state.open) 1f else 0f, SEARCH_PAGE_SPRING)
        if (!state.open) state.openStretch = 0f
    }
    val shown: () -> Float = { progress.value }
    // How far below the pill its container reaches: under a pull, the pull's
    // stretch; while opening from one, that stretch carried into the growth.
    val drop: () -> Float = {
        if (state.open || progress.value > 0f) state.openStretch * (1f - progress.value.coerceIn(0f, 1f))
        else stretch()
    }
    // Read through a derived state, so the page does not recompose on every
    // frame of its spring, only when it comes and goes.
    val visible by remember { androidx.compose.runtime.derivedStateOf { state.open || progress.value > 0f || drop() > 0.5f } }
    androidx.compose.runtime.SideEffect { state.peek = visible }
    if (!visible) return

    val scheme = MaterialTheme.colorScheme
    val density = androidx.compose.ui.platform.LocalDensity.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var pageTop by remember { mutableStateOf(0f) }
    fun close() {
        if (state.query.isNotBlank()) onRemember(state.query.trim())
        focusManager.clearFocus()
        keyboard?.hide()
        state.close()
    }
    androidx.activity.compose.BackHandler(enabled = state.open) { close() }
    LaunchedEffect(state.open) {
        if (state.open) {
            // Once the pill is on its way up, so the keyboard rises with it.
            delay(60)
            runCatching { focus.requestFocus() }
        }
    }

    val restTop = with(density) { (topInset + 8.dp).toPx() }
    val contentTop = topInset + 8.dp + SEARCH_FIELD_HEIGHT + 12.dp
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { pageTop = it.positionInWindow().y }
            // Nothing under the page takes a touch while it is up.
            .pointerInput(state.open) {
                if (state.open) awaitPointerEventScope { while (true) awaitPointerEvent() }
            },
    ) {
        // The page grows out of the pill as a tile's page grows out of the
        // tile: a rounded window from the pill's own rectangle to the whole
        // screen, with the page's ground and contents seen through it.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = shown().coerceIn(0f, 1f)
                    val inset = 14.dp.toPx() * (1f - p)
                    val pillTop = state.fieldTop - pageTop
                    val top = pillTop * (1f - p)
                    val from = pillTop + SEARCH_FIELD_HEIGHT.toPx() + drop()
                    val bottom = from + (size.height - from) * p
                    val radius = SEARCH_FIELD_HEIGHT.toPx() / 2f * (1f - p)
                    shape = SearchRevealWindow(inset, top, size.width - inset, bottom, radius)
                    clip = true
                },
        ) {
        // The pill's own color while it is a pill being drawn down, the
        // page's as it opens.
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(androidx.compose.ui.graphics.lerp(scheme.surfaceContainer, scheme.background, (progress.value * 1.6f).coerceIn(0f, 1f)))
                },
        )
        // What the page holds, rising a little as it fades in under the pill.
        LazyColumn(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = ((shown() - 0.3f) / 0.7f).coerceIn(0f, 1f)
                    alpha = p
                    translationY = (1f - shown().coerceIn(0f, 1f)) * 48.dp.toPx()
                },
            contentPadding = PaddingValues(top = contentTop, bottom = bottomInset + 24.dp),
        ) {
            if (state.active) {
                homeSearchResults(
                    state,
                    onPlaySongs = { list, song ->
                        onRemember(state.query.trim())
                        onPlaySongs(list, song)
                    },
                    onSongLongPress = onSongLongPress,
                    onOpenPage = { page ->
                        onRemember(state.query.trim())
                        onOpenPage(page)
                    },
                    followedFeeds = followedFeeds,
                    onFollowPodcast = onFollowPodcast,
                )
            } else {
                searchStart(
                    history = history,
                    onPick = { state.query = it },
                    onForget = onForget,
                    recent = recent,
                    onRecent = onRecent,
                    onBrowse = onBrowse,
                )
            }
        }
        // The page's own ground behind the status bar and the pill, so what
        // scrolls up passes under them rather than showing round the pill.
        Box(
            Modifier
                .fillMaxWidth()
                .height(contentTop - 4.dp)
                .graphicsLayer { alpha = ((shown() - 0.3f) / 0.7f).coerceIn(0f, 1f) }
                .background(scheme.background),
        )
        }
        // The pill, rising from where it sits on Home to the top.
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val from = state.fieldTop - pageTop
                    translationY = from + (restTop - from) * shown()
                },
        ) {
            SearchPill(
                progress = shown,
                query = state.query,
                onQueryChange = { state.query = it },
                editable = true,
                onBack = ::close,
                onClear = { state.query = "" },
                focusRequester = focus,
                onSubmit = {
                    if (state.query.isNotBlank()) onRemember(state.query.trim())
                    keyboard?.hide()
                },
            )
        }
    }
}

/** A rounded rectangle at a place of its own inside the layer: the search page's growing window. */
private class SearchRevealWindow(
    private val left: Float,
    private val top: Float,
    private val right: Float,
    private val bottom: Float,
    private val radius: Float,
) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline = androidx.compose.ui.graphics.Outline.Rounded(
        androidx.compose.ui.geometry.RoundRect(
            left, top, right, maxOf(bottom, top), androidx.compose.ui.geometry.CornerRadius(radius.coerceAtLeast(0f)),
        ),
    )
}

/** The page before anything is typed: recent searches, places to browse, and what was just played. */
@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.searchStart(
    history: List<String>,
    onPick: (String) -> Unit,
    onForget: (String) -> Unit,
    recent: List<Song>,
    onRecent: (Song) -> Unit,
    onBrowse: (BlockKind, androidx.compose.ui.geometry.Rect?) -> Unit,
) {
    if (history.isNotEmpty()) {
        item(key = "start-history-header") { SpotlightSectionHeader(title = stringResource(R.string.search_recent)) }
        items(history.take(6), key = { "start-history-$it" }) { query ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .animateItem()
                    .clickable(onClickLabel = query, role = Role.Button) { onPick(query) }
                    .padding(start = 20.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    query,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onForget(query) }) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.search_forget),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
    item(key = "start-browse-header") { SpotlightSectionHeader(title = stringResource(R.string.search_browse)) }
    item(key = "start-browse") {
        val scheme = MaterialTheme.colorScheme
        val tiles = SMALL_BLOCKS.map { it.kind to it } +
            listOf(BlockKind.Episodes to SmallBlock(BlockKind.Episodes, Icons.Rounded.Podcasts, R.string.filter_podcasts, CircleShape))
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            tiles.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (kind, tile) ->
                        val (container, onContainer) = kind.colors(scheme)
                        var bounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                        val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                        Row(
                            Modifier
                                .weight(1f)
                                .height(72.dp)
                                .onGloballyPositioned { bounds = it.boundsInRoot() }
                                .pressSpring(press)
                                .clip(RoundedCornerShape(24.dp))
                                .background(container)
                                .clickable(
                                    interactionSource = press,
                                    indication = androidx.compose.foundation.LocalIndication.current,
                                    role = Role.Button,
                                ) { onBrowse(kind, bounds) }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(tile.icon, contentDescription = null, tint = onContainer, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(
                                stringResource(tile.label),
                                style = MaterialTheme.typography.titleSmall,
                                color = onContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    if (recent.isNotEmpty()) {
        item(key = "start-recent-header") { SpotlightSectionHeader(title = stringResource(R.string.search_jump_back)) }
        item(key = "start-recent") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(recent.take(12), key = { "start-recent-${it.id}" }) { song ->
                    ResultCell(song.title, song.artist, song.thumbnailUrl, RoundedCornerShape(28.dp), Icons.Rounded.Album) {
                        onRecent(song)
                    }
                }
            }
        }
    }
}

/** A show found by search: its cover, its name and publisher, and Follow (or Following). */
@Composable
private fun PodcastResultCell(show: com.ivor.ivormusic.data.PodcastDirectoryShow, followed: Boolean, onFollow: () -> Unit) {
    Column(
        Modifier
            .width(132.dp)
            .clickable(enabled = !followed, onClickLabel = stringResource(R.string.podcast_find_follow), role = Role.Button, onClick = onFollow),
    ) {
        Box(Modifier.size(132.dp).clip(RoundedCornerShape(28.dp))) {
            com.ivor.ivormusic.ui.components.VideoThumbnail(
                thumbnailUrl = show.artworkUrl,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                showProgress = false,
                emptyIcon = Icons.Rounded.Podcasts,
                placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (followed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (followed) Icons.Rounded.Check else Icons.Rounded.Add,
                    contentDescription = stringResource(if (followed) R.string.podcast_find_following else R.string.podcast_find_follow),
                    tint = if (followed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(show.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Text(
            show.author.ifBlank { stringResource(R.string.filter_podcasts) },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The results on the search page: songs to play, then artists, albums and
 * playlists to open as pages over Home, then podcasts to follow.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
internal fun LazyListScope.homeSearchResults(
    state: HomeSearchState,
    onPlaySongs: (List<Song>, Song?) -> Unit,
    onSongLongPress: ((Song) -> Unit)?,
    onOpenPage: (HomePage) -> Unit,
    followedFeeds: List<String> = emptyList(),
    onFollowPodcast: (com.ivor.ivormusic.data.PodcastDirectoryShow) -> Unit = {},
) {
    if (state.songs.isNotEmpty()) {
        item(key = "search-songs-header") { SpotlightSectionHeader(title = stringResource(R.string.cat_songs)) }
        items(state.songs, key = { "search-song-${it.id}" }) { song ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = { onPlaySongs(state.songs, song) },
                        onLongClick = onSongLongPress?.let { press -> { press(song) } },
                    )
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                com.ivor.ivormusic.ui.components.SongArtwork(
                    song,
                    contentDescription = null,
                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    if (state.artists.isNotEmpty()) {
        item(key = "search-artists-header") { SpotlightSectionHeader(title = stringResource(R.string.cat_artists)) }
        item(key = "search-artists") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(state.artists, key = { it.id ?: it.name }) { artist ->
                    ResultCell(artist.name, null, artist.photo, CircleShape, Icons.Rounded.Person, centered = true) {
                        onOpenPage(HomePage.Artist(artist.name, artist.id))
                    }
                }
            }
        }
    }
    if (state.albums.isNotEmpty()) {
        item(key = "search-albums-header") { SpotlightSectionHeader(title = stringResource(R.string.cat_albums)) }
        item(key = "search-albums") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                itemsIndexed(state.albums) { index, page ->
                    val (cover, artist) = state.albumCovers[page] ?: ("" to null)
                    val title = when (page) {
                        is HomePage.Playlist -> page.item.name
                        is HomePage.DeviceAlbum -> page.name
                        else -> ""
                    }
                    ResultCell(title, artist, cover.ifBlank { null }, ALBUM_SHAPES[index % ALBUM_SHAPES.size].toShape(), Icons.Rounded.Album) {
                        onOpenPage(page)
                    }
                }
            }
        }
    }
    if (state.playlists.isNotEmpty()) {
        item(key = "search-playlists-header") { SpotlightSectionHeader(title = stringResource(R.string.filter_playlists)) }
        item(key = "search-playlists") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(state.playlists, key = { it.id }) { list ->
                    ResultCell(list.name, list.uploaderName, list.thumbnailUrl, RoundedCornerShape(28.dp), Icons.AutoMirrored.Rounded.QueueMusic) {
                        onOpenPage(HomePage.Playlist(list))
                    }
                }
            }
        }
    }
    if (state.podcasts.isNotEmpty()) {
        item(key = "search-podcasts-header") { SpotlightSectionHeader(title = stringResource(R.string.filter_podcasts)) }
        item(key = "search-podcasts") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(state.podcasts, key = { it.id }) { show ->
                    val followed = followedFeeds.any { com.ivor.ivormusic.data.sameFeed(it, show.feedUrl) }
                    PodcastResultCell(show, followed) { onFollowPodcast(show) }
                }
            }
        }
    }
    if (state.loading) {
        item(key = "search-loading") {
            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
        }
    } else if (state.songs.isEmpty() && state.artists.isEmpty() && state.albums.isEmpty() && state.playlists.isEmpty() && state.podcasts.isEmpty()) {
        item(key = "search-empty") {
            Text(
                stringResource(R.string.search_no_results),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            )
        }
    }
}

@Composable
private fun ResultCell(
    title: String,
    subtitle: String?,
    art: String?,
    shape: androidx.compose.ui.graphics.Shape,
    placeholder: androidx.compose.ui.graphics.vector.ImageVector,
    centered: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier.width(132.dp).clickable(onClickLabel = title, role = Role.Button, onClick = onClick),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(Modifier.size(132.dp).clip(shape)) {
            com.ivor.ivormusic.ui.components.VideoThumbnail(
                thumbnailUrl = art,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                showProgress = false,
                emptyIcon = placeholder,
                placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
        }
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
