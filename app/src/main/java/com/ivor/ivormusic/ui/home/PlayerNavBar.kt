package com.ivor.ivormusic.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.ivor.ivormusic.data.NavTabLabels
import com.ivor.ivormusic.ui.components.NavBarScrubState
import com.ivor.ivormusic.ui.components.navBarScrub
import com.ivor.ivormusic.ui.components.navBarScrubItem

/*
 * The Listen now layout's bar: one pill in the playing cover's color that
 * holds the tabs, and grows to hold the player above them once Home's own
 * player has scrolled away.
 *
 * The player in it is the app's mini player itself (ExpandablePlayer's
 * collapsed pill), standing in the room this bar opens for it and painted
 * the same color, so the two read as one piece while the mini player keeps
 * its swipes, its buttons and its growth into the full player.
 */

/** From the screen's inset to the bar, and from its sides to the bar. */
internal val PLAYER_NAV_MARGIN: Dp = 12.dp

/** The height over which the page fades out above the bar. */
internal val PLAYER_NAV_FADE: Dp = 32.dp
private val TABS_HEIGHT = 52.dp
private val BAR_PADDING = 8.dp

/** Between the tabs and the player, and round the player inside the bar. */
private val PLAYER_GAP = 4.dp
private val PLAYER_HEIGHT = 68.dp

/** The bar as tabs alone, and with the player in it. */
internal val PLAYER_NAV_HEIGHT: Dp = BAR_PADDING + TABS_HEIGHT + BAR_PADDING
internal val PLAYER_NAV_EXPANDED_HEIGHT: Dp = BAR_PADDING + TABS_HEIGHT + PLAYER_GAP + PLAYER_HEIGHT + PLAYER_GAP

/** From the screen's inset to the foot of the mini player standing in the bar. */
internal val PLAYER_NAV_PLAYER_SPACING: Dp = PLAYER_NAV_MARGIN + BAR_PADDING + TABS_HEIGHT + PLAYER_GAP

/** How much wider the open tab is than the others. */
private const val OPEN_TAB_WEIGHT = 1.9f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PlayerNavBar(
    tabs: List<HomeNavTab>,
    selectedTab: Int,
    scrub: NavBarScrubState,
    labels: NavTabLabels,
    /** 0 is the tabs alone, 1 has room for the player. Read in layout, never in composition. */
    playerFraction: () -> Float,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val height = lerp(PLAYER_NAV_HEIGHT, PLAYER_NAV_EXPANDED_HEIGHT, playerFraction().coerceAtLeast(0f)).roundToPx()
                val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            // The player's own corners and the gap round them; as tabs alone
            // the bar is shorter than that and the shape caps itself.
            .clip(RoundedCornerShape(PLAYER_HEIGHT / 2 + PLAYER_GAP))
            .background(scheme.primaryContainer)
            // The gaps in the bar are the bar, not the page under it.
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(BAR_PADDING)
                .height(TABS_HEIGHT)
                .navBarScrub(scrub),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                val selected = (scrub.hoveredTab ?: selectedTab) == tab.id
                val weight by animateFloatAsState(
                    if (selected && labels != NavTabLabels.NEVER && labels != NavTabLabels.ALWAYS) OPEN_TAB_WEIGHT else 1f,
                    MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "navWeight",
                )
                val container by animateColorAsState(
                    if (selected) scheme.onPrimaryContainer else scheme.onPrimaryContainer.copy(alpha = 0f),
                    tween(200),
                    label = "navContainer",
                )
                val content by animateColorAsState(
                    if (selected) scheme.primaryContainer else scheme.onPrimaryContainer,
                    tween(200),
                    label = "navContent",
                )
                Surface(
                    selected = selected,
                    onClick = { onSelect(tab.id) },
                    shape = CircleShape,
                    color = container,
                    contentColor = content,
                    modifier = Modifier
                        .weight(weight.coerceAtLeast(0.5f))
                        .height(TABS_HEIGHT)
                        .navBarScrubItem(scrub, tab.id),
                ) {
                    if (labels == NavTabLabels.ALWAYS) {
                        // Four names side by side do not fit a phone, so
                        // naming them all puts each under its icon.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            TabIcon(tab, selected, 22.dp)
                            Text(
                                tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Row(
                            Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TabIcon(tab, selected, 24.dp)
                            AnimatedVisibility(
                                visible = selected && labels != NavTabLabels.NEVER,
                                enter = fadeIn() + expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()),
                                exit = fadeOut() + shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()),
                            ) {
                                Text(
                                    tab.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 8.dp),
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
private fun TabIcon(tab: HomeNavTab, selected: Boolean, size: Dp) {
    Icon(
        imageVector = if (selected) tab.selectedIcon else tab.icon,
        contentDescription = tab.label,
        modifier = Modifier.size(size),
    )
}

/** A page's submenu: connected buttons across its width, the open one in the page's accent. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConnectedTabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = com.ivor.ivormusic.util.rememberKodaHaptics()
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        labels.forEachIndexed { index, label ->
            ToggleButton(
                checked = index == selected,
                onCheckedChange = {
                    if (index != selected) {
                        haptics.subtle()
                        onSelect(index)
                    }
                },
                modifier = Modifier.weight(1f).height(48.dp),
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (index == selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** One of a scrolling row of pills, for a submenu with more names than fit side by side. */
@Composable
internal fun MenuPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val corner by androidx.compose.animation.core.animateDpAsState(if (selected) 14.dp else 22.dp, label = "pillCorner")
    val container by animateColorAsState(if (selected) scheme.primary else scheme.surfaceContainer, tween(200), label = "pillContainer")
    val content by animateColorAsState(if (selected) scheme.onPrimary else scheme.onSurface, tween(200), label = "pillContent")
    Surface(
        selected = selected,
        onClick = onClick,
        shape = RoundedCornerShape(corner),
        color = container,
        contentColor = content,
        modifier = Modifier.height(44.dp),
    ) {
        Box(Modifier.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
