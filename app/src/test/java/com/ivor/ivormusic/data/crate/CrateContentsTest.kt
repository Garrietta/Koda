package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.PlayHistoryEntry
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What goes into the crate, what is said of it, and what comes out of it again. */
class CrateContentsTest {

    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun song(id: String, artist: String = "Artist $id", title: String = "Song $id") = Song.fromYouTube(id, title, artist, "", 200_000L, "t")
    private fun play(id: String, daysAgo: Int, artist: String = "Artist $id", source: SongSource = SongSource.YOUTUBE) =
        PlayHistoryEntry(id, "Song $id", artist, "", now - daysAgo * day, 200_000L, "t", source)

    // --- Pace ---

    @Test fun `a tempo heard an octave out is put right by the one it was told`() {
        assertEquals(66f, paceOf(SongPace(132f, 0.6f, 0.2f), 65f, null)!!.bpm!!, 0.1f)
        assertEquals(150f, paceOf(SongPace(75f, 0.6f, 0.9f), 148f, null)!!.bpm!!, 0.1f)
        // They agree, so it is surer than either alone.
        assertTrue(paceOf(SongPace(120f, 0.5f, 0.5f), 121f, null)!!.sure > paceOf(SongPace(120f, 0.4f, 0.5f), null, null)!!.sure)
    }

    @Test fun `a hushed song is not made fast by a doubled beat`() {
        assertEquals(68f, feltBpm(136f, 0.02f), 0.1f)
        assertEquals(128f, feltBpm(128f, 0.8f), 0.1f)
        assertEquals(100f, feltBpm(100f, 0.5f), 0.1f)
        assertEquals(140f, feltBpm(140f, null), 0.1f)
    }

    @Test fun `quicker and fuller is a higher level`() {
        fun level(bpm: Float, energy: Float) = paceOf(SongPace(bpm, 0.8f, energy), null, null)!!.level
        assertTrue(level(80f, 0.3f) < level(100f, 0.3f))
        assertTrue(level(100f, 0.3f) < level(100f, 0.8f))
        assertTrue(level(85f, 0.2f) < level(125f, 0.85f))
    }

    // --- What the listener plays ---

    private val history = List(12) { play("a", it) } + List(4) { play("b", it * 3) } + play("old", 300) + play("pod", 1, source = SongSource.PODCAST)

    @Test fun `their own songs are weighed by how much and how lately they play them`() {
        val crate = TasteCrate().withKnown(history, liked = listOf(song("c")), owned = emptyList(), followed = listOf("Followed"), now = now)
        val love = crate.songs.associate { it.id to it.love }
        assertEquals(setOf("a", "b", "c", "old"), love.keys)
        assertTrue(love.getValue("a") > love.getValue("b"))
        assertTrue(love.getValue("b") > love.getValue("old"))
        assertTrue(crate.songs.single { it.id == "c" }.liked)
        assertTrue(crate.songs.none { it.isNew })
        assertEquals(1f, crate.artists.getValue("artist a"), 0.001f)
        assertTrue(crate.artists.getValue("followed") > 0f)
    }

    @Test fun `what is known of a song outlives a fresh look at the history`() {
        val once = TasteCrate().withKnown(history, emptyList(), emptyList(), emptyList(), now)
            .withTold(mapOf("a" to Told(bpm = 90f, genre = "neo soul"))).withPaces { SongPace(91f, 0.6f, 0.4f).takeIf { _ -> it == "a" } }
        val again = once.withKnown(history, emptyList(), emptyList(), emptyList(), now + day).songs.single { it.id == "a" }
        assertEquals("neo soul", again.genre)
        assertEquals(91f, again.measured!!.bpm!!, 0.01f)
    }

    // --- What is found beside it ---

