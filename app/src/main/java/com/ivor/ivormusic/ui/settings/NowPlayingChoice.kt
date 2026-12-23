package com.ivor.ivormusic.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.NowPlayingShape

/**
 * How the Refrain layout shows the song: a circle in the middle of the tabs,
 * or a bar above them. On the Home page beside the layouts and on the mini
 * player's page, since either is where somebody would look for it.
 *
 * With Material's own bar ([standardBar]) there is no circle to choose, so the
 * row says what happens instead of offering a choice that changes nothing.
 */
@Composable
internal fun NowPlayingShapeChoice(chosen: NowPlayingShape, standardBar: Boolean, onChoose: (NowPlayingShape) -> Unit) {
    Column {
        SettingsChoiceHeader(
            icon = Icons.Rounded.PlayCircle,
            title = stringResource(R.string.refrain_now),
            subtitle = stringResource(
                when {
                    standardBar -> R.string.refrain_now_standard
                    chosen == NowPlayingShape.CIRCLE -> R.string.refrain_now_circle_sub
                    else -> R.string.refrain_now_bar_sub
                }
            ),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = if (standardBar) 14.dp else 2.dp),
        )
        if (!standardBar) {
            PreviewToggleCards(
                leftLabel = stringResource(R.string.refrain_now_circle),
                rightLabel = stringResource(R.string.refrain_now_bar),
                rightSelected = chosen == NowPlayingShape.BAR,
                onSelect = { bar -> onChoose(if (bar) NowPlayingShape.BAR else NowPlayingShape.CIRCLE) },
                leftPreview = { CirclePreview() },
                rightPreview = { BarPreview() },
                // The foot of the screen is all that differs.
                aspect = 1.2f,
            )
        }
    }
}

@Composable
private fun CirclePreview() {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        NavPreviewContent()
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).fillMaxWidth(0.88f), contentAlignment = Alignment.Center) {
            Row(
                Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(10.dp)).background(scheme.primaryContainer).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(2) { side ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        repeat(2) { Tab(open = side == 0 && it == 0, scheme.onPrimaryContainer, width = 6) }
                    }
                }
            }
            // The ring of the page's color round the circle.
            Box(Modifier.size(32.dp).clip(CircleShape).background(scheme.surfaceContainerLowest), contentAlignment = Alignment.Center) {
                PlayMark(26, scheme.primary, scheme.onPrimary)
            }
        }
    }
}

@Composable
private fun BarPreview() {
    val scheme = MaterialTheme.colorScheme
    val ink = scheme.onPrimaryContainer
    Box(Modifier.fillMaxSize()) {
        NavPreviewContent()
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
                .fillMaxWidth(0.88f)
                .clip(RoundedCornerShape(16.dp))
                .background(scheme.primaryContainer)
                .padding(horizontal = 7.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(scheme.primary))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PreviewLine(0.75f, ink)
                    PreviewLine(0.45f, ink.copy(alpha = 0.5f))
                }
                PlayMark(18, ink, scheme.primaryContainer)
            }
            Row(Modifier.fillMaxWidth().height(10.dp).padding(end = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                repeat(4) { Tab(open = it == 0, ink, width = 26) }
            }
        }
    }
}

/** A tab as a dot. The open one is full, and [width] wide. */
@Composable
private fun Tab(open: Boolean, ink: Color, width: Int) {
    Box(
        Modifier
            .size(width = if (open) width.dp else 5.dp, height = if (!open) 5.dp else if (width > 10) 10.dp else 6.dp)
            .clip(CircleShape)
            .background(if (open) ink else ink.copy(alpha = 0.5f)),
    )
}

@Composable
private fun PlayMark(size: Int, ground: Color, ink: Color) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(ground), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = ink, modifier = Modifier.size((size * 0.66f).dp))
    }
}
