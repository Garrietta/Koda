package com.ivor.ivormusic.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.DjBalance
import com.ivor.ivormusic.data.DjPastSet
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.DjTalk
import com.ivor.ivormusic.data.DjVoiceRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.djNow
import com.ivor.ivormusic.data.djRecentPool
import com.ivor.ivormusic.ui.components.pressSpring
import com.ivor.ivormusic.ui.player.PlayerViewModel
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * The Listen now layout's DJ tab. While the DJ plays, the page is what it
 * is saying, four ways to steer it from here, and what comes next with the
 * line each song will be introduced by. Before that it is today's set,
 * ready to start. Either way it can be asked for anything in words, told how
 * far to stray and how much to talk, and sent back to a set it made before.
 */

/** How many songs ahead the page lists. */
private const val UPCOMING_ROWS = 6

/** Today's set shows this many of its songs before it is started. */
private const val PREVIEW_ROWS = 5

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ListenDjTab(
    viewModel: HomeViewModel,
    playerViewModel: PlayerViewModel,
    onOpenSettings: () -> Unit,
    contentPadding: PaddingValues,
    listState: LazyListState,
) {
    val context = LocalContext.current
    val repository = remember { AiDjRepository(context.applicationContext) }
    val voice = remember { DjVoiceRepository(context.applicationContext) }
    val hasKey by repository.hasApiKey.collectAsState()
    if (!hasKey) {
        com.ivor.ivormusic.ui.library.AiDjNeedsKey(
            onOpenSettings = onOpenSettings,
            modifier = Modifier.fillMaxSize().padding(contentPadding).padding(24.dp),
        )
        return
    }
    val liked by viewModel.likedSongs.collectAsState()
    val history by viewModel.playHistory.collectAsState()
    val recent = remember(history) { djRecentPool(history) }
    val today by repository.cachedMix.collectAsState()
    val balance by repository.balance.collectAsState()
    val talk by repository.talk.collectAsState()

    val djPlaying by playerViewModel.isDjMixPlaying.collectAsState()
    val isPlaying by playerViewModel.isPlaying.collectAsState()
    val queue by playerViewModel.currentQueue.collectAsState()
    val currentId by playerViewModel.currentQueueItemId.collectAsState()
    val work by playerViewModel.djWork.collectAsState()
    val error by playerViewModel.djError.collectAsState()
    val now = remember(queue, currentId) { djNow(queue, currentId) }
    val scope = rememberCoroutineScope()

    // Sets are made elsewhere too (overnight, or by the player while this
    // page was closed), so both lists are read again whenever a build ends.
    var past by remember { mutableStateOf<List<DjPastSet>>(emptyList()) }
    LaunchedEffect(work == null) {
        withContext(Dispatchers.IO) { repository.reloadCachedMix() }
        past = repository.pastSets()
    }
    // Voice today's set while the page is open, so Play starts at once.
    LaunchedEffect(today) {
        val mix = today ?: return@LaunchedEffect
        if (repository.isDjVoiceOn()) voice.warmupMix(mix) {}
    }

    fun play(mix: AiDjMix) {
        playerViewModel.dismissDjError()
        scope.launch {
            val spoken = repository.isDjVoiceOn()
            val songs = if (spoken) voice.buildQueueWithIntros(mix, synthesizeMissing = false) else mix.tracks.map { it.song }
            if (songs.isEmpty()) return@launch
            playerViewModel.playDjMix(songs)
            playerViewModel.startDjInfiniteSession(mix.title, mix.tracks.map { it.song }, recent, liked, spoken)
        }
    }

    ListenDjPage(
        playing = djPlaying,
        isPlaying = isPlaying,
        now = now,
        today = today,
        work = work,
        error = error,
        balance = balance,
        talk = talk,
        past = past,
        onSteer = { playerViewModel.steerDj(it, recent, liked) },
        onAsk = { playerViewModel.askDj(it, recent, liked) },
        onPlay = ::play,
        onNewSet = { playerViewModel.rebuildTodaysSet(recent, liked) },
        onUpcoming = { playerViewModel.skipToQueueItem(it) },
        onPreview = { mix, song -> playerViewModel.playQueue(mix.tracks.map { it.song }, song) },
        onBalance = repository::setBalance,
        onTalk = repository::setTalk,
        onOpenSettings = onOpenSettings,
        contentPadding = contentPadding,
        listState = listState,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ListenDjPage(
    playing: Boolean,
    isPlaying: Boolean,
    now: com.ivor.ivormusic.data.DjNow,
    today: AiDjMix?,
    work: PlayerViewModel.DjWork?,
    error: String?,
    balance: DjBalance,
    talk: DjTalk,
    past: List<DjPastSet>,
    onSteer: (DjSteer) -> Unit,
    onAsk: (String) -> Unit,
    onPlay: (AiDjMix) -> Unit,
    onNewSet: () -> Unit,
    onUpcoming: (String) -> Unit,
    onPreview: (AiDjMix, Song) -> Unit,
    onBalance: (DjBalance) -> Unit,
    onTalk: (DjTalk) -> Unit,
    onOpenSettings: () -> Unit,
    contentPadding: PaddingValues,
    listState: LazyListState,
) {
    val scheme = MaterialTheme.colorScheme
    val building = work != null
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(scheme.background),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
    ) {
        item(key = "dj-top") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(48.dp), contentAlignment = Alignment.CenterStart) {
                    if (building) LoadingIndicator(Modifier.size(48.dp)) else VoiceMeter(moving = playing && isPlaying)
                }
                FilledTonalIconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Tune, contentDescription = stringResource(R.string.listen_dj_settings))
                }
            }
        }
        item(key = "dj-says") {
            AnimatedContent(
                targetState = djCaption(playing, now, today, work, error),
                transitionSpec = { fadeIn(tween(300, delayMillis = 80)) togetherWith fadeOut(tween(160)) },
                label = "djSays",
            ) { words ->
                Text(
                    words,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onBackground,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
            // Why, under the plain words, in whatever terms it came back in.
            if (error != null && !building) {
                Text(
                    error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
                )
            }
        }
        if (playing) {
            item(key = "dj-steer") { SteerButtons(work?.steer, enabled = !building, onSteer = onSteer) }
        } else {
            item(key = "dj-start") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (today != null) {
                        Button(onClick = { onPlay(today) }, modifier = Modifier.weight(1f).height(60.dp)) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.cd_play), style = MaterialTheme.typography.titleMedium)
                        }
                        FilledTonalButton(onClick = onNewSet, enabled = !building, modifier = Modifier.weight(1f).height(60.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.listen_dj_new_set), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        }
                    } else {
                        Button(onClick = onNewSet, enabled = !building, modifier = Modifier.weight(1f).height(60.dp)) {
                            Text(stringResource(R.string.listen_dj_first_set), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
        item(key = "dj-ask") { AskField(enabled = !building, onAsk = onAsk) }

        if (playing) {
            val next = now.upcoming.take(UPCOMING_ROWS)
            if (next.isNotEmpty()) {
                item(key = "dj-next-header") { SpotlightSectionHeader(title = stringResource(R.string.listen_dj_coming_up)) }
                itemsIndexed(next, key = { _, item -> "dj-next-${item.queueId}" }) { index, item ->
                    DjSongRow(item.song, item.line, index, next.size) { onUpcoming(item.queueId) }
                }
            }
        } else if (today != null) {
            val tracks = today.tracks.take(PREVIEW_ROWS)
            item(key = "dj-today-header") {
                SpotlightSectionHeader(
                    title = stringResource(R.string.listen_dj_in_set),
                    subtitle = pluralStringResource(R.plurals.n_songs, today.tracks.size, today.tracks.size),
                )
            }
            itemsIndexed(tracks, key = { index, _ -> "dj-today-$index" }) { index, track ->
                DjSongRow(track.song, track.djLine, index, tracks.size) { onPreview(today, track.song) }
            }
        }

        item(key = "dj-how-header") {
            SpotlightSectionHeader(title = stringResource(R.string.listen_dj_how), subtitle = stringResource(R.string.listen_dj_how_sub))
        }
        item(key = "dj-how") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.listen_dj_balance), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp))
                ConnectedTabs(
                    labels = listOf(
                        stringResource(R.string.listen_dj_balance_familiar),
                        stringResource(R.string.listen_dj_balance_balanced),
                        stringResource(R.string.listen_dj_balance_new),
                    ),
                    selected = DjBalance.entries.indexOf(balance),
                    onSelect = { onBalance(DjBalance.entries[it]) },
                )
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.listen_dj_talk), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp))
                ConnectedTabs(
                    labels = listOf(
                        stringResource(R.string.listen_dj_talk_never),
                        stringResource(R.string.listen_dj_talk_less),
                        stringResource(R.string.listen_dj_talk_normal),
                        stringResource(R.string.listen_dj_talk_more),
                    ),
                    selected = DjTalk.entries.indexOf(talk),
                    onSelect = { onTalk(DjTalk.entries[it]) },
                )
            }
        }

        // Today's set again once something else has taken over from it.
        val sets = if (playing && today != null) listOf(DjPastSet(today.title, 0L, today.tracks)) + past else past
        if (sets.isNotEmpty()) {
            item(key = "dj-past-header") { SpotlightSectionHeader(title = stringResource(R.string.listen_dj_past)) }
            itemsIndexed(sets, key = { index, set -> "dj-past-$index-${set.madeAt}" }) { index, set ->
                PastSetRow(set, index, sets.size) { onPlay(set.mix) }
            }
        }
    }
}

