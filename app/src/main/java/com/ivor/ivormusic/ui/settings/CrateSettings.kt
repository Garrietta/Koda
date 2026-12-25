package com.ivor.ivormusic.ui.settings

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.GeminiState

/** What the DJ settings show of the crate: how much is in it and who has been filling it. */
internal data class CrateStatus(
    val songs: Int,
    val fresh: Int,
    val paced: Int,
    val filledAt: Long,
    val curatedAt: Long,
    val hasKey: Boolean,
    val gemini: GeminiState,
    val filling: Boolean,
)

/** The DJ's songs, counted, with a way to top them up without waiting for the night. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CrateSummary(status: CrateStatus, now: Long, onFill: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(stringResource(R.string.crate_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.crate_sub),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Count(status.songs, stringResource(R.string.crate_count_ready), Modifier.weight(1f))
            Count(status.fresh, stringResource(R.string.crate_count_new), Modifier.weight(1f))
            Count(status.paced, stringResource(R.string.crate_count_tempo), Modifier.weight(1f))
        }
        Text(
            geminiWords(status, now),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (status.filling) {
                LoadingIndicator(Modifier.size(40.dp))
                Text(stringResource(R.string.crate_filling), style = MaterialTheme.typography.bodyMedium)
            } else {
                FilledTonalButton(onClick = onFill, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.crate_fill_now)) }
                Text(
                    if (status.filledAt == 0L) stringResource(R.string.crate_not_yet)
                    else stringResource(R.string.crate_updated, ago(status.filledAt, now)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            stringResource(R.string.crate_fill_sub),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Count(count: Int, label: String, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text("$count", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 1)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun geminiWords(status: CrateStatus, now: Long): String = when {
    !status.hasKey -> stringResource(R.string.crate_ai_none)
    status.gemini.restUntil > now -> stringResource(R.string.crate_ai_resting)
    status.curatedAt > 0L -> stringResource(R.string.crate_ai_ok, ago(status.curatedAt, now))
    else -> stringResource(R.string.crate_ai_ready)
}

private fun ago(at: Long, now: Long): String =
    DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()
