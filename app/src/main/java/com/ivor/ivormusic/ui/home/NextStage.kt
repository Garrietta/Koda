package com.ivor.ivormusic.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowDown
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowUp
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.MusicQueueItem
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.ui.components.pressSpring
import com.ivor.ivormusic.ui.player.PlayerViewModel
import com.ivor.ivormusic.ui.theme.Refrain
import com.ivor.ivormusic.util.rememberKodaHaptics
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The top of the Refrain Home. The dock's circle is what plays now, on every
 * page, so Home's block is about what plays next: the coming songs as a deck
 * to flick through, and ways to turn the music without stopping it. With
 * nothing playing it is three ways to start, each one tap from sound.
 */

/** Where a card of the deck stands: [x] in widths of the front card, its [scale] about the middle of its start edge, and its [alpha]. */
internal data class DeckPlace(val x: Float, val scale: Float, val alpha: Float)

private val DECK = listOf(DeckPlace(0f, 1f, 1f), DeckPlace(0.46f, 0.84f, 1f), DeckPlace(0.80f, 0.70f, 1f), DeckPlace(0.98f, 0.60f, 0f))

/** The place of the card [position] behind the front one, which may be between two as the deck moves up. */
internal fun deckPlace(position: Float): DeckPlace {
    val at = position.coerceIn(0f, (DECK.size - 1).toFloat())
    val index = at.toInt().coerceAtMost(DECK.size - 2)
    val from = DECK[index]
    val to = DECK[index + 1]
    val part = at - index
    return DeckPlace(lerp(from.x, to.x, part), lerp(from.scale, to.scale, part), lerp(from.alpha, to.alpha, part))
}

/** The front card's share of the deck's width: with the two behind it at their places, the deck fills it. */
private const val CARD_WIDTH = 0.73f

/** A card flicked this far leaves the queue. */
private val TAKES_OUT_AFTER = 88.dp

/** How long the block says which way the music was turned. */
private const val TURN_SAID_MILLIS = 5_000L

/** How long a card taken out can be put back from here. */
private const val UNDO_MILLIS = 6_000L

/** The stage bound to the player. */
@Composable
internal fun NextStageFor(
    viewModel: PlayerViewModel,
    recent: List<Song>,
    liked: List<Song>,
    onPlayRecent: (Song) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenDj: () -> Unit,
    topInset: Dp,
    panel: Boolean,
    topBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    collapse: HeroCollapse? = null,
    named: Boolean = true,
    foot: Dp = 0.dp,
) {
    val song by viewModel.currentSong.collectAsState()
    val queue by viewModel.currentQueue.collectAsState()
    val currentId by viewModel.currentQueueItemId.collectAsState()
    val isLiked by viewModel.isCurrentSongLiked.collectAsState()
    val steering by viewModel.steering.collectAsState()
    val work by viewModel.djWork.collectAsState()
    val trouble by viewModel.djError.collectAsState()
    val turned by viewModel.djTurned.collectAsState()
    val next = remember(queue, currentId) {
        // The DJ's spoken lines are not songs to look forward to.
        upNextOf(queue, currentId).filterNot { it.song.id.startsWith(StatsRepository.DJ_INTRO_ID_PREFIX) }
    }
    NextStage(
        song = song,
        next = next,
        liked = isLiked,
        steers = STEERS,
        steering = steering ?: work?.steer,
        trouble = trouble,
        turned = turned,
        recent = recent.firstOrNull(),
        likedSongs = liked,
        onPlay = { viewModel.skipToQueueItem(it.id) },
        onTakeOut = { viewModel.removeQueueItem(it.id) },
        onPutBack = viewModel::undoQueueRemoval,
        onSteer = { viewModel.steerNext(it, recent, liked) },
        onLike = viewModel::toggleCurrentSongLike,
        onPlayRecent = onPlayRecent,
        onShuffleLiked = { viewModel.playQueueShuffled(liked) },
        onOpenPlayer = onOpenPlayer,
        onOpenQueue = onOpenQueue,
        onOpenDj = onOpenDj,
        topInset = topInset,
        panel = panel,
        topBar = topBar,
        modifier = modifier,
        collapse = collapse,
        named = named,
        foot = foot,
    )
}