/** The page's large words: what the DJ is doing, or saying. */
@Composable
private fun djCaption(
    playing: Boolean,
    now: com.ivor.ivormusic.data.DjNow,
    today: AiDjMix?,
    work: PlayerViewModel.DjWork?,
    error: String?,
): String = when {
    work?.request != null -> stringResource(R.string.listen_dj_working_request, work.request)
    work?.steer == DjSteer.MORE_LIKE_THIS -> stringResource(R.string.listen_dj_working_more)
    work?.steer == DjSteer.SURPRISE -> stringResource(R.string.listen_dj_working_surprise)
    work?.steer == DjSteer.SLOWER -> stringResource(R.string.listen_dj_working_slower)
    work?.steer == DjSteer.FASTER -> stringResource(R.string.listen_dj_working_faster)
    work != null -> stringResource(R.string.listen_dj_working)
    error != null -> stringResource(R.string.listen_dj_error)
    playing && now.line != null -> now.line
    playing && now.song != null -> {
        val next = now.upcoming.firstOrNull()?.song
        if (next == null) stringResource(R.string.listen_dj_this_is, now.song.title, now.song.artist)
        else stringResource(R.string.listen_dj_this_is_next, now.song.title, now.song.artist, next.artist)
    }
    today != null -> stringResource(R.string.listen_dj_ready, today.title)
    else -> stringResource(R.string.listen_dj_no_set)
}

