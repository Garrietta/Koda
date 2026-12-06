package com.ivor.ivormusic.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastDirectoryTest {

    // Shaped like Apple's documented search answer, reduced to two shows,
    // one Apple-only show with no feed, and a repeat of the first feed.
    private val answer = """
        {"resultCount":4,"results":[
          {"wrapperType":"track","kind":"podcast","collectionId":1200361736,"trackId":1200361736,
           "artistName":"The New York Times","collectionName":"The Daily","trackName":"The Daily",
           "feedUrl":"https://feeds.simplecast.com/Sl5CSM3S",
           "artworkUrl100":"https://example.com/100x100bb.jpg","artworkUrl600":"https://example.com/600x600bb.jpg",
           "trackCount":2600,"primaryGenreName":"Daily News"},
          {"wrapperType":"track","kind":"podcast","collectionId":42,"artistName":"Someone",
           "collectionName":"Apple only","trackCount":3},
          {"wrapperType":"track","kind":"podcast","collectionId":7,"artistName":"",
           "trackName":"Only a track name","feedUrl":"http://example.org/feed.xml",
           "artworkUrl100":"https://example.com/small.jpg"},
          {"wrapperType":"track","kind":"podcast","collectionId":1200361736,
           "collectionName":"The Daily","feedUrl":"https://feeds.simplecast.com/Sl5CSM3S"}
        ]}
    """.trimIndent()

    @Test
    fun readsShowsWithTheirFeeds() {
        val shows = parseApplePodcastSearch(answer)
        assertEquals(2, shows.size)
        val daily = shows[0]
        assertEquals("apple:1200361736", daily.id)
        assertEquals("The Daily", daily.title)
        assertEquals("The New York Times", daily.author)
        assertEquals("https://feeds.simplecast.com/Sl5CSM3S", daily.feedUrl)
        assertEquals("https://example.com/600x600bb.jpg", daily.artworkUrl)
        assertEquals(2600, daily.episodeCount)
        assertEquals("Daily News", daily.genre)
    }

    @Test
    fun fallsBackToTrackNameAndSmallArtworkAndLeavesBlanksBlank() {
        val show = parseApplePodcastSearch(answer)[1]
        assertEquals("Only a track name", show.title)
        assertEquals("", show.author)
        assertEquals("https://example.com/small.jpg", show.artworkUrl)
        assertEquals(0, show.episodeCount)
        assertNull(show.genre)
    }

    @Test
    fun anEmptyOrOddAnswerIsNoShows() {
        assertTrue(parseApplePodcastSearch("").isEmpty())
        assertTrue(parseApplePodcastSearch("{}").isEmpty())
        assertTrue(parseApplePodcastSearch("""{"results":[]}""").isEmpty())
    }

    @Test
    fun feedsCompareLoosely() {
        assertTrue(sameFeed("https://example.org/feed/", "http://Example.org/feed"))
        assertFalse(sameFeed("https://example.org/feed", "https://example.org/other"))
    }
}
