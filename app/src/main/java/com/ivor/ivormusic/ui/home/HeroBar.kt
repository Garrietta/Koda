package com.ivor.ivormusic.ui.home

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.util.rememberKodaHaptics
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * The playing song's block closing into Home's top bar, which is the page's
 * own tabs.
 *
 * The block is the first item of the list and simply scrolls. As its foot
 * comes up the page its contents fade into its own color, that color gives
 * way to the page's, and the tabs that stood under it come up with it to
 * stand under the clock. There is one row of tabs [owner's choice, December
 * 2026]: near the top the page hands its row to the bar, which draws it
 * exactly where the page had it and keeps it there while the rest of the page
 * passes behind.
 *
 * Open and closed are two places the page clicks into, and nothing rests
 * between them [owner's choice, December 2026]. A pull past [SNAP_AFTER]
 * takes the block the rest of the way at once, finger still down; one let go
 * before that goes back, or on if it was a flick. A swipe never carries
 * through: closing stops at the bar, and a fling back up the page stops there
 * too, so opening the player is always a pull of its own.
 */

/** Over the tabs where they stand on the page, their height, and from the status bar to them once they are the bar. */
internal val HERO_TABS_ABOVE = 14.dp
private val TABS_HEIGHT = 48.dp
private val TABS_BELOW_CLOCK = 6.dp

/** The page's color carries on this far under the tabs, and then fades out over this much. */
private val BAR_FOOT = 6.dp
private val BAR_FADE = 14.dp

/** The block's lower corners while it is open, and as it closes. */
internal val HERO_CORNER = 44.dp
private val CLOSED_CORNER = 26.dp

/** How much of the block is left as its contents start to fade, and when they are gone. */
private val FADE_FROM = 200.dp
private val FADE_TO = 64.dp

/** From here to nothing left the block's color gives way to the page's; the bar has the tabs from here too. */
private val HANDOVER = 60.dp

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
    /** From the top of the screen to the tabs once they are the bar. */
    val tabsTop: Dp = maxOf(topInset + TABS_BELOW_CLOCK, HERO_TABS_ABOVE + 2.dp)

    /** Where the block's foot stands once it has closed: as far above the tabs as it is on the page, up behind the clock. */
    val foot: Dp = tabsTop - HERO_TABS_ABOVE

    /** The bar, down to where the page under it starts to show. */
    val barHeight: Dp = tabsTop + TABS_HEIGHT + BAR_FOOT

    private fun px(dp: Dp) = with(density) { dp.toPx() }

    private val block get() = list.layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.key == LISTEN_HERO_KEY }

    /** The block's travel from open to closed, or 0 while it is off the page. */
    val range: Float get() = block?.let { (it.size - px(foot)).coerceAtLeast(0f) } ?: 0f

    /** How far the list has scrolled; past the block it is only known to be further. */
    val scrolled: Float
        get() = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE

    /** How much of the block still stands to go before it has closed, in pixels. */
    val room: Float
        get() {
            val item = block
            return when {
                item != null -> (item.offset + item.size - px(foot)).coerceAtLeast(0f)
                // Not laid out yet is a page opening at its top.
                list.layoutInfo.visibleItemsInfo.isEmpty() && list.firstVisibleItemIndex == 0 -> Float.MAX_VALUE
                else -> 0f
            }
        }

    private fun between(from: Dp, to: Dp): Float = ((room - px(to)) / (px(from) - px(to))).coerceIn(0f, 1f)

    /** The block's contents: 1 open, 0 once they have faded into its color. */
    val contents: Float get() = between(FADE_FROM, FADE_TO)

    /** The page's color coming up over the block's: 0 open, 1 as the bar. */
    val page: Float get() = 1f - between(HANDOVER, 0.dp)

    /** Whether the bar has the tabs rather than the page. */
    val hasTabs: Boolean get() = room < px(HANDOVER)

    /** The lower corners in pixels, tightening as the block closes. */
    val corner: Float get() = px(CLOSED_CORNER) + (px(HERO_CORNER) - px(CLOSED_CORNER)) * between(FADE_FROM, 0.dp)

    val partWay: Boolean get() = heroPartWay(scrolled, range)

    /**
     * The bar takes touches: as the bar, and for as long as the pull that
     * began on it lasts. Open, everything under it is the block's own.
     */
    internal var touchable by mutableStateOf(list.firstVisibleItemIndex > 0)

    /**
     * The bar has the tabs, so the page leaves its own row out. Both read this
     * in composition, so the row changes hands within one frame and there is
     * never a second one, or none.
     */
    val barUp: Boolean by derivedStateOf { hasTabs || touchable }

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
            return (px(foot) - under.offset).coerceAtLeast(0f)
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
 * The bar the block closes into, drawn over the list. Open it is only a fade
 * behind the clock. Closing, it takes the page's [tabs] over where they are
 * and keeps them once they reach the clock; a pull down on it brings the
 * player back.
 */
