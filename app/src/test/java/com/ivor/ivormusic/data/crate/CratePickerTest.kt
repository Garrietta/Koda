package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.DjTalk
import com.ivor.ivormusic.data.Song
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The songs a tap on Slower, Faster, Something new or More like this gets, with no AI and no network anywhere near. */
class CratePickerTest {

    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun song(id: String, artist: String, title: String = "Song $id") = Song.fromYouTube(id, title, artist, "", 210_000L, null)

    /** Ninety songs they play and two hundred they have not heard, from 60 to 178 beats a minute. */
    private fun crate(): TasteCrate {
        val known = (0 until 90).map { n ->
            val bpm = 62f + (n * 37 % 116)
            CrateSong(
                song("k$n", "Artist ${n % 30}"), CrateSource.KNOWN, love = 1f - n / 100f, lastPlayedAt = now - (20L + n) * 24 * hour, liked = n % 3 == 0,
                measured = SongPace(bpm, 0.5f, (tempoLevel(bpm) * 0.8f + 0.1f)), genre = if (n % 2 == 0) "neo soul" else "house",
            )
        }
        val fresh = (0 until 200).map { n ->
            val bpm = 62f + (n * 53 % 116)
            CrateSong(
                song("n$n", "Newcomer ${n % 60}"), if (n % 4 == 0) CrateSource.AI else CrateSource.NEAR, addedAt = now,
                measured = SongPace(bpm, 0.5f, (tempoLevel(bpm) * 0.8f + 0.1f)), genre = if (n % 2 == 0) "neo soul" else "house",
                near = mapOf("k${n % 25}" to 1 + n % 20), toldFit = if (n % 4 == 0) 0.8f else null,
            )
        }
        return TasteCrate(songs = known + fresh, artists = (0 until 30).associate { "artist $it" to 1f - it / 40f })
    }

    private val reading = CrateReading(crate())
    private fun playing(id: String) = reading[id]!!.entry.song
    private fun moment(id: String = "k10", known: Double = 0.6) = CrateMoment(now, playing(id), known = known, leaveOut = setOf(id))
    private fun bpm(read: CrateReading.Read) = read.pace!!.bpm!!

    /** A song in the middle of what they play. */
    private val middle = reading.songs.filter { !it.entry.isNew }.minBy { kotlin.math.abs(it.place!! - 0.5f) }.id

    @Test fun `slower is slower, and further down the longer it goes`() {
        repeat(40) { seed ->
            val songs = CratePicker.steer(reading, DjSteer.SLOWER, moment(middle), 20, random = Random(seed)).songs
            assertEquals(20, songs.size)
            val from = bpm(reading[middle]!!)
            assertTrue("one of ${songs.map(::bpm)} is faster than $from", songs.all { bpm(it) <= from * 1.02f })
            assertTrue(songs.drop(3).map(::bpm).average() < songs.take(2).map(::bpm).average())
            assertTrue(songs.drop(3).map(::bpm).average() < from * 0.85)
        }
    }

    @Test fun `faster is faster`() {
        repeat(40) { seed ->
            val songs = CratePicker.steer(reading, DjSteer.FASTER, moment(middle), 20, random = Random(seed)).songs
            val from = bpm(reading[middle]!!)
            assertTrue(songs.size >= CratePicker.ENOUGH)
            assertTrue(songs.all { bpm(it) >= from * 0.98f })
            assertTrue(songs.drop(3).map(::bpm).average() > from * 1.15)
        }
    }

    @Test fun `asked for slower twice, the second goes further`() {
        val first = CratePicker.steer(reading, DjSteer.SLOWER, moment(middle), 20, random = Random(1))
        val second = CratePicker.steer(reading, DjSteer.SLOWER, moment(middle), 20, last = first.course, random = Random(1))
        assertTrue(second.course.settle!! < first.course.settle!!)
        assertTrue(second.songs.drop(3).map(::bpm).average() < first.songs.drop(3).map(::bpm).average())
        // Faster after slower starts from the song again, not from where slower was going.
        assertEquals(first.course.from!!, CratePicker.steer(reading, DjSteer.FASTER, moment(middle), 20, last = second.course, random = Random(1)).course.from!!, 0.001f)
    }