    @Test fun `a song beside several they love is a better fit than one beside a single song they hardly play`() {
        val base = TasteCrate().withKnown(history, emptyList(), emptyList(), emptyList(), now)
        val crate = base.withNeighbours("a", listOf(song("both"), song("one")), now).withNeighbours("b", listOf(song("both")), now)
            .withNeighbours("old", listOf(song("x"), song("y"), song("faint")), now)
        val reading = CrateReading(crate)
        assertTrue(reading["both"]!!.entry.isNew)
        assertEquals(mapOf("a" to 1, "b" to 1), reading["both"]!!.entry.near)
        assertTrue(reading["both"]!!.fit > reading["one"]!!.fit)
        assertTrue(reading["one"]!!.fit > reading["faint"]!!.fit)
        assertEquals(setOf("a", "b", "old"), crate.explored.keys)
    }

    @Test fun `another version of a song they know is not something new`() {
        val base = TasteCrate().withKnown(listOf(play("a", 1)), emptyList(), emptyList(), emptyList(), now)
        val crate = base.withNeighbours("a", listOf(song("live", "Artist a", "Song a (Live at Home)"), song("cut", "Artist a", "Song a - 2011 Remaster"), song("other", "Artist a", "Another")), now)
        assertEquals(setOf("a", "other"), crate.songs.map { it.id }.toSet())
    }

    @Test fun `hour-long mixes, jingles, episodes and uploads are not songs`() {
        assertFalse(song("m").copy(duration = 3_600_000L).canBePicked())
        assertFalse(song("j").copy(duration = 12_000L).canBePicked())
        assertFalse(song("p").copy(source = SongSource.PODCAST).canBePicked())
        assertFalse(song("u").copy(isUpload = true).canBePicked())
        // One whose length nobody stated is given the benefit of the doubt.
        assertTrue(song("s").copy(duration = 0L).canBePicked())
    }

    // --- What they make of it ---

    private fun withNew() = TasteCrate().withKnown(history, emptyList(), emptyList(), emptyList(), now).withNeighbours("a", listOf(song("n")), now)

    @Test fun `a new song heard through is theirs from then on`() {
        val crate = withNew().heard(song("n"), finished = true, now)
        assertFalse(crate.songs.single { it.id == "n" }.isNew)
    }

    @Test fun `a new song left early counts against it, and twice is an answer`() {
        val once = withNew().heard(song("n"), finished = false, now)
        assertTrue(once.songs.single { it.id == "n" }.isNew)
        assertTrue(CrateReading(once)["n"]!!.fit < CrateReading(withNew())["n"]!!.fit)
        val twice = once.heard(song("n"), finished = false, now)
        assertNull(twice.songs.firstOrNull { it.id == "n" })
        // And it is not found again.
        assertNull(twice.withNeighbours("b", listOf(song("n")), now).songs.firstOrNull { it.id == "n" })
        assertNull(twice.withFound(listOf(song("n") to Told()), CrateSource.AI, now).songs.firstOrNull { it.id == "n" })
        // Unless they ask for it by name.
        assertNotNull(twice.withFound(listOf(song("n") to Told()), CrateSource.ASKED, now).songs.firstOrNull { it.id == "n" })
    }

    @Test fun `fifteen seconds of a song they left does not make it one of theirs`() {
        val left = withNew().heard(song("n"), finished = false, now)
        val crate = left.withKnown(history + play("n", 0), emptyList(), emptyList(), emptyList(), now)
        assertTrue(crate.songs.single { it.id == "n" }.isNew)
        // Played again since, it is.
        assertFalse(left.withKnown(history + play("n", 0) + play("n", 1), emptyList(), emptyList(), emptyList(), now).songs.single { it.id == "n" }.isNew)
    }

    @Test fun `what the AI made of the listener still counts when it is not there to ask`() {
        fun fits(portrait: TastePortrait?): Map<String, Double> {
            val found = listOf("a" to "neo soul", "b" to "synth pop", "c" to "death metal")
                .map { (id, genre) -> CrateSong(song(id), CrateSource.NEAR, near = mapOf("x" to 4), genre = genre) }
            val reading = CrateReading(TasteCrate(songs = found, portrait = portrait))
            return found.associate { it.id to reading[it.id]!!.fit }
        }
        val without = fits(null)
        assertEquals(1, without.values.toSet().size)
        val with = fits(TastePortrait("Late-night grooves.", core = listOf("soul"), edges = listOf("synth pop"), avoid = listOf("metal")))
        assertTrue("$with", with["a"]!! > with["b"]!! && with["b"]!! > with["c"]!!)
        assertTrue("$with", with["a"]!! > without["a"]!! && with["c"]!! < without["c"]!! * 0.6)
    }

