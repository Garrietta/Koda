package com.ivor.ivormusic.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Pressed in: quick and firm, so the touch is answered at once. */
private val PRESS_IN = spring<Float>(dampingRatio = 1f, stiffness = 1500f)

/** Let go: back out with a little bounce past full size, Material 3 Expressive's way. */
private val PRESS_OUT = spring<Float>(dampingRatio = 0.42f, stiffness = 650f)

/**
 * Shrinks what it is on to [pressedScale] while [interactionSource] reports
 * a press, and springs it back with a small bounce when the press ends. A
 * tap too quick for the shrink to show still dips before it springs back,
 * so every tap is felt; a press cancelled by a drag (a swipe that started on
 * it) only springs back.
 *
 * Pass the same source to the clickable that reports the presses. The
 * scale is drawn, not laid out, so nothing around it moves, and anything
 * measuring its bounds (a page growing out of a tile) sees its true size.
 */
fun Modifier.pressSpring(interactionSource: InteractionSource, pressedScale: Float = 0.97f): Modifier =
    this then PressSpringElement(interactionSource, pressedScale)

private data class PressSpringElement(
    val interactionSource: InteractionSource,
    val pressedScale: Float,
) : ModifierNodeElement<PressSpringNode>() {
    override fun create() = PressSpringNode(interactionSource, pressedScale)

    override fun update(node: PressSpringNode) {
        node.pressedScale = pressedScale
        if (node.interactionSource != interactionSource) {
            node.interactionSource = interactionSource
            node.listen()
        }
    }
}

private class PressSpringNode(
    var interactionSource: InteractionSource,
    var pressedScale: Float,
) : Modifier.Node(), LayoutModifierNode {
    private val scale = Animatable(1f)
    private var listening: Job? = null

    override fun onAttach() {
        // Detached part way through a press: it comes back at full size.
        if (scale.value != 1f) coroutineScope.launch { scale.snapTo(1f) }
        listen()
    }

    override fun onDetach() {
        listening = null
    }

    fun listen() {
        if (!isAttached) return
        listening?.cancel()
        listening = coroutineScope.launch {
            val presses = mutableListOf<PressInteraction.Press>()
            interactionSource.interactions.collect { interaction ->
                val tapped = when (interaction) {
                    is PressInteraction.Press -> {
                        presses += interaction
                        false
                    }
                    is PressInteraction.Release -> {
                        presses -= interaction.press
                        true
                    }
                    is PressInteraction.Cancel -> {
                        presses -= interaction.press
                        false
                    }
                    else -> return@collect
                }
                val down = presses.isNotEmpty()
                launch {
                    if (down) {
                        scale.animateTo(pressedScale, PRESS_IN)
                    } else {
                        // A tap lifted before the shrink showed dips first.
                        if (tapped && scale.value > 1f - (1f - pressedScale) / 2f) scale.animateTo(pressedScale, PRESS_IN)
                        scale.animateTo(1f, PRESS_OUT)
                    }
                }
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scale.value
                scaleX = s
                scaleY = s
            }
        }
    }
}