    @Test fun `at the calmest of their songs, slower still has an answer`() {
        val calmest = reading.songs.minBy { it.place!! }.id
        val songs = CratePicker.steer(reading, DjSteer.SLOWER, CrateMoment(now, reading[calmest]!!.entry.song, leaveOut = setOf(calmest)), 20, random = Random(3)).songs
        assertTrue(songs.size >= CratePicker.ENOUGH)
        assertTrue(songs.all { it.place!! <= 0.1f })
    }

    @Test fun `something new is only songs they have never heard`() {
        repeat(20) { seed ->
            val songs = CratePicker.steer(reading, DjSteer.SURPRISE, moment(), 20, random = Random(seed)).songs
            assertEquals(20, songs.size)
            assertTrue(songs.all { it.entry.isNew })
        }
    }

    @Test fun `the same tap twice is not the same list twice`() {
        fun ids(seed: Int) = CratePicker.steer(reading, DjSteer.SURPRISE, moment(), 20, random = Random(seed)).songs.map { it.id }
        assertNotEquals(ids(1), ids(2))
        // And once offered, a song waits its turn even with the dice the same.
        val offered = CrateReading(crate().offered(ids(1), now - hour))
        val again = CratePicker.steer(offered, DjSteer.SURPRISE, moment(), 20, random = Random(1)).songs.map { it.id }
        assertTrue("${again.intersect(ids(1).toSet()).size} came back", again.intersect(ids(1).toSet()).size <= 5)
    }

    @Test fun `more like this keeps to what stands beside the song`() {
        val songs = CratePicker.steer(reading, DjSteer.MORE_LIKE_THIS, moment("k4"), 20, random = Random(5)).songs
        assertTrue(songs.size >= CratePicker.ENOUGH)
        val beside = songs.count { "k4" in it.entry.near || it.entry.genre == "neo soul" || it.artist == "artist 4" }
        assertTrue("$beside of ${songs.size}", beside >= songs.size * 0.8)
    }

    @Test fun `more like a song nothing is known about says so`() {
        val stranger = CrateMoment(now, song("x", "Nobody"))
        assertTrue(CratePicker.steer(reading, DjSteer.MORE_LIKE_THIS, stranger, 20).songs.isEmpty())
    }

    @Test fun `no artist comes round again at once, and none takes over`() {
        for (steer in DjSteer.entries) repeat(10) { seed ->
            val artists = CratePicker.steer(reading, steer, moment("k4"), 20, random = Random(seed)).songs.map { it.artist }
            artists.windowed(2).forEach { (a, b) -> assertNotEquals("$steer: $artists", a, b) }
            assertTrue("$steer: $artists", artists.groupingBy { it }.eachCount().values.max() <= 4)
        }
    }

    @Test fun `what they skip and what they just heard stay out`() {
        val moment = moment(middle).copy(tiredOf = setOf("artist 3", "newcomer 7"), leaveOut = setOf("n1", "n2", "k5", middle))
        val songs = DjSteer.entries.flatMap { CratePicker.steer(reading, it, moment, 20, random = Random(9)).songs }
        assertTrue(songs.none { it.artist == "artist 3" || it.artist == "newcomer 7" })
        assertTrue(songs.none { it.id in moment.leaveOut })
    }

    @Test fun `the balance decides how much of it they know`() {
        fun share(known: Double) = CratePicker.set(reading, SetPlan("Set"), CrateMoment(now, known = known), 40, Random(2)).songs.count { !it.entry.isNew } / 40.0
        assertEquals(0.85, share(0.85), 0.13)
        assertEquals(0.6, share(0.6), 0.13)
        assertEquals(0.3, share(0.3), 0.13)
    }

    @Test fun `a set rises to its height and comes down again`() {
        val songs = CratePicker.set(reading, SetPlan("Set", from = 0.15f, peak = 0.9f, to = 0.1f), CrateMoment(now), 40, Random(4)).songs
        fun level(range: IntRange) = songs.slice(range).map { it.place!! }.average()
        assertTrue(level(20..27) > level(0..5) + 0.3)
        assertTrue(level(20..27) > level(34..39) + 0.3)
    }

    @Test fun `a set about something is mostly about it`() {
        val songs = CratePicker.set(reading, SetPlan("Set", genres = listOf("House")), CrateMoment(now), 30, Random(4)).songs
        assertTrue(songs.count { it.entry.genre == "house" } >= 22)
    }

