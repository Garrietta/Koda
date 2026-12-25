package com.ivor.ivormusic.ui.library

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.DjVoiceRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.ui.home.HomeViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The AI DJ: generates a mix from the user's library via the Google AI API,
 * guided by the custom prompt in Settings. The result can be played right
 * away or saved as a local playlist.
 *
 * With DJ voice enabled, the DJ's intro lines are synthesized with the
 * device's text-to-speech and interleaved with the songs in the queue,
 * Spotify AI DJ style. Intros are skippable queue items and never touch
 * listening history.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiDjScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Song?) -> Unit,
    /** Play a set in order, with the DJ between its songs: the set, then the listener's recent and liked songs. */
    onPlayDjSet: (AiDjMix, List<Song>, List<Song>) -> Unit,
    onShuffleQueue: (List<Song>) -> Unit = {},
    onOpenSettings: () -> Unit,
    contentPadding: PaddingValues,
    // A tab has nowhere to go back to: the pill-bar tab hides the back arrow.
    showBack: Boolean = true,
    // Hoisted by the caller when the screen is a tab, so re-tapping the tab
    // scrolls to the top and the position survives a tab switch.
    listState: androidx.compose.foundation.lazy.LazyListState? = null,
) {
    val context = LocalContext.current
    val repository = remember { AiDjRepository(context.applicationContext) }
    val voiceRepository = remember { DjVoiceRepository(context.applicationContext) }
    val crateDj = remember { com.ivor.ivormusic.data.crate.CrateDj(context.applicationContext) }
    val crate by crateDj.reading.collectAsState()
    val djVoiceEnabled by repository.djVoiceEnabled.collectAsState()
    val likedSongs by viewModel.likedSongs.collectAsState()
    val playHistory by viewModel.playHistory.collectAsState()

    // Recent plays: last 30, newest first, podcasts excluded — the familiar
    // pool for the instant mix, same construction as MusicService's auto-DJ.
    // The page used to generate from liked + downloaded songs only, which
    // has no discovery mechanism at all — every page mix came out 100%
    // liked. The instant mix is 60% familiar (recent + liked) and 40%
    // YouTube-search-resolved discoveries, placed by flow rather than a
    // fixed cadence (see generateInstantMix).
    val recent = remember(playHistory) {
        val seen = HashSet<String>()
        val out = mutableListOf<Song>()
        for (entry in playHistory) {
            if (entry.source == SongSource.PODCAST) continue
            if (!seen.add(entry.songId)) continue
            out += Song.fromYouTube(
                videoId = entry.songId,
                title = entry.title,
                artist = entry.artist,
                album = entry.album,
                duration = entry.duration,
                thumbnailUrl = entry.thumbnailUrl,
            )
            if (out.size >= 30) break
        }
        out
    }

    // Anything played, liked or already picked is something to make a set of.
    val canMake = recent.isNotEmpty() || likedSongs.isNotEmpty() || crate.songs.isNotEmpty()

    var generating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Open on the cached mix when one exists; only the Generate and New mix
    // buttons put another in its place.
    val cachedMix by repository.cachedMix.collectAsState()
    var mix by remember { mutableStateOf<AiDjMix?>(null) }
    LaunchedEffect(cachedMix) { if (mix == null) mix = cachedMix }
    // Made overnight, or while this page was closed, by another instance.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repository.reloadCachedMix() }
        crateDj.isReady()
    }
    // Its lines are said while the page is being looked at, so that they are
    // there when Play is pressed. Nothing waits for it.
    LaunchedEffect(mix, djVoiceEnabled) {
        val shown = mix ?: return@LaunchedEffect
        if (djVoiceEnabled) voiceRepository.warmupMix(shown) {}
    }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // A set is picked from the crate, which was filled beforehand, so it is
    // here as soon as it is asked for. The AI is only waited for by somebody
    // whose crate is still empty.
    fun generate() {
        if (generating) return
        generating = true
        error = null
        scope.launch {
            try {
                val made = crateDj.nextSet(listOfNotNull(mix?.title))
                    ?: if (repository.canAskGemini()) repository.generateInstantMix(recent, likedSongs).getOrNull() else null
                if (made == null) {
                    error = context.getString(R.string.crate_nothing_yet)
                    com.ivor.ivormusic.work.DjPrebuildWorker.fillNow(context)
                } else {
                    repository.cacheMix(made)
                    mix = made
                }
            } finally {
                generating = false
            }
        }
    }

    fun playMix(mix: AiDjMix) = onPlayDjSet(mix, recent, likedSongs)

    /**
     * Save the mix as a local playlist. Hoisted so the TopAppBar overflow
     * menu can reach it as well as the body.
     */
    fun saveAsPlaylist(mix: AiDjMix) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val date = SimpleDateFormat(
                    "MMM d", Locale.getDefault()
                ).format(Date())
                viewModel.createLocalPlaylistWithSongs(
                    name = "${mix.title} • $date",
                    description = mix.tracks.mapNotNull { it.djLine }
                        .take(3).joinToString(" / "),
                    songs = mix.tracks.map { it.song },
                )
            } finally {
                saving = false
            }
        }
    }

    // Collapsible hero header, the playlist page's pattern: how far the hero
    // has scrolled away drives the app bar fade and the artwork parallax.
    // Kept as State objects read only inside graphicsLayer/drawBehind lambdas,
    // so a scroll never recomposes the page.
    val listState = listState ?: rememberLazyListState()
    val headerCollapse = remember {
        derivedStateOf {
            val header = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }
            when {
                header == null -> 1f
                header.size <= 0 -> 0f
                else -> (-header.offset.toFloat() / header.size).coerceIn(0f, 1f)
            }
        }
    }
    val barAlpha = remember {
        derivedStateOf { (headerCollapse.value / 0.55f).coerceIn(0f, 1f) }
    }
    // The AI DJ page's OWN ground, not the shared playlist ground: the
    // shared ground is primary-family, and so is the now-playing pill that
    // floats over this page — scrolled far down, the pill's edge vanished
    // into the page behind it. The DJ ground is the tertiary family
    // instead (see aiDjPageGround): still dynamic, still flat the whole
    // way down, but always a different hue family from the pill, so bar
    // and background stay distinguishable however the theme moves. The
    // hero dissolves into it and the track list stands on it, exactly as
    // the shared ground works everywhere else — only the family differs.
    val ground = aiDjPageGround()

    Scaffold(
        topBar = {
            // The bar settles into the page's ground: transparent over the
            // hero, fading to the ground as the header scrolls away.
            Box(modifier = Modifier.drawBehind { drawRect(ground, alpha = barAlpha.value) }) {
                TopAppBar(
                    title = {
                        Text(
                            mix?.title ?: stringResource(R.string.aidj_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.graphicsLayer {
                                alpha = barAlpha.value
                                translationY = (1f - barAlpha.value) * 20.dp.toPx()
                            },
                        )
                    },
                    navigationIcon = {
                        if (showBack) {
                            IconButton(onClick = onBack) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.action_back),
                                )
                            }
                        }
                    },
                    actions = {
                        if (mix != null) {
                            var menuOpen by remember { mutableStateOf(false) }
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(
                                    Icons.Rounded.MoreVert,
                                    contentDescription = stringResource(R.string.cd_more_options),
                                )
                            }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.aidj_save_playlist)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.PlaylistAdd,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        mix?.let { saveAsPlaylist(it) }
                                    },
                                    enabled = !saving,
                                )
                            }
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                Icons.Rounded.Settings,
                                contentDescription = stringResource(R.string.aidj_open_settings),
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent,
                    ),
                )
            }
        }
    ) { padding ->
        when {
            generating && mix == null -> {
                AiDjBusy(
                    message = stringResource(R.string.aidj_generating),
                    progress = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                )
            }
            else -> {
                val currentMix = mix
                val currentError = error
                // Read here, in the composable body: the LazyColumn's DSL
                // scope below is not a @Composable context, so a
                // CompositionLocal read inside it does not compile.
                val nowPlaying = com.ivor.ivormusic.ui.components.LocalNowPlaying.current
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ground),
                    contentPadding = PaddingValues(
                        bottom = contentPadding.calculateBottomPadding() + 24.dp,
                    ),
                ) {
                    // Header: the same as every Home page's (For you, Recent,
                    // Podcasts): the mix's own covers set in expressive shapes,
                    // its name, and one row of pills - Play all, Shuffle, New
                    // mix, Download. The top bar above keeps the menu and
                    // settings, and the back arrow outside a Home tile.
                    item(key = "dj_header") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            val heroCovers = remember(currentMix) {
                                currentMix?.tracks.orEmpty()
                                    .map { it.song }
                                    .distinctBy { it.albumArtUri ?: it.thumbnailUrl }
                                    .take(com.ivor.ivormusic.ui.home.HERO_COVER_COUNT)
                                    .map {
                                        com.ivor.ivormusic.ui.home.HeroCover(
                                            it.albumArtUri?.toString() ?: it.thumbnailUrl,
                                            it.albumArtUri?.toString() ?: it.highResThumbnailUrl,
                                        )
                                    }
                            }
                            com.ivor.ivormusic.ui.home.BlockPageHero(
                                title = currentMix?.title ?: stringResource(R.string.aidj_title),
                                covers = heroCovers,
                                topInset = (padding.calculateTopPadding() - 48.dp).coerceAtLeast(0.dp),
                                onPlay = currentMix?.let { m -> { playMix(m) } },
                                // Shuffle plays the mix's tracks as a plain shuffled
                                // queue; the DJ mix itself (Play all) stays in order.
                                onShuffle = currentMix?.let { m -> { onShuffleQueue(m.tracks.map { it.song }) } },
                                // A new mix and the download are pills in the same row,
                                // as every page's extras are. Before the first mix,
                                // making one is the page's only action, so it is the
                                // filled pill.
                                extras = {
                                    val height = Modifier.height(com.ivor.ivormusic.ui.home.HERO_BUTTON_HEIGHT)
                                    val label: @Composable () -> Unit = {
                                        Icon(
                                            if (currentMix == null) Icons.Rounded.AutoAwesome else Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(com.ivor.ivormusic.ui.home.HERO_ICON_SIZE),
                                        )
                                        Spacer(Modifier.size(com.ivor.ivormusic.ui.home.HERO_ICON_GAP))
                                        Text(
                                            if (currentMix == null) stringResource(R.string.aidj_generate)
                                            else stringResource(R.string.aidj_new_mix)
                                        )
                                    }
                                    val pad = com.ivor.ivormusic.ui.home.HERO_BUTTON_PADDING
                                    if (currentMix == null) {
                                        Button(onClick = ::generate, enabled = canMake, modifier = height, contentPadding = pad) { label() }
                                    } else {
                                        FilledTonalButton(onClick = ::generate, enabled = canMake, modifier = height, contentPadding = pad) { label() }
                                        com.ivor.ivormusic.ui.downloads.MusicPlaylistDownloadAction(
                                            playlistId = "aidj-mix",
                                            playlistTitle = currentMix.title,
                                            songs = currentMix.tracks.map { it.song },
                                            modifier = height,
                                            contentPadding = pad,
                                            compact = true,
                                        )
                                    }
                                },
                                // Play all and Shuffle, then New mix and Download under them.
                                pillsPerRow = 2,
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = PLAYLIST_GUTTER)
                            ) {
                                if (currentMix == null) {
                                    Text(
                                        stringResource(R.string.aidj_intro),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = aiDjOnGround().copy(alpha = 0.8f),
                                        modifier = Modifier.padding(top = 14.dp, bottom = 12.dp),
                                    )
                                }
                                if (currentError != null) {
                                    Text(
                                        currentError,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                    if (currentMix != null) {
                        val tracks = currentMix.tracks
                        item {
                            TrackSectionHeader(
                                countLabel = trackCountLabel(tracks.map { it.song }),
                                manageEnabled = false,
                                canEdit = false,
                                onToggleEdit = {},
                                ink = aiDjOnGround(),
                            )
                        }
                        itemsIndexed(
                            tracks,
                            key = { _, track -> "dj_${track.song.id}" },
                        ) { index, track ->
                            val song = track.song
                            val isFirstTrack = index == 0
                            val isLastTrack = index == tracks.lastIndex
                            // The playlist page's connected group: rows sit
                            // flush inside one visual container — round outer
                            // corners, small seams — with the group's 20dp
                            // inset on the item, so the geometry is the same
                            // by the same tokens, not by matching numbers.
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = 20.dp,
                                        end = 20.dp,
                                        top = if (isFirstTrack) 12.dp else 0.dp,
                                        bottom = if (isLastTrack) 16.dp else ListItemDefaults.SegmentedGap
                                    )
                            ) {
                                PlaylistTrackRow(
                                    song = song,
                                    isCurrent = nowPlaying.songId == song.id,
                                    isPlaying = nowPlaying.isPlaying,
                                    manageEnabled = false,
                                    reorderEnabled = false,
                                    isDragging = false,
                                    dragHandleModifier = Modifier,
                                    onClick = {
                                        onPlayQueue(
                                            tracks.map { it.song },
                                            song,
                                        )
                                    },
                                    onRemove = {},
                                    extraLine = track.djLine,
                                    topCorner = if (isFirstTrack) 16.dp else 4.dp,
                                    bottomCorner = if (isLastTrack) 16.dp else 4.dp,
                                    rowSurface = aiDjRaisedSurface(),
                                    rowInk = aiDjOnGround(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A 4-point sparkle star centered at (cx, cy) with radius r. */
private fun sparklePath(cx: Float, cy: Float, r: Float): Path {
    val k = 0.14f
    return Path().apply {
        moveTo(cx, cy - r)
        cubicTo(cx + r * k, cy - r * k, cx + r * k, cy - r * k, cx + r, cy)
        cubicTo(cx + r * k, cy + r * k, cx + r * k, cy + r * k, cx, cy + r)
        cubicTo(cx - r * k, cy + r * k, cx - r * k, cy + r * k, cx - r, cy)
        cubicTo(cx - r * k, cy - r * k, cx - r * k, cy - r * k, cx, cy - r)
        close()
    }
}

@Composable
private fun AiDjBusy(
    message: String,
    progress: Float?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 48.dp),
        ) {
            if (progress == null) {
                CircularProgressIndicator()
            } else {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
