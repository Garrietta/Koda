package com.ivor.ivormusic.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.MusicQueueItem
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.ui.components.pressSpring
import com.ivor.ivormusic.ui.player.PlayerViewModel
import com.ivor.ivormusic.ui.player.rememberPlayerHaptics
import com.ivor.ivormusic.ui.player.rememberSmoothProgress
import kotlinx.coroutines.launch

/*
 * The top of the Listen now Home: the playing song in its cover's color,
 * with the queue as a carousel. The wide cover is the song playing and the
 * slim ones beside it are the songs after it; tapping one plays it, and the
 * covers slide along as the color changes. With nothing playing it holds
 * the last songs played, ready to start.
 */

/** One cover in the carousel. [distance] is how many songs after the playing one it stands; -1 is the one before. */
internal data class HeroCard(val key: String, val song: Song, val distance: Int)

/** Covers kept laid out beyond the ones in view, so one coming in or going out has a width to move from. */
private const val CARDS_AHEAD = 3

/** The carousel over [queue]: the playing song, the one before it and the next few. The DJ's spoken lines are not covers. */
internal fun heroCards(queue: List<MusicQueueItem>, currentId: String?): List<HeroCard> {
    val at = queue.indexOfFirst { it.id == currentId }
    if (at < 0) return emptyList()
    fun spoken(item: MusicQueueItem) = item.song.id.startsWith(StatsRepository.DJ_INTRO_ID_PREFIX)
    // While the DJ talks, the cover is already the song being introduced.
    val playing = if (spoken(queue[at])) queue.drop(at).indexOfFirst { !spoken(it) }.let { if (it < 0) at else at + it } else at
    val before = queue.subList(0, playing).lastOrNull { !spoken(it) }
    val after = queue.asSequence().drop(playing + 1).filterNot(::spoken).take(CARDS_AHEAD).toList()
    return buildList {
        before?.let { add(HeroCard(it.id, it.song, -1)) }
        add(HeroCard(queue[playing].id, queue[playing].song, 0))
        after.forEachIndexed { index, item -> add(HeroCard(item.id, item.song, index + 1)) }
    }
}

/** The carousel with nothing playing: what was played last. */
internal fun recentCards(recent: List<Song>): List<HeroCard> =
    recent.distinctBy { it.id }.take(CARDS_AHEAD + 1).mapIndexed { index, song -> HeroCard("recent-${song.id}", song, index) }

private val NEXT_WIDTH = 72.dp
private val AFTER_WIDTH = 36.dp
private val CARD_GAP = 8.dp
private val CONTROL_HEIGHT = 56.dp

/** Under the last thing in Home's block. */
internal val HERO_FOOT = 18.dp

/** A swipe this far across the covers moves to the next or previous song. */
private val SWIPE_DISTANCE = 56.dp