/** The DJ's voice as a row of bars, moving while it plays and at rest while it does not. */
@Composable
private fun VoiceMeter(moving: Boolean) {
    val color = MaterialTheme.colorScheme.primary
    val turn = rememberInfiniteTransition(label = "djMeter")
    val phase = turn.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "djPhase")
    val height by animateFloatAsState(if (moving) 1f else 0.35f, label = "djMeterHeight")
    Canvas(Modifier.width(148.dp).height(36.dp)) {
        val bars = 18
        val step = size.width / bars
        val thick = step * 0.58f
        // Read only while it moves, so a paused page draws nothing new.
        val at = if (moving) phase.value else 0f
        for (index in 0 until bars) {
            // Two waves of different lengths, so no bar repeats its neighbour.
            val wave = 0.5f + 0.3f * sin(at + index * 0.9f) + 0.2f * sin(2 * at + index * 1.7f)
            val tall = (size.height * (0.18f + 0.82f * wave.coerceIn(0f, 1f)) * height).coerceAtLeast(thick)
            drawRoundRect(
                color,
                topLeft = Offset(index * step, (size.height - tall) / 2f),
                size = Size(thick, tall),
                cornerRadius = CornerRadius(thick / 2f),
            )
        }
    }
}

/** Four ways on from here, as one block of connected buttons. */
@Composable
private fun SteerButtons(building: DjSteer?, enabled: Boolean, onSteer: (DjSteer) -> Unit) {
    val big = 26.dp
    val small = 8.dp
    val cells = listOf(
        Triple(DjSteer.MORE_LIKE_THIS, R.string.listen_dj_more, RoundedCornerShape(big, small, small, small)),
        Triple(DjSteer.SURPRISE, R.string.listen_dj_surprise, RoundedCornerShape(small, big, small, small)),
        Triple(DjSteer.SLOWER, R.string.listen_dj_slower, RoundedCornerShape(small, small, small, big)),
        Triple(DjSteer.FASTER, R.string.listen_dj_faster, RoundedCornerShape(small, small, big, small)),
    )
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        cells.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { (steer, label, shape) ->
                    SteerButton(
                        stringResource(label), shape,
                        strong = building == steer || (building == null && steer == DjSteer.SURPRISE),
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                    ) { onSteer(steer) }
                }
            }
        }
    }
}