    @Test fun `a full crate keeps the best of it`() {
        val base = TasteCrate().withKnown(history, emptyList(), emptyList(), emptyList(), now)
        val many = base.withNeighbours("a", List(30) { song("near$it") }, now)
            .withFound(List(CRATE_NEW_MAX + 200) { song("ai$it") to Told(fit = if (it < 50) 0.95f else 0.2f) }, CrateSource.AI, now)
        assertEquals(CRATE_NEW_MAX, many.songs.count { it.isNew })
        assertTrue((0 until 50).all { n -> many.songs.any { it.id == "ai$n" } })
        assertTrue(many.songs.any { it.id == "a" })
    }

    // --- Typed requests, read without an AI ---

    private fun library(): CrateReading {
        fun entry(id: String, artist: String, genre: String, bpm: Float, year: Int, known: Boolean) = CrateSong(
            song(id, artist), if (known) CrateSource.KNOWN else CrateSource.AI, love = if (known) 0.5f else 0f, lastPlayedAt = if (known) 1L else 0L,
            toldBpm = bpm, toldEnergy = tempoLevel(bpm), genre = genre, year = year, toldFit = 0.6f,
        )
        return CrateReading(TasteCrate(songs = (0 until 30).flatMap {
            listOf(
                entry("j$it", "Trio $it", "vocal jazz", 66f + it, 1959, known = it % 2 == 0),
                entry("s$it", if (it < 5) "Sade" else "Soul $it", "neo soul", 84f + it, 1990 + it % 10, known = it % 3 == 0),
                entry("d$it", "Club $it", "house", 122f + it, 2018, known = it % 2 == 1),
            )
        }))
    }

    @Test fun `a request in plain words finds what it means`() {
        val crate = library()
        fun ids(text: String) = answersTo(crate, readAsk(text))
        assertTrue(ids("rainy night jazz").isNotEmpty() && ids("rainy night jazz").all { it.startsWith("j") })
        assertTrue(ids("slow 90s soul").let { found -> found.isNotEmpty() && found.all { it.startsWith("s") } })
        assertTrue(ids("something to run to").let { found -> found.isNotEmpty() && found.all { it.startsWith("d") } })
        assertEquals((0 until 5).map { "s$it" }.toSet(), ids("Sade").toSet())
        assertTrue(ids("new house").all { !crate[it]!!.entry.let { entry -> !entry.isNew } })
        assertTrue(ids("my favorite house songs").all { !crate[it]!!.entry.isNew })
        assertTrue(ids("bagpipes").isEmpty())
    }

    @Test fun `decades are read the way people write them`() {
        assertEquals(1990..1999, readAsk("90s hits").years)
        assertEquals(1980..1989, readAsk("the 1980's").years)
        assertEquals(2010..2019, readAsk("2010s pop").years)
        assertEquals(2004..2004, readAsk("songs from 2004").years)
        assertNull(readAsk("room 90").years)
    }

    // --- What the AI writes ---

