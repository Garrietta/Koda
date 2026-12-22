package com.ivor.ivormusic.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.ui.components.pressSpring

/**
 * The four places at the top of the Listen now layout's Library: Liked,
 * Downloads, Podcasts and History, as one block of connected tiles.
 */
@Composable
internal fun LibraryTiles(
    likedCount: Int,
    downloadCount: Int,
    showCount: Int,
    playCount: Int,
    onLiked: () -> Unit,
    onDownloads: () -> Unit,
    onPodcasts: () -> Unit,
    onHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val big = 28.dp
    val small = 8.dp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LibraryTile(
                Icons.Rounded.Favorite, stringResource(R.string.filter_liked),
                pluralStringResource(R.plurals.n_songs, likedCount, likedCount),
                RoundedCornerShape(big, small, small, small), strong = true, Modifier.weight(1f), onLiked,
            )
            LibraryTile(
                Icons.Rounded.Download, stringResource(R.string.cd_downloads),
                pluralStringResource(R.plurals.n_songs, downloadCount, downloadCount),
                RoundedCornerShape(small, big, small, small), strong = false, Modifier.weight(1f), onDownloads,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LibraryTile(
                Icons.Rounded.Podcasts, stringResource(R.string.filter_podcasts),
                pluralStringResource(R.plurals.listen_n_shows, showCount, showCount),
                RoundedCornerShape(small, small, small, big), strong = false, Modifier.weight(1f), onPodcasts,
            )
            LibraryTile(
                Icons.Rounded.History, stringResource(R.string.listen_history),
                pluralStringResource(R.plurals.n_plays, playCount, playCount),
                RoundedCornerShape(small, small, big, small), strong = false, Modifier.weight(1f), onHistory,
            )
        }
    }
}

@Composable
private fun LibraryTile(
    icon: ImageVector,
    title: String,
    caption: String,
    shape: Shape,
    strong: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val ink = if (strong) scheme.onPrimaryContainer else scheme.onSecondaryContainer
    val press = remember { MutableInteractionSource() }
    Row(
        modifier
            .heightIn(min = 72.dp)
            .pressSpring(press)
            .clip(shape)
            .background(if (strong) scheme.primaryContainer else scheme.secondaryContainer)
            .clickable(
                interactionSource = press,
                indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
