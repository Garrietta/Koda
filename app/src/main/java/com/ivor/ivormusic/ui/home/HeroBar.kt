package com.ivor.ivormusic.ui.home

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.util.rememberKodaHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/*
 * The playing song's block closing into Home's top bar.
 *
 * The block is the first item of the list and simply scrolls. As its foot
 * comes up the page its contents fade into its own color, the app's name
 * comes up with it, and where the foot reaches the bar's it stays: a slim
 * strip in the song's color with the name in it, the rest of the page
 * passing behind. The two are one shape in one color, so there is no moment
 * where one is swapped for the other.
 *
 * Open and closed are two places the page clicks into, and nothing rests
 * between them [owner's choice, December 2026]. A pull past [SNAP_AFTER]
 * takes the block the rest of the way at once, finger still down; one let go
 * before that goes back, or on if it was a flick. A swipe never carries
 * through: closing stops at the bar, and a fling back up the page stops there
 * too, so opening the player is always a pull of its own.
 */

/** The bar under the status bar. */
private val BAR_HEIGHT = 48.dp

/** The block's lower corners while it is open, and as the bar. */
internal val HERO_CORNER = 44.dp
private val BAR_CORNER = 26.dp

/** How much of the block is left below the bar as its contents start to fade, and when they are gone. */
private val FADE_FROM = 190.dp
private val FADE_TO = 44.dp

/** The same for the name coming in, which waits for the contents to go. */
private val NAME_FROM = 64.dp
private val NAME_TO = 6.dp

/** How far below the status bar a cover passing under the clock fades out. */
private val CLOCK_FADE = 20.dp

/** A release faster than this, a second, decides the way it goes by itself. */
private val FLICK = 320.dp

/** A pull this far from where the block rests takes it the rest of the way. */
private val SNAP_AFTER = 52.dp

/** The click itself: quick, with the smallest give as it lands. */
private const val SNAP_DAMPING = 0.82f
private const val SNAP_STIFFNESS = 900f

/** The most speed a swipe brings into it, a second: faster than this it would land with a lurch. */
private val SNAP_SPEED = 1400.dp

/** Still this long part way, with nothing moving it, is stranded there and settles. */
private const val STRANDED_MILLIS = 160L

/**
 * Where the block goes, in pixels scrolled, from [at] of a travel of [range]
 * it began at one end of ([closed] or open): a flick decides for itself, and
 * otherwise it changes ends once it is [snap] from the one it left. Pure, for
 * the tests.
 */
internal fun heroRest(at: Float, range: Float, closed: Boolean, velocity: Float, flick: Float, snap: Float): Float = when {
    velocity >= flick -> range
    velocity <= -flick -> 0f
    closed -> if (range - at >= snap.coerceAtMost(range / 2)) 0f else range
    else -> if (at >= snap.coerceAtMost(range / 2)) range else 0f
}

/** Whether a scroll standing at [at] is part way through the block's travel; a pixel from either end is at it. */
internal fun heroPartWay(at: Float, range: Float): Boolean = range > 0f && at > 1f && at < range - 1f

/** How far the block at the top of [list] has closed. Read in layout and drawing, never in composition. */
@Stable
class HeroCollapse internal constructor(val list: LazyListState, private val density: Density, val topInset: Dp) {
    val height: Dp = topInset + BAR_HEIGHT

    private fun px(dp: Dp) = with(density) { dp.toPx() }

