package com.ivor.ivormusic.ui.home

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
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
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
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
 * The list never rests part way. A release inside the block's travel, or a
 * fling that would stop in it, settles open or closed (HeroFling); a fling
 * that would carry past it is left alone.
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

/** A block closed further than this share of its travel closes the rest of the way on a slow release. */
private const val CLOSES_FROM = 0.4f

/** Still this long part way, with nothing moving it, is stranded there and settles. */
private const val STRANDED_MILLIS = 160L

/**
 * Where the block settles, in pixels scrolled, from [at] of a travel of
 * [range]: a flick decides for itself, and a slow release goes to whichever
 * end it has come far enough for. Pure, for the tests.
 */
internal fun heroRest(at: Float, range: Float, velocity: Float, flick: Float): Float = when {
    velocity >= flick -> range
    velocity <= -flick -> 0f
    else -> if (at > range * CLOSES_FROM) range else 0f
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

    /** The rest of the travel to one end, as a spring that lands without a bounce: the page follows it. */
    suspend fun ScrollScope.settle(velocity: Float) {
        val range = range
        val from = scrolled
        val to = heroRest(from, range, velocity, px(FLICK))
        var last = from
        AnimationState(from, velocity).animateTo(to, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)) {
            val next = value.coerceIn(0f, range)
            scrollBy(next - last)
            last = next
        }
        // Whole pixels are what a list scrolls by; what they left over goes now.
        if (heroPartWay(scrolled, range) || scrolled <= 1f) scrollBy(to - scrolled)
    }
}

@Composable
internal fun rememberHeroCollapse(list: LazyListState, topInset: Dp): HeroCollapse {
    val density = LocalDensity.current
    val collapse = remember(list, density, topInset) { HeroCollapse(list, density, topInset) }
    // Anything that leaves the block part way without a fling (a finger
    // catching a settle and lifting again, a scroll asked for by a screen
    // reader) is finished here. A page too short to scroll any further has
    // nowhere to close to and is left as it stands.
    LaunchedEffect(collapse) {
        snapshotFlow { list.isScrollInProgress }.collectLatest { moving ->
            if (moving) return@collectLatest
            delay(STRANDED_MILLIS)
            if (collapse.partWay && list.canScrollForward) list.scroll { with(collapse) { settle(0f) } }
        }
    }
    return collapse
}

/** The list's own fling, except that it never comes to rest part way through the block. */
private class HeroFling(
    private val collapse: HeroCollapse,
    private val decay: DecayAnimationSpec<Float>,
) : FlingBehavior {
    /** Whether a fling at [velocity] from here stops inside the block. */
    private fun stopsInside(velocity: Float): Boolean {
        val at = collapse.scrolled
        val range = collapse.range
        return at < range && decay.calculateTargetValue(at, velocity) in 0f..range
    }

    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        // The bottom of a page shorter than the block's travel is a rest of its own.
        fun settles() = collapse.partWay && (collapse.list.canScrollForward || initialVelocity < 0f)
        if (settles() && stopsInside(initialVelocity)) {
            with(collapse) { settle(initialVelocity) }
            return 0f
        }
        var left = initialVelocity
        if (abs(initialVelocity) > 1f) {
            // As the platform's own fling: it keeps its length with animations turned off.
            withContext(FullMotion) {
                var last = 0f
                AnimationState(0f, initialVelocity).animateDecay(decay) {
                    val delta = value - last
                    val moved = scrollBy(delta)
                    last = value
                    left = velocity
                    // Stopped by an end of the list, or come back up into the block to stop there.
                    if (abs(delta - moved) > 0.5f || (velocity < 0f && collapse.partWay && stopsInside(velocity))) cancelAnimation()
                }
            }
        }
        if (settles()) {
            with(collapse) { settle(left) }
            return 0f
        }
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
internal fun BoxScope.HeroBar(collapse: HeroCollapse, fling: FlingBehavior, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val ground = scheme.primaryContainer
    val ink = scheme.onPrimaryContainer
    com.ivor.ivormusic.ui.theme.StatusBarAppearance(ground)
    val scope = rememberCoroutineScope()
    val haptics = rememberKodaHaptics()
    val closed by remember(collapse) { derivedStateOf { collapse.room <= 1f } }
    LaunchedEffect(collapse) {
        // Under a finger or its fling only: a page coming back already closed is silent.
        snapshotFlow { closed }.drop(1).collect { if (it && collapse.list.isScrollInProgress) haptics.tick() }
    }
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
                        .scrollable(collapse.list, Orientation.Vertical, reverseDirection = true, flingBehavior = fling)
                        .clickable(
                            interactionSource = press,
                            indication = null,
                            role = Role.Button,
                            onClickLabel = showPlayer,
                        ) { scope.launch { collapse.list.animateScrollToItem(0) } }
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