/** The hero bound to the player. */
@Composable
internal fun ListenHeroFor(
    viewModel: PlayerViewModel,
    recent: List<Song>,
    onPlayRecent: (Song) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenDj: () -> Unit,
    topInset: Dp,
    panel: Boolean,
    topBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /** The block's closing into Home's top bar; null where it stands still. */
    collapse: HeroCollapse? = null,
) {
    val song by viewModel.currentSong.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val isBuffering by viewModel.isBuffering.collectAsState()
    val playWhenReady by viewModel.playWhenReady.collectAsState()
    val queue by viewModel.currentQueue.collectAsState()
    val currentId by viewModel.currentQueueItemId.collectAsState()
    val liked by viewModel.isCurrentSongLiked.collectAsState()
    val fromDj by viewModel.isDjMixPlaying.collectAsState()
    val position by viewModel.progress.collectAsState()
    val duration by viewModel.duration.collectAsState()
    val speed by viewModel.playbackSpeed.collectAsState()
    val smooth = rememberSmoothProgress(positionMs = position, durationMs = duration, isPlaying = isPlaying, speed = speed)
    val hasSong = song != null
    val cards = remember(queue, currentId, song, recent) {
        val playing = song
        if (playing == null) recentCards(recent)
        // A song restored before its queue is still the song playing.
        else heroCards(queue, currentId).ifEmpty { listOf(HeroCard("song-${playing.id}", playing, 0)) }
    }
    val upNext = remember(queue, currentId) {
        upNextOf(queue, currentId).filterNot { it.song.id.startsWith(StatsRepository.DJ_INTRO_ID_PREFIX) }
    }
    ListenHero(
        cards = cards,
        hasSong = hasSong,
        isPlaying = isPlaying,
        isLoading = isBuffering && playWhenReady,
        liked = liked,
        fromDj = fromDj,
        progress = { if (hasSong) smooth.value else 0f },
        upNext = upNext,
        onCard = { card ->
            when {
                !hasSong -> onPlayRecent(card.song)
                card.distance == 0 -> onOpenPlayer()
                else -> viewModel.skipToQueueItem(card.key)
            }
        },
        onToggle = { if (hasSong) viewModel.togglePlayPause() else cards.firstOrNull()?.let { onPlayRecent(it.song) } },
        onNext = viewModel::skipToNext,
        onPrevious = viewModel::skipToPrevious,
        onLike = viewModel::toggleCurrentSongLike,
        onOpenPlayer = onOpenPlayer,
        onOpenDj = onOpenDj,
        topInset = topInset,
        panel = panel,
        topBar = topBar,
        modifier = modifier,
        collapse = collapse,
    )
}