    private val block get() = list.layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.key == LISTEN_HERO_KEY }

    /** The block's travel from open to closed, or 0 while it is off the page. */
    val range: Float get() = block?.let { (it.size - px(height)).coerceAtLeast(0f) } ?: 0f

    /** How far the list has scrolled; past the block it is only known to be further. */
    val scrolled: Float
        get() = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE

    /** How much of the block still stands below the bar's foot, in pixels. */
    val room: Float
        get() {
            val item = block
            return when {
                item != null -> (item.offset + item.size - px(height)).coerceAtLeast(0f)
                // Not laid out yet is a page opening at its top.
                list.layoutInfo.visibleItemsInfo.isEmpty() && list.firstVisibleItemIndex == 0 -> Float.MAX_VALUE
                else -> 0f
            }
        }

    private fun between(from: Dp, to: Dp): Float = ((room - px(to)) / (px(from) - px(to))).coerceIn(0f, 1f)

    /** The block's contents: 1 open, 0 once they have faded into its color. */
    val contents: Float get() = between(FADE_FROM, FADE_TO)

    /** The app's name: 0 open, 1 as the bar. */
    val name: Float get() = 1f - between(NAME_FROM, NAME_TO)

    /** The lower corners in pixels, tightening as the block becomes the bar. */
    val corner: Float get() = px(BAR_CORNER) + (px(HERO_CORNER) - px(BAR_CORNER)) * between(FADE_FROM, 0.dp)

    val partWay: Boolean get() = heroPartWay(scrolled, range)

    /** Which end the block last rested at; kept while it is between them. */
    var closed = list.firstVisibleItemIndex > 0
        private set

    /** Notes the end the block stands at, if it stands at one. */
    fun note() {
        if (scrolled <= 1f) closed = false else if (!partWay && range > 0f || list.firstVisibleItemIndex > 0) closed = true
    }

    /** Where a release at [velocity] sends it from here. */
    fun restFor(velocity: Float): Float = heroRest(scrolled, range, closed, velocity, px(FLICK), px(SNAP_AFTER))

    /** Whether a pull has gone far enough to take the block to its other end by itself. */
    fun pulledFar(): Boolean = partWay && restFor(0f) != (if (closed) range else 0f)

    /** How far the page can still come down before the block starts to open, in pixels; null when that is further than can be told. */
    val beforeOpening: Float?
        get() {
            if (list.firstVisibleItemIndex == 0) return (scrolled - range).coerceAtLeast(0f)
            val under = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 1 } ?: return null
            return (px(height) - under.offset).coerceAtLeast(0f)
        }

    /** The rest of the travel to [to], an end of it. */
    suspend fun ScrollScope.snapTo(to: Float, velocity: Float) {
        val from = scrolled
        if (from == Float.MAX_VALUE) return
        var last = from
        AnimationState(from, velocity.coerceIn(-px(SNAP_SPEED), px(SNAP_SPEED))).animateTo(to, spring(SNAP_DAMPING, SNAP_STIFFNESS)) {
            // Landing on the bar the page gives a little past it; at the top there is nothing to give.
            val next = value.coerceAtLeast(0f)
            scrollBy(next - last)
            last = next
        }
        // Whole pixels are what a list scrolls by; what they left over goes now.
        if (list.firstVisibleItemIndex == 0) scrollBy(to - scrolled)
        note()
    }
}

@Composable
internal fun rememberHeroCollapse(list: LazyListState, topInset: Dp): HeroCollapse {
    val density = LocalDensity.current
    val collapse = remember(list, density, topInset) { HeroCollapse(list, density, topInset) }
    // Anything that leaves the block part way without a fling (a finger
    // catching the page and lifting again, a scroll asked for by a screen
    // reader) is finished here. A page too short to scroll any further has
    // nowhere to close to and is left as it stands.
    LaunchedEffect(collapse) {
        snapshotFlow { list.isScrollInProgress }.collectLatest { moving ->
            if (moving) return@collectLatest
            collapse.note()
            delay(STRANDED_MILLIS)
            if (collapse.partWay && list.canScrollForward) {
                list.scroll { with(collapse) { snapTo(restFor(0f), 0f) } }
            }
        }
    }
    return collapse
}

/**
 * Takes the block the rest of the way as soon as a pull has gone far enough.
 * The snap outranks the finger, which is what ends the pull: the page has
 * clicked over, and moving further does nothing until it is touched again.
 */
@Composable
internal fun rememberHeroSnap(collapse: HeroCollapse): NestedScrollConnection {
    val scope = rememberCoroutineScope()
    val haptics = rememberKodaHaptics()
    return remember(collapse, scope, haptics) {
        object : NestedScrollConnection {
            private var snap: Job? = null

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || snap?.isActive == true) return Offset.Zero
                collapse.note()
                if (!collapse.pulledFar()) return Offset.Zero
                val to = collapse.restFor(0f)
                // A page too short to close would only be pushed against its end.
                if (to > 0f && !collapse.list.canScrollForward) return Offset.Zero
                haptics.tick()
                snap = scope.launch {
                    collapse.list.scroll(MutatePriority.PreventUserInput) { with(collapse) { snapTo(to, 0f) } }
                }
                return Offset.Zero
            }
        }
    }
}