    @Test fun `a whole answer is read`() {
        val read = CrateCurator.readCuration(
            """```json
            {"taste":{"summary":"Warm, unhurried soul.","core":["neo soul"],"edges":["uk garage"],"avoid":["metal"]},
             "songs":[{"t":"Didn't Cha Know","a":"Erykah Badu","bpm":87,"e":4,"m":"Warm","g":"Neo Soul","y":2000,"f":9,"l":"(warmly) Here's Erykah."},
                      {"t":"","a":"Nobody"},{"t":"Odd","a":"Numbers","bpm":9000,"e":99,"y":3}],
             "sets":[{"title":"Velvet Hour","open":"Come in.","part":"Evening","from":3,"peak":6,"to":2,"g":["neo soul"],"m":["warm"]},{"open":"No name"}],
             "turns":{"SLOWER":["Easy now.",""],"SURPRISE":["Session 21761: new one."],"SIDEWAYS":["?"]}}
            ```"""
        )
        assertEquals("Warm, unhurried soul.", read.portrait!!.summary)
        assertEquals(listOf("Didn't Cha Know", "Odd"), read.songs.map { it.title })
        val told = read.songs[0].told
        assertEquals(Told(87f, 0.4f, "warm", "neo soul", 2000, 0.9f, "Here's Erykah."), told)
        assertEquals(Told(), read.songs[1].told)
        assertEquals(SetPlan("Velvet Hour", "Come in.", 0.3f, 0.6f, 0.2f, listOf("neo soul"), listOf("warm"), part = DayPart.EVENING), read.plans.single())
        assertEquals(listOf("Easy now."), read.turns.getValue("SLOWER"))
        assertFalse(read.turns.getValue("SURPRISE").single().contains("21761"))
        assertFalse("SIDEWAYS" in read.turns)
    }

    @Test fun `an answer cut off part way gives up what came before the cut`() {
        val read = CrateCurator.readCuration("""{"taste":{"summary":"x"},"songs":[{"t":"One","a":"A","bpm":90},{"t":"Two {live}","a":"B"},{"t":"Thr""")
        assertEquals(listOf("One", "Two {live}"), read.songs.map { it.title })
        assertTrue(CrateCurator.readCuration("I'm sorry, I can't do that.").isEmpty)
    }

    @Test fun `descriptions land on the songs they are about`() {
        val songs = listOf(song("a"), song("b"), song("c"))
        val told = CrateCurator.readTags("""[[1, 92, 4, "warm", "neo soul", 1998],[3,128,8,"bright","house",2014],[9,1,1,"x","y",1],[2, "?", """, songs)
        assertEquals(setOf("a", "c"), told.keys)
        assertEquals(Told(128f, 0.8f, "bright", "house", 2014), told.getValue("c"))
    }

    @Test fun `lines land before the songs they are about`() {
        val lines = CrateCurator.readLines("""{"sets":[{"lines":{"1":"Welcome.","4":"New one."}},{"lines":{}}]}""")
        assertEquals(listOf(mapOf(1 to "Welcome.", 4 to "New one."), emptyMap()), lines)
    }

    @Test fun `a song is only matched to itself`() {
        val results = listOf(song("cover", "Somebody Else", "Didn't Cha Know (Cover)"), song("real", "Erykah Badu", "Didn't Cha Know"), song("other", "Erykah Badu", "On & On"))
        assertEquals("real", matchFor("Didn't Cha Know", "Erykah Badu", results)!!.id)
        assertNull(matchFor("Window Seat", "Erykah Badu", results))
        assertEquals("feat", matchFor("Bag Lady", "Erykah Badu", listOf(song("feat", "Erykah Badu, Roots Manuva", "Bag Lady (feat. Roots Manuva)")))!!.id)
    }

    @Test fun `the question it is asked holds no song number to echo and fits Safe Token Mode`() {
        val reading = CrateReading(withNew())
        val long = CrateCurator.curatePrompt(reading, "You are a DJ.", listOf("No jokes."), listOf("Jazz"), brief = false)
        val short = CrateCurator.curatePrompt(reading, "You are a DJ.", listOf("No jokes."), listOf("Jazz"), brief = true)
        assertTrue(long.contains("No jokes.") && long.contains("Jazz") && long.contains("\"Song a\" by Artist a"))
        assertTrue(long.contains("48 real, released songs") && short.contains("24 real, released songs"))
        assertTrue(long.contains("ALREADY FOUND FOR THEM") && long.contains("\"Song n\" by Artist n"))
    }
}
