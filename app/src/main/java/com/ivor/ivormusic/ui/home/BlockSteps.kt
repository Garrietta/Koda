package com.ivor.ivormusic.ui.home

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.util.rememberKodaHaptics
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Home moves in steps, like the blocks of a rolling desk clock: the header
 * and search stay put, and under them two blocks are always in view, each
 * half the room. The motion follows three patterns that are known to work:
 *
 *  - Masking, as Material 3's carousel does at its edges. A block never
 *    shrinks or stretches; a rounded window over it does. As a step turns,
 *    the top block's window closes up into the top edge, its content kept
 *    centred in what is left, and it fades back; the lower block slides up
 *    whole into the top slot; and the next block's window opens up from the
 *    foot into the room the others leave. The three windows tile the space
 *    with the same gap between them at every moment, so nothing overlaps
 *    and nothing jumps (stepWindow).
 *
 *  - Following the finger, as a list does. The blocks move with the finger
 *    the whole way, through as many steps as it travels, and a finger that
 *    touches them while they are still moving catches them where they are.
 *    Past the first or last step they still give, less and less, like a list
 *    pulled past its end. Each pass over the middle between two steps gives
 *    a light tick, like the detents of a dial.
 *
 *  - Snapping with a bouncy spring, as Material 3 Expressive's pager does.
 *    Let go and the blocks settle on a step: the nearer one after a slow
 *    release, the next one along after a flick, further after a hard fling.
 *    The spring starts at the finger's own speed, so nothing stops and
 *    restarts, and it swings a little past the step and back (stepDamping
 *    keeps that swing the same size over a long travel).
 *
 * The last step is different when something is playing on a phone: the
 * bar itself turns into the last block. The Now playing block grows up out
 * of the bar's own rectangle into the bottom slot and the bar's space
 * below it, while the bar fades away into it. The stepper reports how far
 * that has gone ([HomeSteps.morph]) so the bar can follow.
 *
 * One coroutine owns the position [scar]: every settle is one animation it
 * runs, and a new one (a finger taking hold, a release, a step asked for
 * from outside) replaces it in order, so nothing can cancel a settle and
 * leave the blocks frozen part way. While a finger has hold of the blocks
 * they are drawn where it has them ([HomeSteps.fingerAt]) and the position
 * is not touched at all. The steps take their own drags rather than
 * scrolling, so a swipe here neither hides the navigation nor closes the
 * bar into its bubble.
 */

/** The gap between blocks, and between the lower block and the bar. */
internal val STEP_GAP = 10.dp

/** The now-playing bar's height, which the last block grows out of and over. */
internal val STEP_BAR = 68.dp

/** The rounding of a window's moving edge, where it cuts across a block. */
private val STEP_MASK_RADIUS = 28.dp

/** The share of the last step over which the Now playing block fades in out of the bar. */
private const val BAR_BLOCK_FADE_IN = 0.15f

/** The shortest time between two ticks, so a fling through several steps ticks once per step rather than rattling. */
private const val STEP_TICK_GAP_MILLIS = 40L

/** Further than this from their step, in steps, the blocks are still visibly moving and a touch catches them. */
private const val STEP_CATCH = 0.03f

/** How far a finger pulls down past the first step, in steps, for letting go to open the search. */
private const val STEP_PULL_OPEN = 0.22f

/** How close, in steps, a settle comes before it lands; under a pixel on any phone. */
private const val STEP_SETTLED = 0.001f

/** What the owner of the position is asked to do. */
internal sealed interface StepEvent {
    /** A finger took hold: whatever was moving the blocks stops. */
    data object Grab : StepEvent

    /** The finger let go at [velocity] steps a second; the blocks settle on the target. */
    data class Release(val velocity: Float) : StepEvent

    /** A step was asked for from outside (the tab tapped, the blocks changed); the blocks go there from [velocity]. */
    data class Go(val velocity: Float) : StepEvent
}

/**
 * Where Home's steps stand, shared with the screen that hosts the bar:
 * which step is up, whether the blocks are what is on screen, and how far
 * the bar has turned into the Now playing block.
 */