/** The list's own fling, except that it stops at the bar from either side and never part way. */
private class HeroFling(
    private val collapse: HeroCollapse,
    private val decay: DecayAnimationSpec<Float>,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        // The bottom of a page shorter than the block's travel is a rest of its own.
        if (collapse.partWay && (collapse.list.canScrollForward || initialVelocity < 0f)) {
            with(collapse) { snapTo(restFor(initialVelocity), initialVelocity) }
            return 0f
        }
        // From the open block a swipe closes it and no more; let go this
        // early, the page had not moved far enough for the pull to do it.
        if (collapse.scrolled <= 1f && collapse.range > 0f && initialVelocity > 0f && collapse.list.canScrollForward) {
            with(collapse) { snapTo(restFor(initialVelocity), initialVelocity) }
            return 0f
        }
        if (abs(initialVelocity) <= 1f) return initialVelocity
        var left = initialVelocity
        // As the platform's own fling: it keeps its length with animations turned off.
        withContext(FullMotion) {
            var last = 0f
            AnimationState(0f, initialVelocity).animateDecay(decay) {
                val wanted = value - last
                last = value
                left = velocity
                val room = if (wanted < 0f) collapse.beforeOpening else null
                val delta = if (room != null) wanted.coerceAtLeast(-room) else wanted
                val moved = scrollBy(delta)
                if (delta != wanted) {
                    // Back at the bar: this is where the page stops.
                    left = 0f
                    cancelAnimation()
                } else if (abs(delta - moved) > 0.5f) {
                    cancelAnimation()
                }
            }
        }
        // Too fast to see the bar coming, the last step can end up inside the block.
        if (collapse.partWay && collapse.list.canScrollForward) {
            with(collapse) { snapTo(range, 0f) }
            return 0f
        }
        collapse.note()
        return left
    }
}

private object FullMotion : MotionDurationScale {
    override val scaleFactor: Float get() = 1f
}

@Composable
internal fun rememberHeroFling(collapse: HeroCollapse): FlingBehavior {
    val decay = rememberSplineBasedDecay<Float>()
    return remember(collapse, decay) { HeroFling(collapse, decay) }
}

/**
 * The bar the block closes into, drawn over the list. Open it is only a
 * fade behind the clock; closed it is the strip with the app's name, and a
 * tap or a pull down on it brings the player back.
 */
@Composable
internal fun BoxScope.HeroBar(
    collapse: HeroCollapse,
    fling: FlingBehavior,
    snap: NestedScrollConnection,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val ground = scheme.primaryContainer
    val ink = scheme.onPrimaryContainer
    com.ivor.ivormusic.ui.theme.StatusBarAppearance(ground)
    val scope = rememberCoroutineScope()
    val closed by remember(collapse) { derivedStateOf { collapse.room <= 1f } }
    // The bar takes touches as the bar, and for as long as the pull that began
    // on it lasts; open, everything under it is the block's own.
    var touchable by remember(collapse) { mutableStateOf(closed) }
    LaunchedEffect(collapse) {
        snapshotFlow { closed to collapse.list.isScrollInProgress }
            .collect { (shut, moving) -> touchable = shut || (touchable && moving) }
    }
    val press = remember { MutableInteractionSource() }
    val showPlayer = stringResource(R.string.listen_show_player)
    val path = remember { Path() }
    Box(
        modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(collapse.height)
            .drawBehind {
                // Past its fade the block is plain color, and the bar is the same color over it.
                if (collapse.room < FADE_TO.toPx() / 2) {
                    val radius = CornerRadius(BAR_CORNER.toPx())
                    path.rewind()
                    path.addRoundRect(
                        RoundRect(0f, 0f, size.width, size.height, CornerRadius.Zero, CornerRadius.Zero, radius, radius),
                    )
                    drawPath(path, ground)
                } else {
                    val inset = collapse.topInset.toPx()
                    val foot = inset + CLOCK_FADE.toPx()
                    val shown = (collapse.scrolled / CLOCK_FADE.toPx()).coerceIn(0f, 1f)
                    if (shown > 0f && foot > 0f) {
                        drawRect(
                            Brush.verticalGradient(
                                0f to ground,
                                inset / foot to ground,
                                1f to ground.copy(alpha = 0f),
                                endY = foot,
                            ),
                            size = Size(size.width, foot),
                            alpha = shown,
                        )
                    }
                }
            }
            .then(
                if (touchable) {
                    Modifier
                        // A pull on the bar moves the page under it.
                        .nestedScroll(snap)
                        .scrollable(collapse.list, Orientation.Vertical, reverseDirection = true, flingBehavior = fling)
                        .clickable(
                            interactionSource = press,
                            indication = null,
                            role = Role.Button,
                            onClickLabel = showPlayer,
                        ) {
                            scope.launch {
                                val list = collapse.list
                                // From further down the page there is the page to pass first.
                                if (list.firstVisibleItemIndex > 0) list.animateScrollToItem(0)
                                else list.scroll { with(collapse) { snapTo(0f, 0f) } }
                            }
                        }
                } else {
                    Modifier.clearAndSetSemantics { }
                },
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(Modifier.height(BAR_HEIGHT), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = ink,
                maxLines = 1,
                modifier = Modifier
                    .graphicsLayer {
                        val shown = collapse.name
                        alpha = shown
                        // It comes up with the block's foot, a little behind it.
                        translationY = (1f - shown) * 14.dp.toPx()
                    }
                    .semantics { heading() },
            )
        }
    }
}