@Composable
internal fun BoxScope.HeroBar(
    collapse: HeroCollapse,
    fling: FlingBehavior,
    snap: NestedScrollConnection,
    modifier: Modifier = Modifier,
    tabs: @Composable (Modifier) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val block = scheme.primaryContainer
    val page = scheme.background
    val closed by remember(collapse) { derivedStateOf { collapse.room <= 1f } }
    val overPage by remember(collapse) { derivedStateOf { collapse.page > 0.5f } }
    com.ivor.ivormusic.ui.theme.StatusBarAppearance(if (overPage) page else block)
    LaunchedEffect(collapse) {
        snapshotFlow { closed to collapse.list.isScrollInProgress }
            .collect { (shut, moving) -> collapse.touchable = shut || (collapse.touchable && moving) }
    }
    Box(
        modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(collapse.barHeight + BAR_FADE)
            .drawBehind {
                val inset = collapse.topInset.toPx()
                val clock = inset + CLOCK_FADE.toPx()
                val shown = (collapse.scrolled / CLOCK_FADE.toPx()).coerceIn(0f, 1f)
                val over = collapse.page
                if (shown > 0f && over < 1f) {
                    drawRect(
                        Brush.verticalGradient(
                            0f to block,
                            inset / clock to block,
                            1f to block.copy(alpha = 0f),
                            endY = clock,
                        ),
                        size = Size(size.width, clock),
                        alpha = shown,
                    )
                }
                if (over > 0f) {
                    drawRect(
                        Brush.verticalGradient(
                            0f to page,
                            1f - BAR_FADE.toPx() / size.height to page,
                            1f to page.copy(alpha = 0f),
                        ),
                        alpha = over,
                    )
                }
            },
    ) {
        if (collapse.barUp) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(collapse.barHeight)
                    .then(
                        if (collapse.touchable) {
                            Modifier
                                // A pull on the bar moves the page under it.
                                .nestedScroll(snap)
                                .scrollable(collapse.list, Orientation.Vertical, reverseDirection = true, flingBehavior = fling)
                                // What is under the bar is not reached through it.
                                .pointerInput(Unit) { detectTapGestures { } }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                tabs(
                    Modifier
                        .padding(top = collapse.tabsTop)
                        // Where the page has them until they reach the clock, and there from then on.
                        .graphicsLayer { translationY = collapse.room.coerceAtMost(size.height * 20f) },
                )
            }
        }
    }
}

/**
 * The height the page needs under its last shelf for the block to be able to
 * close: a page with little on it is made just long enough, and any other
 * keeps [least].
 */
@Composable
internal fun rememberHeroTail(collapse: HeroCollapse, tailKey: Any, least: Dp): HeroTail {
    val density = LocalDensity.current
    val tail = remember(collapse, density) { HeroTail(collapse, density, least) }
    LaunchedEffect(tail) {
        snapshotFlow {
            val info = collapse.list.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull { it.index == 1 }
            val last = info.visibleItemsInfo.lastOrNull()?.takeIf { it.key == tailKey }
            when {
                info.visibleItemsInfo.isEmpty() -> null
                first == null || last == null -> 0
                else -> info.viewportSize.height - info.afterContentPadding - with(density) { collapse.foot.roundToPx() } -
                    (last.offset - first.offset) + 1
            }
        }.collect { needed -> if (needed != null) tail.height = with(density) { needed.toDp() }.coerceAtLeast(least) }
    }
    return tail
}

/** The last, empty item of a page the block closes over. */
@Stable
internal class HeroTail(private val collapse: HeroCollapse, private val density: Density, least: Dp) {
    var height by mutableStateOf(least)

    /**
     * Shows another tab's page from its top, with the tabs staying the bar.
     * The page is made long enough beforehand, so one shorter than the last
     * cannot drop the player open while it is measured.
     */
    suspend fun toTop() {
        height = with(density) { collapse.list.layoutInfo.viewportSize.height.toDp() }
        collapse.list.scrollToItem(1, -with(density) { collapse.foot.roundToPx() })
    }
}