@Stable
class HomeSteps {
    /** Where the blocks stand when no finger has them: 0 is the first two; fractional while they settle. */
    val position = Animatable(0f, STEP_SETTLED)

    /** The step the blocks are at or settling on. */
    var target by mutableIntStateOf(0)
        internal set

    /** A finger has hold of the blocks, so they are drawn at [fingerAt] rather than [position]. */
    var held by mutableStateOf(false)
        internal set

    /** Where the finger has the blocks while it holds them, in steps. */
    var fingerAt by mutableFloatStateOf(0f)
        internal set

    /** The finger is down on the blocks; set and cleared by the gesture itself, never by the owner. */
    internal var fingerDown = false

    /** Where the blocks are drawn. */
    val shown: Float get() = if (held) fingerAt else position.value

    /**
     * How far a finger has pulled down past the first step, 0 to 1: at 1,
     * letting go opens what [onPullOpen] opens (Home's search page, which
     * previews its opening as the pull goes).
     */
    var pull by mutableFloatStateOf(0f)
        internal set

    /** Opens what a pull past the first step opens, given how far the pull went; null when nothing does. */
    var onPullOpen: ((Float) -> Unit)? = null

    /** A step's height in pixels, as last laid out. */
    internal var stepPx by mutableFloatStateOf(1f)

    /**
     * How far, in pixels, the blocks stand below the first step (pulled
     * past it, or bouncing back): the room the search pill stretches into.
     */
    val pullStretch: Float
        get() = if (onPullOpen == null) 0f else (-shown).coerceAtLeast(0f) * stepPx

    /** The owner's instructions, newest first; one waiting is enough. */
    internal val events = Channel<StepEvent>(Channel.CONFLATED)

    /** Sends the blocks to [step]; the stepper plays the travel. */
    fun stepTo(step: Int) {
        target = step.coerceIn(0, lastStep)
        events.trySend(StepEvent.Go(position.velocity))
    }

    /** How many blocks there are. */
    var count by mutableIntStateOf(0)

    /** Whether the last block is the Now playing one, grown out of the bar. */
    var endsWithBar by mutableStateOf(false)

    /** Home's blocks are on screen: Home's tab, the stepped layout, no search and no block's page open. */
    var landing by mutableStateOf(false)

    /** Something is open over Home (the DJ, a page grown from a tile); the bar keeps its usual ways there. */
    var overlayOpen by mutableStateOf(false)

    /**
     * The unfolded Home is on screen with its Now playing panel, which takes
     * the bar's place: the bar stays hidden there until a page opens over it.
     */
    var wideLanding by mutableStateOf(false)

    /** The Listen now Home is on screen with nothing open over it, so its own player stands in for the bar's. */
    var heroLanding by mutableStateOf(false)

    /** The bar is hidden behind the unfolded Home's panel. */
    val panelShowing: Boolean get() = wideLanding && !overlayOpen

    /** The last step: the final two blocks in view. */
    val lastStep: Int get() = (count - 2).coerceAtLeast(0)

    /** How far the bar has turned into the Now playing block, 0 to 1. */
    val morph: Float
        get() = if (!endsWithBar || count < 2) 0f else (shown - (count - 3)).coerceIn(0f, 1f)

    /** The bar is a bar here, never a bubble, and follows [morph]. */
    val stepping: Boolean get() = landing && !overlayOpen
}

/** A rounded window cut across a block, in the block's own coordinates, rounded only on the edges that cut it. */
private class StepWindowShape(
    private val top: Float,
    private val bottom: Float,
    private val radius: Float,
    private val roundTop: Boolean,
    private val roundBottom: Boolean,
) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline {
        val t = if (roundTop) androidx.compose.ui.geometry.CornerRadius(radius) else androidx.compose.ui.geometry.CornerRadius.Zero
        val b = if (roundBottom) androidx.compose.ui.geometry.CornerRadius(radius) else androidx.compose.ui.geometry.CornerRadius.Zero
        return androidx.compose.ui.graphics.Outline.Rounded(
            androidx.compose.ui.geometry.RoundRect(0f, top, size.width, bottom, t, t, b, b),
        )
    }
}