    @Test fun `it goes on the way it was pointed`() {
        val course = CratePicker.steer(reading, DjSteer.SLOWER, moment(middle), 20, random = Random(1)).course
        val more = CratePicker.onward(reading, course, moment(middle), 20, Random(2))
        assertTrue(more.map { it.place!! }.average() < 0.4)
        assertTrue(CratePicker.onward(reading, Course(DjSteer.SURPRISE), moment(), 20, Random(2)).all { it.entry.isNew })
        // Pointed nowhere, it still plays.
        assertEquals(20, CratePicker.onward(reading, Course(), moment(), 20, Random(2)).size)
    }

    @Test fun `nothing measured is nothing claimed`() {
        val silent = CrateReading(crate().copy(songs = crate().songs.map { it.copy(measured = null) }))
        assertTrue(CratePicker.steer(silent, DjSteer.SLOWER, CrateMoment(now, song("k10", "Artist 10")), 20).songs.isEmpty())
        // Something new needs no tempo.
        assertEquals(20, CratePicker.steer(silent, DjSteer.SURPRISE, CrateMoment(now, song("k10", "Artist 10")), 20).songs.size)
    }

    @Test fun `the AI's word is enough for a pace until the phone has listened`() {
        val told = CrateReading(crate().copy(songs = crate().songs.map { it.copy(measured = null, toldBpm = it.measured!!.bpm, toldEnergy = it.measured!!.energy) }))
        val songs = CratePicker.steer(told, DjSteer.FASTER, CrateMoment(now, playing(middle)), 20, random = Random(1)).songs
        assertTrue(songs.size >= CratePicker.ENOUGH)
        assertTrue(songs.all { bpm(it) >= bpm(told[middle]!!) * 0.98f })
    }

    @Test fun `it answers in no time`() {
        val from = System.nanoTime()
        repeat(20) { CratePicker.steer(reading, DjSteer.SLOWER, moment(middle), 20, random = Random(it)) }
        val each = (System.nanoTime() - from) / 20 / 1_000_000
        assertTrue("$each ms a turn", each < 150)
    }

    // --- What the DJ says ---

    private fun spoken(talk: DjTalk): List<com.ivor.ivormusic.data.AiDjTrack> {
        val songs = CratePicker.set(reading, SetPlan("Set"), CrateMoment(now), 40, Random(6)).songs
        return CrateLines.speak(songs, "Good evening.", talk, seedArtist = { "Sade" }, random = Random(6))
    }

    @Test fun `the DJ opens the set and never talks over two songs running`() {
        for (talk in listOf(DjTalk.LESS, DjTalk.NORMAL, DjTalk.MORE)) {
            val tracks = spoken(talk)
            assertEquals("Good evening.", tracks.first().djLine)
            tracks.windowed(2).forEach { (a, b) -> assertFalse(a.djLine != null && b.djLine != null) }
        }
        assertTrue(spoken(DjTalk.MORE).count { it.djLine != null } > spoken(DjTalk.LESS).count { it.djLine != null })
        assertTrue(spoken(DjTalk.NEVER).all { it.djLine == null })
    }

    @Test fun `a line names its own song's artist or nobody but the one it was found beside`() {
        spoken(DjTalk.MORE).drop(1).filter { it.djLine != null }.forEach { track ->
            val others = reading.songs.map { it.entry.song.artist }.toSet() - track.song.artist
            others.forEach { other -> assertFalse("${track.djLine} names $other", Regex("\\b${Regex.escape(other)}\\b").containsMatchIn(track.djLine!!)) }
        }
    }

    @Test fun `a set is named for the hour, and the next one differently`() {
        val first = CrateLines.plan(emptyList(), DayPart.EVENING, emptyList(), Random(1))
        assertEquals(DayPart.EVENING, first.part)
        assertNotEquals(first.title, CrateLines.plan(emptyList(), DayPart.EVENING, listOf(first.title), Random(1)).title)
        // Each name gives the DJ's page a color.
        DayPart.entries.forEach { part -> repeat(6) { assertTrue(com.ivor.ivormusic.data.djMoodHue(CrateLines.plan(emptyList(), part, emptyList(), Random(it)).title) != null) } }
        val written = SetPlan("Velvet Static", part = DayPart.EVENING)
        assertEquals(written, CrateLines.plan(listOf(written), DayPart.EVENING, emptyList()))
        assertNotEquals(written, CrateLines.plan(listOf(written.copy(usedAt = 1L)), DayPart.EVENING, emptyList()))
    }

    @Test fun `a pace nobody knows is null`() = assertNull(paceOf(null, null, null))
}
