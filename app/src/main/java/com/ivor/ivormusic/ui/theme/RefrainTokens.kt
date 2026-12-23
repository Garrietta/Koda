package com.ivor.ivormusic.ui.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * The Refrain layout's measures, in one place. The prototype in
 * `design/refrain` uses the same names and numbers.
 *
 * A rondo is music whose theme keeps coming back. The theme here is the song
 * playing: it stands in the middle of the bar on every screen, and everywhere
 * else is a trip away from it and back.
 *
 * **Three shapes, each with one meaning.** The circle is the song playing now
 * and nothing else. A soft square is something you could play next. A pill is
 * something that acts, and its ends square off while it is on or working.
 */
object Refrain {
    /** The only gaps there are. Page edges are [page]. */
    object Space {
        val hair = 4.dp
        val small = 8.dp
        val medium = 12.dp
        val page = 20.dp
        val large = 32.dp
    }

    object Shape {
        /** The song playing now. */
        val now = CircleShape

        /** What could play next: on its own, in a row, and the block that holds the page's first one. */
        val cover = RoundedCornerShape(26.dp)
        val row = RoundedCornerShape(18.dp)
        val card = RoundedCornerShape(30.dp)

        /** What acts, at rest and while it is on or working. Animate between the two radii. */
        val pillRest = 24.dp
        val pillOn = 16.dp
    }

    /**
     * Three springs. [click] answers a touch, [glide] crosses the screen and
     * [bloom] grows out of the song, with no give at the end because the thing
     * it lands on is the edge of the window.
     */
    object Motion {
        fun <T> click(): SpringSpec<T> = spring(dampingRatio = 0.82f, stiffness = 900f)
        fun <T> glide(): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = 380f)
        fun <T> bloom(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 220f)
    }
}