/**
 * The blocks as steps: [count] blocks, each drawn by [block] at the
 * height it is given. The box fills down to the bottom of the bar
 * ([barReserve] is the bar and the gap above it, zero with nothing
 * playing), so two blocks and the bar fill it exactly.
 */
@Composable
internal fun BlockSteps(
    steps: HomeSteps,
    count: Int,
    endsWithBar: Boolean,
    barReserve: Dp,
    modifier: Modifier = Modifier,
    /** Room at the box's foot, below the bar, that the blocks pass through behind it as they come and go. */
    footRoom: Dp = 0.dp,
    block: @Composable (index: Int, morph: () -> Float) -> Unit,
) {
    val haptics = rememberKodaHaptics()
    LaunchedEffect(count, endsWithBar) {
        steps.count = count
        steps.endsWithBar = endsWithBar
        if (steps.target > steps.lastStep) steps.stepTo(steps.lastStep)
    }
    // The one owner of the position. Coming back on screen, anything left
    // over from before (a settle cut short, a finger that never let go)
    // lands on the target at once. After that each instruction replaces the
    // one before: a finger taking hold stops the blocks where they are, and
    // a release or a step asked for settles them on the target, starting at
    // the speed they were already going.
    LaunchedEffect(steps) {
        while (steps.events.tryReceive().isSuccess) Unit
        steps.fingerDown = false
        steps.held = false
        steps.pull = 0f
        if (steps.position.value != steps.target.toFloat()) steps.position.snapTo(steps.target.toFloat())
        steps.events.receiveAsFlow().collectLatest { event ->
            // The finger has the blocks; its release decides where they go.
            if (steps.fingerDown) return@collectLatest
            // Hand the blocks over from the finger without a jump.
            if (steps.held) {
                steps.position.snapTo(steps.fingerAt)
                steps.held = false
            }
            val velocity = when (event) {
                is StepEvent.Release -> event.velocity
                is StepEvent.Go -> event.velocity
                StepEvent.Grab -> 0f
            }
            val target = steps.target.toFloat()
            val distance = target - steps.position.value
            if (distance == 0f && velocity == 0f) return@collectLatest
            steps.position.animateTo(
                target,
                spring(dampingRatio = stepDamping(distance), stiffness = STEP_STIFFNESS, visibilityThreshold = STEP_SETTLED),
                initialVelocity = velocity,
            )
        }
    }
    // A tick each time the blocks pass the middle between two steps, under
    // the finger or on their own.
    LaunchedEffect(steps) {
        var lastTick = 0L
        snapshotFlow { nearestStep(steps.shown) }.drop(1).collect {
            val now = SystemClock.uptimeMillis()
            if (now - lastTick >= STEP_TICK_GAP_MILLIS) {
                lastTick = now
                haptics.tick()
            }
        }
    }
    // A firmer bump the moment a pull down past the first step is far enough
    // to open the search on letting go, and nothing when it is taken back.
    LaunchedEffect(steps) {
        snapshotFlow { steps.pull >= 1f }.drop(1).collect { ready -> if (ready) haptics.threshold() }
    }
    var stepPx by remember { mutableFloatStateOf(1f) }
    // Where the finger would have the blocks if there were no ends, in steps.
    var raw by remember { mutableFloatStateOf(0f) }
    fun grab() {
        val shown = steps.shown
        raw = stepUnedge(shown, steps.lastStep)
        steps.fingerAt = shown
        steps.fingerDown = true
        steps.held = true
        steps.events.trySend(StepEvent.Grab)
    }
    // Moving visibly: a touch now catches the blocks rather than tapping a
    // tile. The last pixels of a bounce do not count, so a tap straight
    // after a swipe still opens what it lands on.
    val moving by remember { derivedStateOf { abs(steps.position.value - steps.target) > STEP_CATCH } }
    val drag = rememberDraggableState { delta ->
        if (!steps.fingerDown) grab()
        raw -= delta / stepPx
        steps.fingerAt = stepEdge(raw, steps.lastStep)
        steps.pull = if (raw < 0f && steps.onPullOpen != null) (-raw / STEP_PULL_OPEN).coerceIn(0f, 1f) else 0f
    }
    Layout(
        content = { for (i in 0 until count) block(i) { if (endsWithBar && i == count - 1) steps.morph else 0f } },
        modifier = modifier
            .fillMaxSize()
            .draggable(
                drag,
                Orientation.Vertical,
                // Blocks still moving are caught by the first touch, as a
                // flung list is, rather than after the touch slop.
                startDragImmediately = moving,
                onDragStarted = { if (!steps.fingerDown) grab() },
                onDragStopped = { velocity ->
                    if (steps.fingerDown) {
                        steps.fingerDown = false
                        val pulled = steps.pull
                        steps.pull = 0f
                        if (pulled >= 1f) steps.onPullOpen?.invoke(pulled)
                        val last = steps.lastStep
                        // Onward is up the screen.
                        val speed = -velocity / stepPx
                        val target = releaseTarget(steps.fingerAt, speed, last)
                        steps.target = target
                        steps.events.trySend(StepEvent.Release(carriedVelocity(speed, target, last)))
                    }
                },
            ),
    ) { measurables, constraints ->
        val gap = STEP_GAP.roundToPx()
        val bar = if (endsWithBar) barReserve.roundToPx() else 0
        val height = constraints.maxHeight
        val width = constraints.maxWidth
        // The blocks and the bar fill the room above the foot; a block coming
        // or going passes on through the foot, behind the bar, to the box's end.
        val above = (height - footRoom.roundToPx()).coerceAtLeast(1)
        val slot = ((above - bar - gap) / 2).coerceAtLeast(1)
        val pitch = slot + gap
        stepPx = pitch.toFloat()
        steps.stepPx = stepPx
        val position = steps.shown
        val barHeight = STEP_BAR.roundToPx()
        val maskRadius = STEP_MASK_RADIUS.toPx()
        layout(width, height) {
            measurables.forEachIndexed { index, measurable ->
                val at = index - position
                val isBarBlock = endsWithBar && index == count - 1
                if (isBarBlock) {
                    if (at < -1f || at > 2f) return@forEachIndexed
                    // Grown out of the bar: from its rectangle at the foot of
                    // the box to the bottom slot and the bar's room below it.
                    // Until the last step begins it is not drawn at all, and
                    // it fades in over the first moments of the turn, so its
                    // corners never show around the bar's round ends.
                    val m = (2f - at).coerceIn(0f, 1f)
                    if (m <= 0f) return@forEachIndexed
                    val full = slot + bar
                    val h = (barHeight + (full - barHeight) * m).roundToInt().coerceAtLeast(1)
                    // Swinging past the last step, it rises on with the block above.
                    val past = ((1f - at) * pitch).coerceAtLeast(0f)
                    val top = ((above - barHeight) + (pitch - (above - barHeight)) * m - past).roundToInt()
                    val placeable = measurable.measure(Constraints.fixed(width, h))
                    placeable.placeWithLayer(0, top, zIndex = 0.5f) {
                        alpha = (m / BAR_BLOCK_FADE_IN).coerceIn(0f, 1f)
                    }
                } else {
                    val window = stepWindow(at, slot.toFloat(), gap.toFloat(), foot = height.toFloat()) ?: return@forEachIndexed
                    // Laid out whole. In a window narrower than the block its
                    // content is centred and cut to the window; in one with room
                    // for it (coming up from the foot) it sits at its own place.
                    val placeable = measurable.measure(Constraints.fixed(width, slot))
                    val y = if (window.height >= slot) window.top else (window.top + window.bottom) / 2f - slot / 2f
                    val whole = window.height >= slot - 0.5f
                    val fade = stepFade(at)
                    placeable.placeWithLayer(0, y.roundToInt()) {
                        alpha = fade
                        if (!whole) {
                            val top = window.top - y.roundToInt()
                            shape = StepWindowShape(
                                top = top,
                                bottom = top + window.height,
                                radius = minOf(maskRadius, window.height / 2f),
                                roundTop = at > 1f,
                                roundBottom = at < 0f,
                            )
                            clip = true
                        }
                    }
                }
            }
        }
    }
}

/** Sends the steps back to the first, as a tap on Home's tab does. */
fun HomeSteps.toFirst() {
    stepTo(0)
}