/**
 * The hero itself, from plain values. [panel] is the unfolded shape: a card
 * of its own height down one side of the page, with the queue listed under
 * the controls.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ListenHero(
    cards: List<HeroCard>,
    hasSong: Boolean,
    isPlaying: Boolean,
    isLoading: Boolean,
    liked: Boolean,
    fromDj: Boolean,
    progress: () -> Float,
    upNext: List<MusicQueueItem>,
    onCard: (HeroCard) -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onLike: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenDj: () -> Unit,
    topInset: Dp,
    panel: Boolean,
    topBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /** The block's closing into Home's top bar; null where it stands still. */
    collapse: HeroCollapse? = null,
) {
    val playing = cards.firstOrNull { it.distance == 0 }?.song
    val windowHeight = com.ivor.ivormusic.ui.theme.windowDpSize().height
    HeroBlock(topInset, panel, modifier, collapse) { ground, ink ->
        topBar()
        if (panel) Spacer(Modifier.height(16.dp))
        if (playing == null) {
            NothingYet(ink, onOpenDj)
            return@HeroBlock
        }
        HeroCarousel(
            cards = cards,
            // Tall enough to be the page's picture, short enough on a
            // folded phone's outer screen to leave the tabs in view.
            height = (windowHeight * 0.29f).coerceIn(150.dp, if (panel) 260.dp else 300.dp),
            onCard = onCard,
            onNext = onNext,
            onPrevious = onPrevious,
            swipes = hasSong,
        )
        Row(
            Modifier.padding(start = 20.dp, end = 12.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                targetState = Triple(playing.title, playing.artist, hasSong),
                transitionSpec = {
                    fadeIn(androidx.compose.animation.core.tween(260)) togetherWith fadeOut(androidx.compose.animation.core.tween(160))
                },
                label = "heroTitle",
                modifier = Modifier
                    .weight(1f)
                    .clickable(
                        enabled = hasSong,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = stringResource(R.string.cd_open_player),
                        onClick = onOpenPlayer,
                    ),
            ) { (title, artist, live) ->
                Column {
                    if (!live || fromDj) {
                        Text(
                            stringResource(if (live) R.string.listen_from_dj else R.string.listen_pick_up),
                            style = MaterialTheme.typography.labelLarge,
                            color = ink,
                            maxLines = 1,
                        )
                    }
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        artist,
                        style = MaterialTheme.typography.bodyLarge,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (hasSong) {
                IconButton(onClick = onLike, modifier = Modifier.size(48.dp)) {
                    Icon(
                        if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = stringResource(R.string.cd_favorite),
                        tint = ink,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }
        val amplitude by animateFloatAsState(if (isPlaying) 1f else 0f, label = "heroWave")
        LinearWavyProgressIndicator(
            progress = { progress().coerceIn(0f, 1f) },
            color = ink,
            trackColor = ink.copy(alpha = 0.3f),
            // Still while paused, as every progress line in the app is.
            amplitude = { amplitude },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .clearAndSetSemantics { },
        )
        HeroControls(
            isPlaying = isPlaying,
            isLoading = isLoading,
            hasSong = hasSong,
            ground = ground,
            ink = ink,
            onToggle = onToggle,
            onNext = onNext,
            onPrevious = onPrevious,
            onOpenDj = onOpenDj,
        )
        if (panel && upNext.isNotEmpty()) {
            Text(
                stringResource(R.string.widget_up_next),
                style = MaterialTheme.typography.titleMedium,
                color = ink,
                modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp),
            )
            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                items(upNext, key = { it.id }) { item ->
                    QueueRow(item.song, ink) { onCard(HeroCard(item.id, item.song, 1)) }
                }
            }
        }
    }
}

@Composable
private fun HeroCarousel(
    cards: List<HeroCard>,
    height: Dp,
    onCard: (HeroCard) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    swipes: Boolean,
) {
    val next by rememberUpdatedState(onNext)
    val previous by rememberUpdatedState(onPrevious)
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(height)
            .clip(RoundedCornerShape(30.dp))
            .pointerInput(swipes) {
                if (!swipes) return@pointerInput
                val far = SWIPE_DISTANCE.toPx()
                var travel = 0f
                val settle = { scope.launch { pull.animateTo(0f) } }
                detectHorizontalDragGestures(
                    onDragStart = { travel = 0f },
                    onDragCancel = { settle() },
                    onDragEnd = {
                        if (travel <= -far) next() else if (travel >= far) previous()
                        settle()
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        travel += amount
                        // The covers give under the finger rather than follow it:
                        // the song changes on release, and they slide then.
                        scope.launch { pull.snapTo((travel * 0.3f).coerceIn(-far, far)) }
                    },
                )
            },
    ) {
        val ahead = cards.count { it.distance > 0 }.coerceAtMost(2)
        val room = maxWidth
        val wide = room - (if (ahead >= 1) NEXT_WIDTH + CARD_GAP else 0.dp) - (if (ahead >= 2) AFTER_WIDTH + CARD_GAP else 0.dp)
        Row(Modifier.graphicsLayer { translationX = pull.value }) {
            for (card in cards) key(card.key) {
                val target = when (card.distance) {
                    0 -> wide
                    1 -> NEXT_WIDTH
                    2 -> AFTER_WIDTH
                    else -> 0.dp
                }
                val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Dp>()
                val width by animateDpAsState(target, spec, label = "heroCard")
                val gap by animateDpAsState(if (card.distance in 0 until ahead) CARD_GAP else 0.dp, spec, label = "heroGap")
                HeroCardCover(card, width.coerceAtLeast(0.dp), wide, height) { onCard(card) }
                Spacer(Modifier.width(gap.coerceAtLeast(0.dp)))
            }
        }
    }
}

/** A cover seen through a window [width] wide, drawn at the playing cover's size so it never rescales as the window moves. */
@Composable
private fun HeroCardCover(card: HeroCard, width: Dp, full: Dp, height: Dp, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val shown = card.distance in 0..2
    val label = if (card.distance == 0) card.song.title else stringResource(R.string.listen_play_song, card.song.title, card.song.artist)
    Box(
        Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(30.dp))
            .then(
                if (shown) {
                    Modifier
                        .clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onClick)
                        .semantics { contentDescription = label }
                } else {
                    Modifier.clearAndSetSemantics { }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.requiredWidth(full).fillMaxHeight()) { BlockCover(card.song) }
    }
}

/** Previous, play, next and the DJ: one connected row, the play button as wide as the rest leave it. */
@Composable
private fun HeroControls(
    isPlaying: Boolean,
    isLoading: Boolean,
    hasSong: Boolean,
    ground: Color,
    ink: Color,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onOpenDj: () -> Unit,
) {
    val haptics = rememberPlayerHaptics()
    val side = androidx.compose.ui.graphics.lerp(ground, ink, 0.16f)
    val end = CONTROL_HEIGHT / 2
    val inner = 14.dp
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (hasSong) {
            HeroButton(
                Icons.Rounded.SkipPrevious, stringResource(R.string.cd_previous), side, ink,
                RoundedCornerShape(topStart = end, bottomStart = end, topEnd = inner, bottomEnd = inner),
                Modifier.width(CONTROL_HEIGHT), onPrevious,
            )
        }
        val corner by animateDpAsState(if (isPlaying) inner else end, MaterialTheme.motionScheme.fastSpatialSpec(), label = "heroPlay")
        HeroButton(
            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (isPlaying) R.string.cd_pause else R.string.cd_play),
            ink, ground,
            RoundedCornerShape(corner.coerceIn(0.dp, end)),
            Modifier.weight(1f),
            onClick = {
                haptics.playPause(!isPlaying)
                onToggle()
            },
            loading = isLoading,
        )
        if (hasSong) {
            HeroButton(Icons.Rounded.SkipNext, stringResource(R.string.cd_next), side, ink, RoundedCornerShape(inner), Modifier.width(CONTROL_HEIGHT), onNext)
        }
        HeroButton(
            Icons.Rounded.GraphicEq, stringResource(R.string.listen_open_dj), side, ink,
            RoundedCornerShape(topStart = inner, bottomStart = inner, topEnd = end, bottomEnd = end),
            Modifier.width(CONTROL_HEIGHT), onOpenDj,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RowScope.HeroButton(
    icon: ImageVector,
    label: String,
    container: Color,
    content: Color,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier,
    onClick: () -> Unit,
    loading: Boolean = false,
) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier
            .height(CONTROL_HEIGHT)
            .pressSpring(press, pressedScale = 0.94f)
            .clip(shape)
            .background(container)
            .clickable(
                interactionSource = press,
                indication = androidx.compose.material3.ripple(color = content),
                onClickLabel = label,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) LoadingIndicator(color = content, modifier = Modifier.size(32.dp))
        else Icon(icon, contentDescription = label, tint = content, modifier = Modifier.size(28.dp))
    }
}