@Composable
private fun SteerButton(label: String, shape: Shape, strong: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val press = remember { MutableInteractionSource() }
    val haptics = com.ivor.ivormusic.util.rememberKodaHaptics()
    Box(
        modifier
            .heightIn(min = 60.dp)
            .pressSpring(press)
            .clip(shape)
            .background(if (strong) scheme.primaryContainer else scheme.secondaryContainer)
            .clickable(
                interactionSource = press,
                indication = androidx.compose.foundation.LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
            ) {
                haptics.confirm()
                onClick()
            }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (strong) scheme.onPrimaryContainer else scheme.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Ask the DJ for anything, in words. */
@Composable
private fun AskField(enabled: Boolean, onAsk: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf("") }
    fun send() {
        if (!enabled || text.isBlank()) return
        onAsk(text)
        text = ""
        focusManager.clearFocus()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(30.dp))
            .background(scheme.surfaceContainer)
            .padding(start = 20.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) {
                Text(
                    stringResource(R.string.listen_dj_ask_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        FilledIconButton(onClick = ::send, enabled = enabled && text.isNotBlank(), shape = CircleShape, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.listen_dj_ask_send), modifier = Modifier.size(22.dp))
        }
    }
}

/** A song of the DJ's, with the line it will be introduced by in place of nothing. */
@Composable
private fun DjSongRow(song: Song, line: String?, index: Int, count: Int, onClick: () -> Unit) {
    ListRow(
        index, count, song.title,
        subtitle = if (line == null) song.artist else "${song.artist}. $line",
        subtitleLines = 2,
        onClick = onClick,
        leading = {
            com.ivor.ivormusic.ui.components.SongArtwork(
                song,
                contentDescription = null,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
        },
    )
}

@Composable
private fun PastSetRow(set: DjPastSet, index: Int, count: Int, onClick: () -> Unit) {
    val songs = pluralStringResource(R.plurals.n_songs, set.tracks.size, set.tracks.size)
    val made = if (set.madeAt <= 0L) {
        stringResource(R.string.sc_today)
    } else {
        remember(set.madeAt) {
            android.text.format.DateUtils.getRelativeTimeSpanString(
                set.madeAt, System.currentTimeMillis(), android.text.format.DateUtils.DAY_IN_MILLIS
            ).toString()
        }
    }
    val cover = set.tracks.firstOrNull()?.song
    ListRow(
        index, count, set.title, "$songs · $made",
        onClick = onClick,
        leading = {
            com.ivor.ivormusic.ui.components.VideoThumbnail(
                thumbnailUrl = cover?.let { it.albumArtUri?.toString() ?: it.thumbnailUrl },
                contentDescription = null,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.Crop,
                showProgress = false,
                emptyIcon = Icons.AutoMirrored.Rounded.QueueMusic,
                placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
        },
        trailing = {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp).size(24.dp),
            )
        },
    )
}
