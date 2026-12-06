package com.ivor.ivormusic.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Searches Apple Podcasts through Apple's public iTunes Search API
 * (`itunes.apple.com/search?media=podcast&entity=podcast`), which needs no
 * key or sign-in. Documented by Apple; the fields read here are the
 * documented ones (collectionId, collectionName, artistName, feedUrl,
 * artworkUrl600/100, trackCount, primaryGenreName).
 */
object ApplePodcastSearch {
    private const val ENDPOINT = "https://itunes.apple.com/search"
    private const val LIMIT = 30

    // Transport only, shared so repeated searches reuse a connection.
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** Shows matching [term] in the storefront of [country] (the device's region by default). */
    suspend fun search(term: String, country: String = storefront()): List<PodcastDirectoryShow> {
        val query = term.trim()
        if (query.isEmpty()) return emptyList()
        val url = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("media", "podcast")
            .addQueryParameter("entity", "podcast")
            .addQueryParameter("term", query)
            .addQueryParameter("country", country)
            .addQueryParameter("limit", LIMIT.toString())
            .build()
        return withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) error("Apple Podcasts search failed: HTTP ${response.code}")
                parseApplePodcastSearch(response.body?.string().orEmpty())
            }
        }
    }

    /** A two-letter storefront for the device's region; Apple's US store when the region is unknown. */
    private fun storefront(): String =
        Locale.getDefault().country.takeIf { it.length == 2 }?.lowercase(Locale.ROOT) ?: "us"
}
