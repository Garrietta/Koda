package com.ivor.ivormusic.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.NavTabLabels
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.ui.components.NavBarScrubState
import com.ivor.ivormusic.ui.components.navBarScrub
import com.ivor.ivormusic.ui.components.navBarScrubItem
import com.ivor.ivormusic.ui.player.MINI_PLAYER_SIDE_MARGIN
import com.ivor.ivormusic.ui.theme.Refrain
import kotlinx.coroutines.delay

/*
 * The Refrain layout's bar: four places, and the song in the middle of them.
 *
 * The circle is the app's own mini player closed into its bubble
 * (ExpandablePlayer with a RefrainCircle), standing in the gap this bar leaves
 * for it, so it keeps its cover, its progress and its growth into the full
 * player. One row holds what the Listen now bar needs two for: 64dp in place
 * of 140 on every page with a song playing. On an unfolded screen the same bar
 * stands on its end.
 */

/** From the screen's inset, or its side, to the bar. */
internal val REFRAIN_MARGIN: Dp = 14.dp

/** How thick the bar is, lying or standing. */
internal val REFRAIN_DOCK: Dp = 64.dp
internal val REFRAIN_RAIL: Dp = 72.dp
private val RAIL_LENGTH = 432.dp

/** What the standing bar takes from the page beside it. */
internal val REFRAIN_RAIL_RESERVE: Dp = REFRAIN_MARGIN + REFRAIN_RAIL + REFRAIN_MARGIN

/** The room left for the circle, and the page's color shown round it. */
internal val REFRAIN_CIRCLE: Dp = 68.dp
private val HALO = REFRAIN_CIRCLE + 8.dp

/** From the page's edge to Home's block where it stands down the side of an unfolded page, and from its foot to the screen's inset. */
internal val HERO_PANEL_MARGIN: Dp = 12.dp

/** Between that block's edge and the song standing at its foot. */
private val SEAT_GAP = 10.dp

/** What the block leaves empty at its foot for the song, on top of its own padding there. */
internal val HERO_SEAT_ROOM: Dp = SEAT_GAP + REFRAIN_CIRCLE + 8.dp - HERO_FOOT

/** How wide Home's block is where it stands down the side of a page this wide. */
internal fun heroPanelWidth(page: Dp): Dp = (page * 0.42f).coerceIn(300.dp, 420.dp)

/** The room the collapsed player centres itself in, from the window's edges, and how far it stands above the screen's inset. */
internal data class SongSeat(val start: Dp, val end: Dp, val bottom: Dp)

/**
 * Where the song stands as a bar beside a rail: at the foot of Home's block,
 * which is its color, so it reads as the block's last row. It keeps the place
 * on every other tab, where a bar that moved with the page would have to be
 * looked for. Null on a page too narrow for the block to stand at its side.
 */
internal fun songSeat(window: Dp, pageStart: Dp, pageEnd: Dp): SongSeat? {
    val page = window - pageStart - pageEnd
    if (page < WIDE_HOME) return null
    // The player keeps a margin of its own inside the room it is given.
    val left = pageStart + HERO_PANEL_MARGIN + SEAT_GAP - MINI_PLAYER_SIDE_MARGIN
    val right = pageStart + HERO_PANEL_MARGIN + heroPanelWidth(page) - SEAT_GAP + MINI_PLAYER_SIDE_MARGIN
    return SongSeat(start = left, end = window - right, bottom = HERO_PANEL_MARGIN + SEAT_GAP)
}

/** From the bar to the line that names a song as it starts. */
private val SAY_ABOVE = 16.dp

/** How long that line stays. */
private const val SAY_MILLIS = 2_600L

/** The bar lying along the bottom of the page. */
@Composable
internal fun RefrainDock(
    tabs: List<HomeNavTab>,
    selectedTab: Int,
    scrub: NavBarScrubState,
    labels: NavTabLabels,
    /** Whether a song has the circle; without one the bar offers a start there. */
    hasSong: Boolean,
    onStart: () -> Unit,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth().height(HALO), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(REFRAIN_DOCK)
                .clip(RoundedCornerShape(REFRAIN_DOCK / 2))
                .background(MaterialTheme.colorScheme.primaryContainer)
                // The gaps in the bar are the bar, not the page under it.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = Refrain.Space.small)
                .navBarScrub(scrub),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, tab ->
                if (index == tabs.size / 2) Spacer(Modifier.width(HALO + Refrain.Space.hair))
                DockTab(tab, (scrub.hoveredTab ?: selectedTab) == tab.id, labels, { onSelect(tab.id) }, Modifier.weight(1f).fillMaxHeight().navBarScrubItem(scrub, tab.id))
            }
        }
        CirclePlace(hasSong, onStart)
    }
}

