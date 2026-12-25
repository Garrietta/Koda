package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.Song
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list of artists that comes with the app, and what the DJ can do with nothing else. */
class ArtistSoundsTest {
    private val lines = listOf("src/main/assets/artist_sounds.txt", "app/src/main/assets/artist_sounds.txt").map(::File).first { it.exists() }
        .readLines().filter { it.isNotBlank() && !it.startsWith("#") }
    private val sounds = ArtistSounds(lines.asSequence())

    private fun song(id: String, artist: String, title: String = "Song $id") = Song.fromYouTube(id, title, artist, "", 200_000L, null)

    @Test fun `the list reads whole, and every line makes sense`() {
        val names = lines.sumOf { line ->
            val parts = line.split('|')
            assertEquals(line.take(60), 4, parts.size)
            assertEquals(parts[0], parts[0].trim().lowercase())
            assertTrue(line.take(60), parts[1].toFloat() in 0f..10f && parts[2].toFloat() in 60f..180f)
            parts[3].split(';').size
        }
        // A name twice would be one of the two readings lost.
        assertEquals(names, sounds.table.size)
        assertTrue("$names", names > 6000)
        for ((name, sound) in sounds.table) {
            assertTrue(name, sound.energy in 0f..1f && sound.bpm in 60f..180f)
        }
    }

    @Test fun `a name is found however it is written`() {
        for (name in listOf(
            "Beyoncé", "BEYONCE", "The Beatles", "Beatles", "Earth, Wind & Fire", "JAY-Z", "Guns N\u2019 Roses", "Guns N' Roses", "Sade - Topic",
            "Sigur Rós", "Tyler, The Creator", "A\$AP Rocky", "Travis Scott feat. Drake", "Daft Punk, Pharrell Williams", "KAYTRANADA", "Florence + The Machine",
        )) assertNotNull(name, sounds.of(name))
        assertNull(sounds.of("Nobody At All Has This Name"))
        assertNull(sounds.of(""))
        assertEquals("neo soul", sounds.of("Erykah Badu")!!.genre)
    }

    @Test fun `calm is below lively`() {
        fun level(name: String) = sounds.of(name)!!.pace.level
        val calm = listOf("Brian Eno", "Bon Iver", "Norah Jones", "Sade", "Chet Baker", "Cigarettes After Sex")
        val middle = listOf("Fleetwood Mac", "Taylor Swift", "Coldplay", "Drake", "Stevie Wonder")
        val lively = listOf("Daft Punk", "The Prodigy", "Metallica", "Green Day", "Pendulum", "Avicii")
        assertTrue(calm.maxOf(::level) < middle.minOf(::level))
        assertTrue(middle.maxOf(::level) < lively.minOf(::level))
    }

    /** A new install: names and nothing else. */
    private fun firstDay(): TasteCrate {
        val kinds = mapOf(
            "calm" to listOf("Bon Iver", "Norah Jones", "Sade", "Iron & Wine", "Nick Drake", "Chet Baker", "José González", "Cigarettes After Sex", "Max Richter", "Daughter"),
            "middle" to listOf("Fleetwood Mac", "Coldplay", "Stevie Wonder", "Drake", "Taylor Swift", "Tame Impala", "Al Green", "Khruangbin", "Paul Simon", "HAIM"),
            "lively" to listOf("Daft Punk", "The Prodigy", "Metallica", "Green Day", "Avicii", "Justice", "Calvin Harris", "Paramore", "AC/DC", "Skrillex"),
        )
        return TasteCrate(kinds.flatMap { (kind, artists) ->
            artists.flatMap { artist ->
                listOf(
                    CrateSong(song("$kind-$artist-1", artist), CrateSource.KNOWN, love = 0.5f, lastPlayedAt = 1L),
                    CrateSong(song("$kind-$artist-2", artist), CrateSource.NEAR, near = mapOf("calm-Sade-1" to 5)),
                )
            }
        })
    }

