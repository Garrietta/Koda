package com.ivor.ivormusic.data

import org.json.JSONObject
import java.util.Locale

/** Where a show found by search comes from. */
enum class PodcastDirectorySource { APPLE }

/**
 * A show found by searching a podcast directory, ready to follow: Apple's
 * directory answers with the show's own RSS feed, which is what Rondo
 * follows, so a show picked here behaves exactly like a pasted feed.
 */
data class PodcastDirectoryShow(
    val id: String,
    val title: String,
    val author: String,
    val feedUrl: String,
    val artworkUrl: String?,
    val episodeCount: Int,
    val genre: String?,
    val source: PodcastDirectorySource,
)

/**
 * Reads an iTunes Search API answer. Shows without a feed URL (a few
 * Apple-only shows publish none) cannot be followed and are left out, as
 * are duplicates of one feed.
 */
internal fun parseApplePodcastSearch(body: String): List<PodcastDirectoryShow> {
    if (body.isBlank()) return emptyList()
    val results = JSONObject(body).optJSONArray("results") ?: return emptyList()
    val seen = HashSet<String>()
    return buildList {
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val feedUrl = item.optString("feedUrl").trim()
            if (!feedUrl.startsWith("http://") && !feedUrl.startsWith("https://")) continue
            if (!seen.add(feedUrl)) continue
            val title = item.optString("collectionName").ifBlank { item.optString("trackName") }.trim()
            if (title.isEmpty()) continue
            val id = "apple:" + (item.optLong("collectionId", 0L).takeIf { it != 0L }?.toString() ?: feedUrl)
            if (!seen.add(id)) continue
            add(
                PodcastDirectoryShow(
                    id = id,
                    title = title,
                    author = item.optString("artistName").trim(),
                    feedUrl = feedUrl,
                    artworkUrl = item.optString("artworkUrl600").ifBlank { item.optString("artworkUrl100") }.ifBlank { null },
                    episodeCount = item.optInt("trackCount", 0),
                    genre = item.optString("primaryGenreName").ifBlank { null },
                    source = PodcastDirectorySource.APPLE,
                ),
            )
        }
    }
}

/** A feed URL compared loosely: scheme and a trailing slash do not make it a different show. */
internal fun sameFeed(a: String, b: String): Boolean {
    fun key(url: String) = url.trim().substringAfter("://").trimEnd('/').lowercase(Locale.ROOT)
    return key(a) == key(b)
}
