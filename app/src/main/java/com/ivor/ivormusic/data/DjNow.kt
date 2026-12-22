package com.ivor.ivormusic.data

/*
 * What the DJ is saying and what it plays next, read out of the queue
 * itself: its spoken lines are items there, each ahead of the song it
 * introduces, with the words as the item's artist (see DjVoiceRepository).
 */

/** A song still to come, with the line the DJ will introduce it with, if any. */
internal data class DjUpcoming(val queueId: String, val song: Song, val line: String?)

/**
 * [song] is what is playing, or what the DJ is introducing. [line] is the
 * line spoken for it, null when it came without one. [upcoming] is what
 * follows, spoken lines folded into their songs.
 */
internal data class DjNow(val song: Song?, val line: String?, val upcoming: List<DjUpcoming>)

internal fun djNow(queue: List<MusicQueueItem>, currentId: String?): DjNow {
    fun spoken(index: Int) = queue.getOrNull(index)?.song?.id?.startsWith(StatsRepository.DJ_INTRO_ID_PREFIX) == true
    fun lineFor(index: Int) = queue.getOrNull(index - 1)?.takeIf { spoken(index - 1) }?.song?.artist?.takeIf { it.isNotBlank() }
    val at = queue.indexOfFirst { it.id == currentId }
    if (at < 0) return DjNow(null, null, emptyList())
    val songAt = (at until queue.size).firstOrNull { !spoken(it) }
        ?: return DjNow(null, queue[at].song.artist.takeIf { it.isNotBlank() }, emptyList())
    return DjNow(
        song = queue[songAt].song,
        line = lineFor(songAt),
        upcoming = (songAt + 1 until queue.size).filterNot(::spoken)
            .map { DjUpcoming(queue[it].id, queue[it].song, lineFor(it)) },
    )
}

/** The songs a set is built from: the latest plays, newest first, each once, without podcasts. */
internal fun djRecentPool(history: List<PlayHistoryEntry>, limit: Int = 30): List<Song> {
    val seen = HashSet<String>()
    return history.asSequence()
        .filter { it.source != SongSource.PODCAST && seen.add(it.songId) }
        .take(limit)
        .map {
            Song.fromYouTube(
                videoId = it.songId,
                title = it.title,
                artist = it.artist,
                album = it.album,
                duration = it.duration,
                thumbnailUrl = it.thumbnailUrl,
            )
        }
        .toList()
}
