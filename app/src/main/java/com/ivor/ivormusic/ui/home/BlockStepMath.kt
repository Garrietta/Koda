package com.ivor.ivormusic.ui.home

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt

/*
 * The arithmetic of Home's steps, kept free of Android so it can be tested
 * on its own: where each block's window is, how the blocks give at either
 * end under the finger, which step a release lands on, and how bouncy the
 * spring that carries them there is. Positions are in steps: 0 is the
 * first two blocks in view, 1 the next pair, and so on.
 */

/** How much a block closing into the top fades back by the time it is gone. */
private const val STEP_FADE_OUT = 0.6f

/**
 * Past either end the blocks still follow the finger, but give less the
 * further it goes: at first at this share of its travel, never more than
 * [STEP_EDGE_MOST] of a step, like a list pulled past its end.
 */
private const val STEP_EDGE_GIVE = 0.45f
internal const val STEP_EDGE_MOST = 0.16f

/** A release faster than this, in steps a second, goes on to the next step in its direction however short the swipe was. */
internal const val STEP_FLICK = 1.2f

/**
 * How far a release travels on its own momentum, in seconds of its speed:
 * a hard fling carries on through a step or two before it settles.
 */
private const val STEP_PROJECT_SECONDS = 0.2f

/** The fastest a release is taken to be, for how far it carries and how fast the spring starts. */
private const val STEP_FLING_MOST = 12f

/**
 * Of a release's speed, the spring starts with at most this much, and a
 * share of it when that speed points past the first or last step: the
 * blocks bounce against an end, they do not fly past it.
 */
private const val STEP_CARRY_MOST = 6f
private const val STEP_CARRY_AT_END = 0.4f

/**
 * A step's spring is bouncy, Material 3 Expressive's way: it passes the
 * step by a little and swings back. Over one step it is this loose; over
 * several (a hard fling, or the tab tapped to go back to the top) it firms
 * up towards [STEP_DAMPING_LONG], so the swing past stays about the same
 * size however far the blocks travelled instead of growing with distance.
 */
internal const val STEP_DAMPING = 0.62f
private const val STEP_DAMPING_LONG = 0.86f
internal const val STEP_STIFFNESS = 520f

/** The part of the steps' box a block is seen through, top and bottom in pixels from the box's top. */
internal data class StepWindow(val top: Float, val bottom: Float) {
    val height: Float get() = bottom - top
}

/**
 * The window of a block at [at] steps from the top slot (0 the top slot,
 * 1 the bottom, -1 gone above, 2 still to come), for slots [slot] tall
 * with [gap] between them; null when none of it shows.
 *
 * Going up out of the top slot its window closes into the top edge; between
 * the slots it is whole and moves; coming into the bottom slot its window
 * opens up from [foot] (the box's foot, below the bottom slot when there is
 * room there behind the bar), its top edge following the block above at
 * one gap's distance. At every position the windows in view tile the box.
 */
internal fun stepWindow(at: Float, slot: Float, gap: Float, foot: Float = 2 * slot + gap): StepWindow? {
    val pitch = slot + gap
    val window = when {
        at <= -1f || at >= 2f -> return null
        // Its foot stays one gap above the block rising into the top slot.
        at < 0f -> StepWindow(0f, (1f + at) * pitch - gap)
        at <= 1f -> StepWindow(at * pitch, at * pitch + slot)
        else -> StepWindow(at * pitch, maxOf(foot, slot + pitch))
    }
    return window.takeIf { it.height > 0.5f }
}

/**
 * How opaque a block at [at] is: fading back as it closes into the top,
 * and coming up out of nothing from the foot, so a block arrives and leaves
 * there as a fade rather than at an edge.
 */
internal fun stepFade(at: Float): Float = when {
    at < 0f -> 1f - STEP_FADE_OUT * (-at).coerceIn(0f, 1f)
    at > 1f -> 1f - (at - 1f).coerceIn(0f, 1f)
    else -> 1f
}

/** How far the blocks give for a finger [past] steps beyond an end. */
private fun edgeGive(past: Float): Float = STEP_EDGE_MOST * (1f - exp(-past * STEP_EDGE_GIVE / STEP_EDGE_MOST))

/** How far beyond an end a finger is for the blocks to have given [given]: the inverse of [edgeGive]. */
private fun edgePast(given: Float): Float {
    val g = given.coerceIn(0f, STEP_EDGE_MOST * 0.98f)
    return -STEP_EDGE_MOST / STEP_EDGE_GIVE * ln(1f - g / STEP_EDGE_MOST)
}

/**
 * Where the blocks are drawn for a finger at [raw] steps (where it would
 * have them with no ends): with it between the first step and [last],
 * past either end giving less and less.
 */
internal fun stepEdge(raw: Float, last: Int): Float = when {
    raw < 0f -> -edgeGive(-raw)
    raw > last -> last + edgeGive(raw - last)
    else -> raw
}

/**
 * Where a finger catching the blocks drawn at [shown] has them, so the
 * blocks do not jump when it takes hold during a bounce past an end: the
 * inverse of [stepEdge].
 */
internal fun stepUnedge(shown: Float, last: Int): Float = when {
    shown < 0f -> -edgePast(-shown)
    shown > last -> last + edgePast(shown - last)
    else -> shown
}

/**
 * The step a finger letting go at [at] with [velocity] steps a second
 * (positive onward) lands on, within 0 to [last]. A slow release settles
 * on the nearer step; a flick goes on to the next one in its direction;
 * a hard fling carries on as far as its momentum takes it.
 */
internal fun releaseTarget(at: Float, velocity: Float, last: Int): Int {
    val v = velocity.coerceIn(-STEP_FLING_MOST, STEP_FLING_MOST)
    val carried = (at + v * STEP_PROJECT_SECONDS).roundToInt()
    val target = when {
        v >= STEP_FLICK -> maxOf(floor(at).toInt() + 1, carried)
        v <= -STEP_FLICK -> minOf(ceil(at).toInt() - 1, carried)
        else -> at.roundToInt()
    }
    return target.coerceIn(0, last.coerceAtLeast(0))
}

/**
 * The speed the spring starts with for a release at [velocity] towards
 * [target]: the release's own, so the motion carries on unbroken, capped,
 * and cut down when it points past the first or last step.
 */
internal fun carriedVelocity(velocity: Float, target: Int, last: Int): Float {
    val v = velocity.coerceIn(-STEP_CARRY_MOST, STEP_CARRY_MOST)
    val pastAnEnd = (target <= 0 && v < 0f) || (target >= last && v > 0f)
    return if (pastAnEnd) v * STEP_CARRY_AT_END else v
}

/** The spring's damping for a travel of [distance] steps: bouncy over one, firmer over several. */
internal fun stepDamping(distance: Float): Float {
    val beyondOne = (abs(distance) - 1f).coerceIn(0f, 2f) / 2f
    return STEP_DAMPING + (STEP_DAMPING_LONG - STEP_DAMPING) * beyondOne
}

/** The step a position is nearest, which ticks as the blocks pass the middle between two steps. */
internal fun nearestStep(position: Float): Int = position.roundToInt()