/** A way to turn the music. */
internal data class Steer(val to: DjSteer, val label: Int, val icon: ImageVector)

internal val STEERS = listOf(
    Steer(DjSteer.MORE_LIKE_THIS, R.string.listen_dj_more, Icons.Rounded.Radio),
    Steer(DjSteer.SURPRISE, R.string.refrain_new, Icons.Rounded.AutoAwesome),
    Steer(DjSteer.SLOWER, R.string.listen_dj_slower, Icons.Rounded.KeyboardDoubleArrowDown),
    Steer(DjSteer.FASTER, R.string.listen_dj_faster, Icons.Rounded.KeyboardDoubleArrowUp),
)

/** The stage itself, from plain values. [panel] is the unfolded shape, with the rest of the queue listed under the deck. */
@Composable
internal fun NextStage(
    song: Song?,
    next: List<MusicQueueItem>,
    liked: Boolean,
    steers: List<Steer>,
    steering: DjSteer?,
    /** Why the last turn came to nothing, in words for the listener; null when it did not. */
    trouble: String?,
    recent: Song?,
    likedSongs: List<Song>,
    onPlay: (MusicQueueItem) -> Unit,
    onTakeOut: (MusicQueueItem) -> Unit,
    onPutBack: () -> Unit,
    onSteer: (DjSteer) -> Unit,
    onLike: () -> Unit,
    onPlayRecent: (Song) -> Unit,
    onShuffleLiked: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenDj: () -> Unit,
    topInset: Dp,
    panel: Boolean,
    topBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    collapse: HeroCollapse? = null,
    /** Whether the song playing is named here. Not where the bar names it: one screen says it once, and what comes next leads. */
    named: Boolean = true,
    /** Kept clear under the queue of a [panel], for the song standing there. */
    foot: Dp = 0.dp,
    /** The last turn that was made, said in the block for a moment: the songs have already changed. */
    turned: PlayerViewModel.DjTurned? = null,
) {
    val height = com.ivor.ivormusic.ui.theme.windowDpSize().height
    HeroBlock(topInset, panel, modifier, collapse) { ground, ink ->
        topBar()
        if (panel) Spacer(Modifier.height(Refrain.Space.page))
        if (song == null) {
            Starters(ink, recent, likedSongs, onPlayRecent, onShuffleLiked, onOpenDj)
            return@HeroBlock
        }
        if (named) NowLine(song, liked, ink, onOpenPlayer, onLike)
        // What was last taken out, for as long as it can be put back.
        var takenOut by remember { mutableStateOf<MusicQueueItem?>(null) }
        // Longer for someone who has asked Android for more time to act.
        val undoFor = androidx.compose.ui.platform.LocalAccessibilityManager.current
            ?.calculateRecommendedTimeoutMillis(UNDO_MILLIS, containsText = true, containsControls = true) ?: UNDO_MILLIS
        LaunchedEffect(takenOut) {
            if (takenOut != null) {
                delay(undoFor)
                takenOut = null
            }
        }
        // Only a turn made while this is on the page: coming back to Home later is not news.
        val before = remember { turned }
        var said by remember { mutableStateOf<PlayerViewModel.DjTurned?>(null) }
        LaunchedEffect(turned) {
            if (turned != null && turned != before) {
                said = turned
                delay(TURN_SAID_MILLIS)
            }
            said = null
        }
        val wrong = trouble?.takeIf { steering == null }
        LeadLine(
            words = when {
                wrong != null -> wrong
                takenOut != null -> stringResource(R.string.refrain_taken_out, takenOut?.song?.title.orEmpty())
                said != null -> turnWords(said)
                else -> stringResource(R.string.refrain_next)
            },
            action = if (takenOut != null) stringResource(R.string.undo) else pluralStringResource(R.plurals.refrain_n_songs, next.size, next.size),
            ink = ink,
            // The block's title where the song's name is not. A message takes
            // the smaller size, which leaves a long name its room.
            leads = !named && takenOut == null && wrong == null && said == null,
            onAction = {
                if (takenOut != null) {
                    takenOut = null
                    onPutBack()
                } else {
                    onOpenQueue()
                }
            },
        )
        if (next.isEmpty()) {
            NothingNext(ink, ground, busy = steering != null) { onSteer(DjSteer.MORE_LIKE_THIS) }
        } else {
            Deck(
                next = next,
                // Tall enough to be the page's picture, short enough on a
                // folded phone's outer screen to leave the tabs in view.
                height = (height * 0.22f).coerceIn(132.dp, if (panel) 220.dp else 210.dp),
                onPlay = onPlay,
                onTakeOut = {
                    takenOut = it
                    onTakeOut(it)
                },
            )
        }
        if (panel) {
            // The panel is narrow and tall: in one row half of these were out
            // of sight with nothing to show for it. Two by two they fit without
            // their icons, as they stand on the DJ's own page.
            Column(
                Modifier.fillMaxWidth().padding(top = 16.dp).padding(horizontal = Refrain.Space.page),
                verticalArrangement = Arrangement.spacedBy(Refrain.Space.small),
            ) {
                steers.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Refrain.Space.small)) {
                        pair.forEach {
                            SteerPill(it, busy = steering == it.to, enabled = steering == null, ground, ink, Modifier.weight(1f), icon = false) { onSteer(it.to) }
                        }
                    }
                }
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = Refrain.Space.page),
                horizontalArrangement = Arrangement.spacedBy(Refrain.Space.small),
            ) {
                steers.forEach { SteerPill(it, busy = steering == it.to, enabled = steering == null, ground, ink) { onSteer(it.to) } }
            }
        }
        if (panel) {
            LazyColumn(Modifier.weight(1f).padding(horizontal = Refrain.Space.medium).padding(top = 14.dp)) {
                items(next.drop(DECK.size - 1), key = { it.id }) { item -> QueueRow(item.song, ink) { onPlay(item) } }
            }
            Spacer(Modifier.height(foot))
        }
    }
}

