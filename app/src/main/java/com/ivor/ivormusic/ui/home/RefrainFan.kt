package com.ivor.ivormusic.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.ui.theme.Refrain
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Hold the circle, slide to one of five things to do with the song, let go.
 * One movement of the thumb, from any page, in place of opening the player,
 * finding a button and closing it again. Letting go short of them does nothing.
 */

/** What can be done to the song from the circle, from one end of the fan to the other. */
internal enum class RefrainPetal(val icon: ImageVector, val label: Int) {
    LIKE(Icons.Rounded.Favorite, R.string.refrain_like),
    MORE(Icons.Rounded.Radio, R.string.listen_dj_more),
    NEXT(Icons.AutoMirrored.Rounded.QueueMusic, R.string.refrain_queue),
    NEW(Icons.Rounded.AutoAwesome, R.string.refrain_new),
    OPTIONS(Icons.Rounded.MoreHoriz, R.string.refrain_options),
}

/** Between one petal and the next, in degrees, and where the first stands: above a lying bar, beside a standing one. */
private const val PETAL_STEP = 36f
private const val FIRST_LYING = -162f
private const val FIRST_STANDING = -72f

/** From the circle's middle to a petal's, and how far the thumb goes before it has chosen. */
private val REACH = 128.dp
private val CHOOSES_AFTER = 40.dp
private val PETAL = 60.dp

/** How long the circle is held before the fan opens. A little under a long press, which this is not waiting to be. */
private const val HOLD_MILLIS = 320L

/** Where a petal stands, as an angle in degrees clockwise from the end edge. */
internal fun petalAngle(index: Int, standing: Boolean): Float = (if (standing) FIRST_STANDING else FIRST_LYING) + PETAL_STEP * index

/**
 * The petal under a thumb that has moved by ([dx], [dy]) from where it was put
 * down, or null short of [chooses] or away from all of them. The whole slice
 * of the circle belongs to its petal, so the thumb never has to reach it.
 */
internal fun petalAt(dx: Float, dy: Float, chooses: Float, standing: Boolean): RefrainPetal? {
    if (hypot(dx, dy) < chooses) return null
    var from = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() - petalAngle(0, standing)
    // Just under the start edge the angle wraps round to the other side.
    if (from > 360f - PETAL_STEP) from -= 360f
    return RefrainPetal.entries.getOrNull((from / PETAL_STEP).roundToInt().takeIf { from >= -PETAL_STEP / 2 } ?: -1)
}

@Stable
internal class RefrainFanState {
    var open by mutableStateOf(false)
        private set
    var chosen by mutableStateOf<RefrainPetal?>(null)
        private set

    fun start() {
        chosen = null
        open = true
    }

    /** True when the thumb has come onto another petal. */
    fun move(to: RefrainPetal?): Boolean {
        val changed = to != chosen
        chosen = to
        return changed && to != null
    }

    /** Closes the fan and gives what was chosen; nothing when the touch was taken away rather than lifted. */
    fun end(lifted: Boolean): RefrainPetal? {
        open = false
        return chosen.takeIf { lifted }
    }
}

/**
 * Reports a press held still, and then everything the finger does until it
 * lifts. Heard before the circle's own taps and swipes and kept from them once
 * the hold has begun, so a held circle never also pauses the song.
 */
internal fun Modifier.refrainHold(
    enabled: Boolean,
    onStart: () -> Unit,
    onMove: (Offset) -> Unit,
    onEnd: (lifted: Boolean) -> Unit,
): Modifier = if (!enabled) this else composed {
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val gaveUp = withTimeoutOrNull(HOLD_MILLIS) {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                true
            }
            if (gaveUp != null) return@awaitEachGesture
            android.util.Log.w("PROBE", "hold began")
            start()
            var lifted = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    event.changes.forEach { it.consume() }
                    if (!change.pressed) {
                        lifted = true
                        break
                    }
                    move(change.position - down.position)
                }
            } finally {
                end(lifted)
            }
        }
    }
}

/** The petal under a thumb moved by [by], on this screen. */
internal fun RefrainFanState.petalFor(by: Offset, standing: Boolean, density: Float, rtl: Boolean): RefrainPetal? =
    petalAt(if (standing && rtl) -by.x else by.x, by.y, CHOOSES_AFTER.value * density, standing)

/**
 * The fan over the page, opening from the circle's middle, which stands
 * [centerX] from the start edge and [centerY] up from the bottom.
 */
@Composable
internal fun BoxScope.RefrainFan(state: RefrainFanState, standing: Boolean, centerX: Dp, centerY: Dp) {
    val shown = animateFloatAsState(if (state.open) 1f else 0f, Refrain.Motion.click(), label = "fan")
    val visible by remember { androidx.compose.runtime.derivedStateOf { shown.value > 0.01f } }
    if (!visible) return
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // What the fan does is reachable in the player too; a screen reader is not asked to hold and slide.
    Box(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }.background(scheme.scrim.copy(alpha = 0.72f)))
        RefrainPetal.entries.forEachIndexed { index, petal ->
            val hot = state.chosen == petal
            val scale by animateFloatAsState(if (hot) 1.2f else 1f, Refrain.Motion.click(), label = "petal")
            val container by animateColorAsState(if (hot) scheme.primary else scheme.primaryContainer, label = "petalContainer")
            val content by animateColorAsState(if (hot) scheme.onPrimary else scheme.onPrimaryContainer, label = "petalContent")
            val angle = Math.toRadians(petalAngle(index, standing).toDouble())
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset {
                        with(density) {
                            val reach = REACH.toPx() * shown.value
                            IntOffset(
                                (centerX.toPx() - PETAL.toPx() / 2 + reach * cos(angle)).roundToInt(),
                                (-(centerY.toPx() - PETAL.toPx() / 2) + reach * sin(angle)).roundToInt(),
                            )
                        }
                    }
                    .size(PETAL)
                    .graphicsLayer {
                        val at = shown.value.coerceIn(0f, 1f)
                        alpha = at
                        scaleX = scale * (0.4f + 0.6f * at)
                        scaleY = scaleX
                    }
                    .clip(RoundedCornerShape(22.dp))
                    .background(container),
                contentAlignment = Alignment.Center,
            ) {
                Icon(petal.icon, contentDescription = null, tint = content, modifier = Modifier.size(26.dp))
            }
        }
        val words = state.chosen?.label ?: R.string.refrain_slide
        Text(
            stringResource(words),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            // On the scrim, which is dark in both themes.
            color = scheme.inverseOnSurface.takeIf { scheme.background.luminanceIsHigh() } ?: scheme.onSurface,
            modifier = if (standing) {
                Modifier.align(Alignment.BottomStart).offset {
                    with(density) { IntOffset(((centerX + REACH + PETAL).toPx()).roundToInt(), -(centerY - 14.dp).toPx().roundToInt()) }
                }
            } else {
                Modifier.align(Alignment.BottomCenter).offset { with(density) { IntOffset(0, -(centerY + REACH + PETAL).toPx().roundToInt()) } }
            }.graphicsLayer { alpha = shown.value.coerceIn(0f, 1f); if (rtl) translationX = 0f },
        )
    }
}

private fun androidx.compose.ui.graphics.Color.luminanceIsHigh(): Boolean = red * 0.299f + green * 0.587f + blue * 0.114f > 0.5f