/** The bar standing at the start edge of a page wide enough for a rail. */
@Composable
internal fun RefrainRail(
    tabs: List<HomeNavTab>,
    selectedTab: Int,
    scrub: NavBarScrubState,
    labels: NavTabLabels,
    hasSong: Boolean,
    onStart: () -> Unit,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.width(HALO).height(RAIL_LENGTH), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(REFRAIN_RAIL)
                .fillMaxHeight()
                .clip(RoundedCornerShape(REFRAIN_RAIL / 2))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(vertical = Refrain.Space.medium)
                .navBarScrub(scrub, vertical = true),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            tabs.forEachIndexed { index, tab ->
                if (index == tabs.size / 2) Spacer(Modifier.height(HALO + Refrain.Space.hair))
                DockTab(tab, (scrub.hoveredTab ?: selectedTab) == tab.id, labels, { onSelect(tab.id) }, Modifier.weight(1f).fillMaxWidth().navBarScrubItem(scrub, tab.id))
            }
        }
        CirclePlace(hasSong, onStart)
    }
}

/** Where the circle stands: a ring of the page's color, and a way to start while there is no song. */
@Composable
private fun CirclePlace(hasSong: Boolean, onStart: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.size(HALO).clip(CircleShape).background(scheme.background), contentAlignment = Alignment.Center) {
        if (!hasSong) {
            Surface(onClick = onStart, shape = Refrain.Shape.now, color = scheme.primary, contentColor = scheme.onPrimary, modifier = Modifier.size(REFRAIN_CIRCLE)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.refrain_start), modifier = Modifier.size(34.dp))
                }
            }
        }
    }
}

@Composable
private fun DockTab(tab: HomeNavTab, selected: Boolean, labels: NavTabLabels, onClick: () -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(if (selected) scheme.onPrimaryContainer else scheme.onPrimaryContainer.copy(alpha = 0f), label = "dockContainer")
    val ink by animateColorAsState(if (selected) scheme.primaryContainer else scheme.onPrimaryContainer, label = "dockInk")
    val width by animateDpAsState(if (selected) 52.dp else 44.dp, Refrain.Motion.click(), label = "dockWidth")
    val named = when (labels) {
        NavTabLabels.NEVER -> false
        NavTabLabels.SELECTED -> selected
        NavTabLabels.AUTO, NavTabLabels.ALWAYS -> true
    }
    Surface(
        selected = selected,
        onClick = onClick,
        shape = RoundedCornerShape(Refrain.Shape.pillOn),
        color = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = scheme.onPrimaryContainer,
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(width.coerceAtLeast(0.dp), 28.dp).clip(RoundedCornerShape(14.dp)).background(container), contentAlignment = Alignment.Center) {
                Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = tab.label.takeUnless { named }, tint = ink, modifier = Modifier.size(22.dp))
            }
            if (named) {
                Text(tab.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The song's name, said once as it starts: the bar has no room for it, and
 * the rest of the time the cover is enough. Quiet while [silent], which is
 * where the page already has the title. Tapping it opens the player.
 */
@Composable
internal fun RefrainSay(song: Song?, silent: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    // The song the app opened on is not news.
    var last by remember { mutableStateOf(song?.id) }
    var said by remember { mutableStateOf<Song?>(null) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(song?.id) {
        val started = song?.takeIf { it.id != last }
        val first = last == null
        last = song?.id
        shown = false
        if (started == null || first) return@LaunchedEffect
        said = started
        shown = true
        delay(SAY_MILLIS)
        shown = false
    }
    AnimatedVisibility(
        visible = shown && !silent,
        enter = fadeIn() + scaleIn(Refrain.Motion.click(), initialScale = 0.9f),
        exit = fadeOut() + scaleOut(targetScale = 0.94f),
        modifier = modifier,
    ) {
        val scheme = MaterialTheme.colorScheme
        said?.let { now ->
            Surface(
                onClick = onOpen,
                shape = RoundedCornerShape(20.dp),
                color = scheme.onPrimaryContainer,
                contentColor = scheme.primaryContainer,
                modifier = Modifier.height(40.dp).widthIn(max = 320.dp),
            ) {
                Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.refrain_title_artist, now.title, now.artist),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** From the screen's inset to the foot of [RefrainSay]. */
internal val REFRAIN_SAY_BOTTOM: Dp = REFRAIN_MARGIN + REFRAIN_DOCK + SAY_ABOVE