    @Test fun `on the first day Slower and Faster have an answer from the artists alone`() {
        val reading = CrateReading(firstDay(), sounds)
        assertEquals(0, reading.paced)
        fun turn(steer: DjSteer) = CratePicker.steer(reading, steer, CrateMoment(now = 1_800_000_000_000L, song = song("now", "Fleetwood Mac")), 12, random = Random(4))
            .songs.map { it.id.substringBefore('-') }
        val slower = turn(DjSteer.SLOWER)
        val faster = turn(DjSteer.FASTER)
        assertEquals(12, slower.size)
        assertEquals(12, faster.size)
        assertTrue("$slower", slower.count { it == "calm" } >= 8 && "lively" !in slower)
        assertTrue("$faster", faster.count { it == "lively" } >= 8 && "calm" !in faster)
        // Without the list there was nothing to go on, and it said so.
        assertTrue(CratePicker.steer(CrateReading(firstDay()), DjSteer.SLOWER, CrateMoment(now = 1L, song = song("now", "Fleetwood Mac")), 12).songs.isEmpty())
    }

    @Test fun `anything known about the song itself comes first`() {
        fun level(entry: CrateSong) = CrateReading(TasteCrate(listOf(entry)), sounds).songs.single().pace!!
        val guessed = level(CrateSong(song("a", "Sade"), CrateSource.KNOWN))
        assertTrue(guessed.sure < 0.3f)
        val measured = level(CrateSong(song("a", "Sade"), CrateSource.KNOWN, measured = SongPace(128f, 0.8f, 0.9f)))
        assertEquals(128f, measured.bpm)
        assertTrue(measured.level > guessed.level + 0.3f)
        // How loud it was mastered moves the guess and does not replace it.
        val loud = level(CrateSong(song("a", "Sade"), CrateSource.KNOWN, measured = SongPace(energy = 0.9f)))
        assertTrue(loud.level in guessed.level..0.9f)
        // A word in the title says how this one differs.
        val acoustic = level(CrateSong(song("a", "Green Day", "Basket Case (Acoustic)"), CrateSource.KNOWN))
        assertTrue(acoustic.level < level(CrateSong(song("a", "Green Day", "Basket Case"), CrateSource.KNOWN)).level - 0.15f)
    }

    @Test fun `kinds of music are known without an AI`() {
        val reading = CrateReading(firstDay(), sounds)
        assertEquals("indie folk", reading["calm-Bon Iver-1"]!!.genre)
        val folk = answersTo(reading, readAsk("indie folk"))
        assertTrue("$folk", folk.isNotEmpty() && folk.all { it.startsWith("calm-") })
        // Half of what was asked for will do where there is little that is all of it.
        assertTrue(answersTo(reading, readAsk("indie soul")).isNotEmpty())
        assertEquals(2, answersTo(reading, readAsk("jose gonzalez")).size)
        assertTrue(reading.genreShelves(perShelf = 6).none { shelf -> shelf.subgenre.contains("r&b") })
    }

    @Test fun `somebody else's song put up again is not offered`() {
        fun again(title: String, artist: String) = song("x", artist, title).isReuploaded(sounds)
        assertTrue(again("Fleetwood Mac - The Chain (2004 Remaster) | (lyrics)", "Alex Warren"))
        assertTrue(again("Fleetwood Mac - The Chain", "Some Channel"))
        assertTrue(again("Get Lucky (Karaoke Version)", "Sing King"))
        assertTrue(again("Rain Sounds 10 Hours", "Sleep"))
        for ((title, artist) in listOf(
            "Queen - Somebody To Love (Official Video)" to "Queen", "Dreams" to "Fleetwood Mac", "Stairway To Heaven - Remaster" to "Led Zeppelin",
            "Love - Remastered 2010" to "John Lennon", "Symphony No. 5 - I. Allegro con brio" to "Ludwig van Beethoven", "Bryan Adams - Summer of 69 (Classic Version)" to "Bryan Adams",
            "Under Pressure" to "Queen, David Bowie", "Daft Punk - One More Time" to "Daft Punk - Topic", "Take On Me" to "a-ha",
        )) assertTrue("$title by $artist", !again(title, artist))
    }

    @Test fun `a genre is written the way it is written`() {
        assertEquals("90s R&B", genreTitle("90s r&b"))
        assertEquals("K-Pop", genreTitle("k-pop"))
        assertEquals("K-R&B", genreTitle("k-r&b"))
        assertEquals("EDM", genreTitle("edm"))
        assertEquals("Lo-Fi Hip Hop", genreTitle("lo-fi hip hop"))
        assertEquals("Neo Soul", genreTitle("neo soul"))
        assertEquals("Trip Hop", genreTitle("trip hop"))
    }
}