/** The song playing, by name. Its cover is in the circle. */
@Composable
private fun NowLine(song: Song, liked: Boolean, ink: Color, onOpen: () -> Unit, onLike: () -> Unit) {
    Row(Modifier.padding(start = Refrain.Space.page, end = Refrain.Space.medium, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        AnimatedContent(
            targetState = song.title to song.artist,
            transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) },
            label = "nowLine",
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = stringResource(R.string.cd_open_player),
                    onClick = onOpen,
                ),
        ) { (title, artist) ->
            Column {
                Text(title, style = MaterialTheme.typography.headlineMedium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(artist, style = MaterialTheme.typography.bodyLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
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

/** Which way the music was turned, with the tempo it was turned to where that is known. */
@Composable
internal fun turnWords(turned: PlayerViewModel.DjTurned?): String = when (turned?.steer) {
    DjSteer.SLOWER -> turned.bpm?.let { stringResource(R.string.crate_turned_slower, it) } ?: stringResource(R.string.crate_turned_slower_plain)
    DjSteer.FASTER -> turned.bpm?.let { stringResource(R.string.crate_turned_faster, it) } ?: stringResource(R.string.crate_turned_faster_plain)
    DjSteer.SURPRISE -> stringResource(R.string.crate_turned_new)
    DjSteer.MORE_LIKE_THIS -> stringResource(R.string.crate_turned_more)
    null -> ""
}

@Composable
private fun LeadLine(words: String, action: String, ink: Color, leads: Boolean, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = Refrain.Space.page, end = Refrain.Space.small, top = Refrain.Space.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(words, style = if (leads) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleSmall, color = ink, maxLines = if (leads) 1 else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box(
            Modifier.clip(RoundedCornerShape(Refrain.Shape.pillRest)).clickable(role = Role.Button, onClick = onAction).height(44.dp).padding(horizontal = Refrain.Space.medium),
            contentAlignment = Alignment.Center,
        ) {
            Text(action, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
        }
    }
}

/**
 * The coming songs, the next one in front. Tapping a card plays it; flicking
 * the front one to either side takes it out of the queue and the rest move up.
 *
 * The whole stack listens for the flick, not the front card alone: a thumb that
 * comes down on the edge of a card behind it means the same thing, and would
 * otherwise have swiped the page under the deck.
 */
@Composable
private fun Deck(next: List<MusicQueueItem>, height: Dp, onPlay: (MusicQueueItem) -> Unit, onTakeOut: (MusicQueueItem) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = rememberKodaHaptics()
    val front = next.first()
    // The front card's own, so the one that takes its place starts at rest.
    val pull = remember(front.id) { Animatable(0f) }
    val takeOut by rememberUpdatedState(onTakeOut)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(height)
            // Before the margin: the last card reaches out into it.
            .pointerInput(front.id) {
                val far = TAKES_OUT_AFTER.toPx()
                val away = size.width * CARD_WIDTH * 1.5f
                var ticked = false
                detectHorizontalDragGestures(
                    onDragStart = { ticked = false },
                    onDragCancel = { scope.launch { pull.animateTo(0f, Refrain.Motion.click()) } },
                    onDragEnd = {
                        scope.launch {
                            if (abs(pull.value) >= far) {
                                pull.animateTo(if (pull.value < 0f) -away else away, tween(160))
                                // The card that was thrown, even if the song has moved on since.
                                takeOut(front)
                            } else {
                                pull.animateTo(0f, Refrain.Motion.click())
                            }
                        }
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        scope.launch { pull.snapTo(pull.value + amount) }
                        val past = abs(pull.value + amount) >= far
                        if (past && !ticked) haptics.threshold()
                        ticked = past
                    },
                )
            }
            .padding(horizontal = Refrain.Space.page),
    ) {
        val width = maxWidth * CARD_WIDTH
        next.take(DECK.size).forEachIndexed { index, item ->
            key(item.id) { DeckCard(item, index, width, height, { if (index == 0) pull.value else 0f }, { onPlay(item) }, { onTakeOut(item) }) }
        }
    }
}

@Composable
private fun DeckCard(item: MusicQueueItem, index: Int, width: Dp, height: Dp, pull: () -> Float, onPlay: () -> Unit, onTakeOut: () -> Unit) {
    // New cards come in from behind the last one rather than appearing in place.
    val place = remember { Animatable((index + 1).toFloat()) }
    LaunchedEffect(index) { place.animateTo(index.toFloat(), Refrain.Motion.click()) }
    val label = stringResource(R.string.listen_play_song, item.song.title, item.song.artist)
    val takeOutLabel = stringResource(R.string.refrain_take_out)
    val front = index == 0
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier
            .zIndex((DECK.size - index).toFloat())
            .width(width)
            .height(height)
            .graphicsLayer {
                val at = deckPlace(place.value)
                transformOrigin = TransformOrigin(0f, 0.5f)
                translationX = at.x * size.width + pull()
                rotationZ = pull() / size.width * 14f
                scaleX = at.scale
                scaleY = at.scale
                alpha = at.alpha * (1f - (abs(pull()) / (size.width * 1.4f)).coerceIn(0f, 1f))
                shape = Refrain.Shape.card
                clip = true
            }
            .clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onPlay)
            .then(
                if (index >= DECK.size - 1) {
                    Modifier.clearAndSetSemantics { }
                } else {
                    Modifier.clearAndSetSemantics {
                        contentDescription = label
                        role = Role.Button
                        onClick { onPlay(); true }
                        customActions = listOf(CustomAccessibilityAction(takeOutLabel) { onTakeOut(); true })
                    }
                },
            ),
    ) {
        BlockCover(item.song)
        // The name is on the front card only; it comes up as a card gets there.
        val named by animateFloatAsState(if (front) 1f else 0f, tween(220), label = "deckName")
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = named }
                .background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f)))
                .padding(14.dp),
            verticalArrangement = Arrangement.Bottom,
        ) {
            // On a photograph under a scrim, whatever the theme.
            val onCover = com.ivor.ivormusic.ui.components.ON_SCRIM
            Text(item.song.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = onCover, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.song.artist, style = MaterialTheme.typography.bodyMedium, color = onCover.copy(alpha = 0.92f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A pill that turns the music. Working, its ends square off and it says so by moving. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SteerPill(
    steer: Steer,
    busy: Boolean,
    enabled: Boolean,
    ground: Color,
    ink: Color,
    modifier: Modifier = Modifier,
    icon: Boolean = true,
    onClick: () -> Unit,
) {
    val corner by animateDpAsState(if (busy) Refrain.Shape.pillOn else Refrain.Shape.pillRest, Refrain.Motion.click(), label = "steerCorner")
    val container by animateColorAsState(if (busy) ink else androidx.compose.ui.graphics.lerp(ground, ink, 0.14f), label = "steerContainer")
    val content by animateColorAsState(if (busy) ground else ink, label = "steerContent")
    val press = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)),
        color = container,
        contentColor = content,
        interactionSource = press,
        modifier = modifier.height(48.dp).pressSpring(press, pressedScale = 0.95f),
    ) {
        Row(
            Modifier.padding(horizontal = if (icon) 16.dp else Refrain.Space.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Refrain.Space.small, if (icon) Alignment.Start else Alignment.CenterHorizontally),
        ) {
            if (busy) LoadingIndicator(color = content, modifier = Modifier.size(24.dp))
            else if (icon) Icon(steer.icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                stringResource(if (busy) R.string.refrain_choosing else steer.label),
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The queue has run out: the one thing to do about it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NothingNext(ink: Color, ground: Color, busy: Boolean, onMore: () -> Unit) {
    Column(Modifier.fillMaxWidth().height(132.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(stringResource(R.string.refrain_nothing_next), style = MaterialTheme.typography.bodyLarge, color = ink)
        Spacer(Modifier.height(Refrain.Space.medium))
        Surface(onClick = onMore, enabled = !busy, shape = RoundedCornerShape(Refrain.Shape.pillRest), color = ink, contentColor = ground, modifier = Modifier.height(48.dp)) {
            Row(Modifier.padding(horizontal = Refrain.Space.page), verticalAlignment = Alignment.CenterVertically) {
                if (busy) LoadingIndicator(color = ground, modifier = Modifier.size(24.dp))
                else Text(stringResource(R.string.refrain_keep_going), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Nothing playing: carry on, the DJ, or what is liked. Whatever there is nothing for is left out. */
@Composable
private fun Starters(ink: Color, recent: Song?, liked: List<Song>, onPlayRecent: (Song) -> Unit, onShuffleLiked: () -> Unit, onOpenDj: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Refrain.Space.page), verticalArrangement = Arrangement.spacedBy(Refrain.Space.small)) {
        Text(stringResource(R.string.refrain_pick), style = MaterialTheme.typography.headlineMedium, color = ink, modifier = Modifier.padding(top = Refrain.Space.small, bottom = Refrain.Space.small))
        recent?.let { Starter(it, null, stringResource(R.string.refrain_carry_on, it.title), it.artist, ink) { onPlayRecent(it) } }
        Starter(null, Icons.Rounded.GraphicEq, stringResource(R.string.refrain_start_dj), stringResource(R.string.refrain_start_dj_sub), ink, onOpenDj)
        if (liked.isNotEmpty()) {
            Starter(liked.first(), null, stringResource(R.string.refrain_shuffle_liked), pluralStringResource(R.plurals.refrain_n_songs, liked.size, liked.size), ink, onShuffleLiked)
        }
    }
}

@Composable
private fun Starter(cover: Song?, icon: ImageVector?, title: String, sub: String, ink: Color, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        shape = Refrain.Shape.card,
        color = ink.copy(alpha = 0.13f),
        contentColor = ink,
        interactionSource = press,
        modifier = Modifier.fillMaxWidth().pressSpring(press, pressedScale = 0.97f),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(20.dp)).background(ink.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                if (cover != null) BlockCover(cover)
                if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
