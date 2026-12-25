package com.ivor.ivormusic.data.crate

import android.content.Context
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.AiDjTrack
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.LikedSongsRepository
import com.ivor.ivormusic.data.ProfileManager
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.data.geminiRestMs
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The DJ with no key, no AI and no network: a phone in a test has none of the
 * three, so whatever these get, a listener gets with Gemini down.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CrateStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val store get() = CrateStore(context)

    private fun song(id: String, artist: String = "Artist $id") = Song.fromYouTube(id, "Song $id", artist, "", 200_000L, null)

    @Before fun forget() = CrateStore.reloadForActiveProfile()

    /** Songs with tempos, half of them new, all "on the phone" so that being offline does not rule them out. */
    private fun songs(count: Int) = (0 until count).map { n ->
        CrateSong(
            song("s$n", "Artist ${n % 20}").copy(source = com.ivor.ivormusic.data.SongSource.LOCAL),
            if (n % 2 == 0) CrateSource.KNOWN else CrateSource.AI, love = if (n % 2 == 0) 0.5f else 0f, lastPlayedAt = if (n % 2 == 0) 1L else 0L,
            toldBpm = 62f + n * 116f / count, toldEnergy = n / count.toFloat(), toldFit = 0.7f,
        )
    }

    @Test fun `what is put in is there for every other part of the app, and after a restart`() = runBlocking {
        store.update(writeNow = true) { it.copy(songs = songs(40), turns = mapOf("SLOWER" to listOf("Easy."))) }
        assertEquals(40, CrateStore(context).current().songs.size)
        CrateStore.reloadForActiveProfile()
        assertNull("nothing is held until it is read again", store.ready())
        val again = store.current()
        assertEquals(40, again.songs.size)
        assertEquals(listOf("Easy."), again.crate.turns["SLOWER"])
        assertEquals(songs(40).first(), again.crate.songs.first { it.id == "s0" })
    }

    @Test fun `a small change is written a moment later, and before a backup reads the file`() = runBlocking {
        store.update { it.copy(songs = songs(12)) }
        CrateStore.writePending()
        assertTrue(CrateStore.fileFor(context, ProfileManager.requireActiveProfileId(context)).readText().contains("s11"))
    }

    @Test fun `a restored list is not written over by the one held`() = runBlocking {
        val file = CrateStore.fileFor(context, ProfileManager.requireActiveProfileId(context))
        store.update { it.copy(songs = songs(12)) }
        CrateStore.handsOff()
        try {
            file.writeText("{\"songs\":[]}")
            store.update(writeNow = true) { it.copy(songs = songs(14)) }
            CrateStore.writePending()
            assertEquals("{\"songs\":[]}", file.readText())
        } finally {
            CrateStore.handsOn()
        }
        CrateStore.writePending()
        assertTrue(file.readText().contains("s13"))
    }

    @Test fun `a file that makes no sense is set aside and the DJ starts again`() = runBlocking {
        val file = CrateStore.fileFor(context, ProfileManager.requireActiveProfileId(context))
        file.writeText("{\"songs\":[{")
        CrateStore.reloadForActiveProfile()
        assertTrue(store.current().crate.isEmpty)
        assertTrue(File("${file.path}.damaged").exists())
    }

    @Test fun `every button answers with no key and no network`() = runBlocking {
        store.update { TasteCrate(songs = songs(120)) }
        val dj = CrateDj(context)
        assertTrue(AiDjRepository(context).getApiKey().isEmpty())
        val playing = store.current()["s60"]!!.entry.song
        for (steer in DjSteer.entries.filter { it != DjSteer.MORE_LIKE_THIS }) {
            val turn = dj.turn(steer, playing, setOf("s60"))
            assertNotNull("$steer", turn)
            assertTrue("$steer: ${turn!!.tracks.size}", turn.tracks.size >= 12)
            assertTrue(turn.tracks.none { it.song.id == "s60" })
        }
        val slower = dj.turn(DjSteer.SLOWER, playing, setOf("s60"))!!
        assertTrue("${slower.bpm}", slower.bpm!! < 110)
        val faster = dj.turn(DjSteer.FASTER, playing, setOf("s60"))!!
        assertTrue("${faster.bpm}", faster.bpm!! > 130)
        assertEquals(CrateDj.SET_SONGS, dj.nextSet()!!.tracks.size)
        assertTrue(dj.onward(slower.course, playing, slower.tracks.map { it.song.id }.toSet(), emptySet()).isNotEmpty())
        assertTrue(dj.ask("something to run to", emptySet(), emptySet())!!.tracks.isNotEmpty())
    }

    @Test fun `songs offered are not the ones offered next`() = runBlocking {
        store.update { TasteCrate(songs = songs(160)) }
        val dj = CrateDj(context)
        val first = dj.turn(DjSteer.SURPRISE, null, emptySet())!!.tracks.map { it.song.id }.toSet()
        val second = dj.turn(DjSteer.SURPRISE, null, emptySet())!!.tracks.map { it.song.id }.toSet()
        assertTrue("${first.intersect(second).size} of ${second.size} came back", first.intersect(second).size <= second.size / 3)
    }

    @Test fun `the first launch has something to play from what the phone remembers`() = runBlocking {
        val stats = StatsRepository(context)
        stats.restoreHistory((0 until 30).map { n ->
            com.ivor.ivormusic.data.PlayHistoryEntry("h$n", "Song h$n", "Artist ${n % 9}", "", System.currentTimeMillis() - n * 86_400_000L, 200_000L)
        })
        LikedSongsRepository(context).likeSong(song("liked"))
        // The DJ found these when Gemini was answering, and they are in its past sets.
        AiDjRepository(context).keepSet(AiDjMix("Found before", (0 until 20).map { AiDjTrack(song("ai$it"), null) } + AiDjTrack(song("h3"), null)))
        val reading = CrateFiller(context).refreshKnown()
        assertEquals(30, reading.songs.count { it.id.startsWith("h") })
        assertTrue(reading["liked"]!!.entry.liked)
        assertEquals(20, reading.fresh)
        assertFalse(reading["h3"]!!.entry.isNew)
        assertTrue(reading.crate.knownAt > 0L)
        // Looking again adds nothing twice and brings nothing back.
        assertEquals(reading.songs.size, CrateFiller(context).refreshKnown().songs.size)
    }

    @Test fun `a set waiting for this part of the day is handed over whole, once`() = runBlocking {
        val part = DayPart.at(java.time.LocalTime.now().hour)
        val waiting = com.ivor.ivormusic.data.DjPastSet("Written Overnight", 1L, listOf(AiDjTrack(song("w"), "Good to see you.")))
        store.update { TasteCrate(songs = songs(80), ready = listOf(ReadySet(waiting, part))) }
        val dj = CrateDj(context)
        assertEquals("Written Overnight", dj.nextSet()!!.title)
        assertFalse(dj.nextSet()!!.title == "Written Overnight")
    }

    @Test fun `Gemini is left alone for as long as its refusal deserves`() {
        val hour = 3_600_000L
        assertEquals(hour, geminiRestMs(429, "You exceeded your current quota", 1))
        assertEquals(4 * hour, geminiRestMs(429, "", 3))
        assertEquals(12 * hour, geminiRestMs(429, "", 9))
        assertEquals(12 * hour, geminiRestMs(400, "API key not valid. Please pass a valid API key.", 1))
        assertEquals(hour / 4, geminiRestMs(503, "overloaded", 1))
        assertEquals(hour / 4, geminiRestMs(0, "", 1))
    }

    @Test fun `shelves are drawn from it without a request`() {
        val near = (0 until 9).map { CrateSong(song("n$it", "New $it"), CrateSource.NEAR, near = mapOf("s0" to it + 1)) }
        val jazz = (0 until 7).map { CrateSong(song("j$it", "Horn $it"), CrateSource.AI, genre = "vocal jazz", toldFit = 0.9f) }
        val known = CrateSong(song("s0", "Sade"), CrateSource.KNOWN, love = 1f, lastPlayedAt = 1L, genre = "vocal jazz")
        val reading = CrateReading(TasteCrate(songs = near + jazz + known))
        val shelves = reading.genreShelves()
        assertEquals(listOf("Vocal Jazz", "Sade"), shelves.map { it.subgenre })
        assertEquals(listOf("Sade"), shelves[0].basedOn)
        assertTrue(shelves.flatMap { it.songs }.map { it.id }.let { ids -> ids.size == ids.toSet().size && "s0" !in ids })
        assertEquals(16, reading.newSongs(40).size)
    }
}