/**
 * The block of the song's color at the top of a Home: the page's first item on
 * a phone, closing into the top bar with [collapse], and a card down one side
 * of the page as a [panel]. Its content is drawn in a scheme made from the
 * block's two colors, which it is also given.
 */
@Composable
internal fun HeroBlock(
    topInset: Dp,
    panel: Boolean,
    modifier: Modifier = Modifier,
    collapse: HeroCollapse? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.(ground: Color, ink: Color) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val ground = scheme.primaryContainer
    val ink = scheme.onPrimaryContainer
    Column(
        modifier
            .fillMaxWidth()
            .then(
                if (panel) {
                    Modifier.clip(RoundedCornerShape(36.dp))
                } else {
                    // In the layer block, so the corners follow the scroll without a recomposition.
                    Modifier.graphicsLayer {
                        val corner = collapse?.corner ?: HERO_CORNER.toPx()
                        shape = RoundedCornerShape(0f, 0f, corner, corner)
                        clip = true
                    }
                },
            )
            .background(ground)
            // Inside the block's color: the contents fade into it as it closes.
            .graphicsLayer { alpha = collapse?.contents ?: 1f }
            .padding(top = topInset, bottom = HERO_FOOT),
    ) {
        MaterialTheme(colorScheme = scheme.onBlock(ground, ink)) { content(ground, ink) }
    }
}

/** The very first launch: nothing playing and nothing played yet. */
@Composable
private fun NothingYet(ink: Color, onOpenDj: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(
            stringResource(R.string.listen_nothing_yet),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.listen_nothing_yet_sub), style = MaterialTheme.typography.bodyLarge, color = ink)
        Spacer(Modifier.height(16.dp))
        androidx.compose.material3.Button(onClick = onOpenDj, modifier = Modifier.height(CONTROL_HEIGHT)) {
            Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.listen_open_dj), style = MaterialTheme.typography.titleMedium)
        }
    }
}
