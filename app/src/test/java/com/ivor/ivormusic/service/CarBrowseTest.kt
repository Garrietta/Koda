package com.ivor.ivormusic.service

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.test.core.app.ApplicationProvider
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjTrack
import com.ivor.ivormusic.data.DjPastSet
import com.ivor.ivormusic.data.EpisodeProgress
import com.ivor.ivormusic.data.PlayHistoryEntry
import com.ivor.ivormusic.data.PlaylistDisplayItem
import com.ivor.ivormusic.data.PodcastRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.UserPlaylist
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** The car's menus, walked the way a head unit walks them: every menu opened, every row tapped. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CarBrowseTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val now = 1_800_000_000_000L

    @After fun close() = scope.cancel()

    private fun song(id: String, title: String = "Song $id") = Song.fromYouTube(id, title, "Artist $id", "Album", 200_000L, "https://i.ytimg.com/vi/$id/default.jpg")

    private fun set(title: String, vararg ids: String) = AiDjMix(title, ids.map { AiDjTrack(song = song(it), djLine = null) })

    private inner class Phone(
        var downloads: List<Song> = listOf(song("d1"), song("d2")),
        var deviceLikes: List<Song> = emptyList(),
        var signedIn: Boolean = true,
        var savedLikes: List<Song> = emptyList(),
        var accountLikes: suspend () -> List<Song> = { listOf(song("a1"), song("a2"), song("a3")) },
        var picks: suspend () -> List<Song> = { (1..25).map { song("p$it") } },
        var devicePlaylists: List<UserPlaylist> = listOf(UserPlaylist("local-1", "Road trip", songs = listOf(song("l1"), song("a2"), song("l3")))),
        var saved: List<PlaylistDisplayItem> = listOf(PlaylistDisplayItem("Saved mix", "https://music.youtube.com/playlist?list=PLsaved", "Someone", 12)),
        var account: suspend () -> List<PlaylistDisplayItem> = {
            listOf(
                PlaylistDisplayItem("Your Likes", "https://music.youtube.com/playlist?list=LM", "You"),
                PlaylistDisplayItem("Gym", "https://music.youtube.com/playlist?list=PLgym", "You", 2),
                PlaylistDisplayItem("Hidden one", "https://music.youtube.com/playlist?list=PLhidden", "You", 2),
            )
        },
        var deviceSongs: List<Song>? = null,
        var search: suspend (String) -> List<Song> = { listOf(song("s1"), song("s2")) },
        var today: AiDjMix? = set("Morning drive", "a1", "a2"),
        var past: List<DjPastSet> = listOf(DjPastSet("Late night", 42L, set("Late night", "p1", "p2").tracks)),
        var progress: Map<String, EpisodeProgress> = emptyMap(),
        var turns: Boolean = true,
    ) {
        val told = java.util.Collections.synchronizedList(mutableListOf<String>())
        val history = (1..8).flatMap { n ->
            List(if (n <= 2) 4 else 1) { PlayHistoryEntry("h$n", "Heard $n", "Band $n", "", now - n * 60_000L - it, 180_000L) }
        }
        val tree by lazy {
            MusicBrowseTree(
                context = context,
                mainScope = scope,
                ioScope = scope,
                sources = MusicBrowseSources(
                    downloadedSongs = { downloads },
                    deviceLikes = { deviceLikes },
                    signedIn = { signedIn },
                    savedAccountLikes = { savedLikes },
                    accountLikes = { accountLikes() },
                    recommendations = { picks() },
                    devicePlaylists = { devicePlaylists },
                    savedPlaylists = { saved },
                    accountPlaylists = { account() },
                    hiddenPlaylistIds = { setOf("PLhidden") },
                    playlistSongs = { id -> listOf(song("$id-1"), song("$id-2"), song("$id-1")) },
                    downloadedPlaylists = { emptyList() },
                    history = { history },
                    deviceSongs = { deviceSongs },
                    search = { search(it) },
                    podcasts = { PodcastRepository(context) },
                    episodeProgress = { progress },
                    dj = {
                        object : CarDj {
                            override suspend fun isSetUp() = true
                            override suspend fun today() = today
                            override suspend fun pastSets() = past
                            override suspend fun todayOrNew() = today
                            override suspend fun turn(steer: com.ivor.ivormusic.data.DjSteer) =
                                if (turns) listOf(song("${steer.name.lowercase()}-1"), song("${steer.name.lowercase()}-2")) else emptyList()
                            override suspend fun queueOf(mix: AiDjMix) = mix.tracks.map { it.song }
                        }
                    },
                    now = { now },
                ),
                notifyChildrenChanged = { id, _ -> told += id },
            )
        }

        suspend fun open(id: String): List<MediaItem> {
            val result = tree.children(id, 0, Int.MAX_VALUE, null).await()
            assertEquals("$id opens", LibraryResult.RESULT_SUCCESS, result.resultCode)
            return result.value!!
        }

        suspend fun row(menu: String, title: String): MediaItem =
            open(menu).firstOrNull { it.mediaMetadata.title == title } ?: error("no '$title' in ${open(menu).map { it.mediaMetadata.title }}")
    }

    init {
        // Two shows: the store is read once for the whole process, so every test shares it.
        val episodes = { feed: String, count: Int ->
            (1..count).joinToString(",") {
                """{"id":"$feed-e$it|x","feedId":"$feed","title":"$feed episode $it","audioUrl":"https://cdn.example.com/$feed/$it.mp3","pubDate":${now - it * 86_400_000L},"durationMs":1800000}"""
            }
        }
        File(context.filesDir, "podcast_store.json").writeText(
            """{"feeds":[{"id":"f1","title":"Daily News","feedUrl":"https://example.com/1","artworkUrl":"https://example.com/1.jpg"},{"id":"f2","title":"Long Talks","feedUrl":"https://example.com/2"}],"episodes":{"f1":[${episodes("f1", 5)}],"f2":[${episodes("f2", 2)}]}}""",
        )
    }

    private fun MediaItem.group() = mediaMetadata.extras?.getString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT")

    @Test fun `every menu opens onto something and every row plays`() = runBlocking {
        val phone = Phone(
            deviceLikes = listOf(song("k1")),
            deviceSongs = listOf(song("77").copy(source = SongSource.LOCAL), song("78").copy(source = SongSource.LOCAL)),
            progress = mapOf("f1-e2|x" to EpisodeProgress("f1-e2|x", 600_000L, 1_800_000L, false, now)),
        )
        val seen = mutableListOf<String>()
        suspend fun walk(menu: String, path: String) {
            val rows = phone.open(menu)
            assertTrue("$path is empty", rows.isNotEmpty())
            assertEquals("$path has two rows with one id", rows.size, rows.distinctBy { it.mediaId }.size)
            rows.forEach { row ->
                val here = "$path > ${row.mediaMetadata.title}"
                seen += here
                assertFalse("$here has no title", row.mediaMetadata.title.isNullOrBlank())
                assertNotNull("$here can be looked up", phone.tree.item(row.mediaId).await().value)
                if (row.mediaMetadata.isBrowsable == true) walk(row.mediaId, here) else {
                    val queue = phone.tree.queueFor(row.mediaId)
                    assertNotNull("$here plays nothing", queue)
                    val row1 = CarBrowseIds.parseSong(row.mediaId)
                    if (row1.listId != null) assertEquals("$here plays another song", row1.songId, queue!!.songs[queue.startIndex].id)
                }
            }
        }
        walk("root", "Car")
        println(seen.joinToString("\n"))
        assertTrue(seen.any { it == "Car > Library > Liked Songs > Song a1" })
        assertTrue(seen.any { it == "Car > Library > On this device > Song 77" })
        assertTrue(seen.any { it == "Car > Library > Road trip > Song l1" })
        assertTrue(seen.any { it == "Car > Podcasts > Long Talks > f2 episode 1" })
        assertTrue(seen.any { it == "Car > AI DJ > Late night" })
        assertTrue(seen.any { it == "Car > AI DJ > Slower" })
    }

    @Test fun `slower and faster are a tap away in the car`() = runBlocking {
        val rows = Phone().open("DJ").filter { it.group() == "Turn the music" }
        assertEquals(listOf("Slower", "Faster", "Something new", "More like this"), rows.map { it.mediaMetadata.title.toString() })
        val queue = Phone().tree.queueFor(rows[0].mediaId)!!
        assertEquals(listOf("slower-1", "slower-2"), queue.songs.map { it.id })
        assertTrue(queue.djMix)
        // With no answer to give, the day's set is better than silence.
        assertEquals(listOf("a1", "a2"), Phone(turns = false).tree.queueFor(rows[0].mediaId)!!.songs.map { it.id })
    }

    @Test fun `a car shows four tabs and none is folded away`() = runBlocking {
        val tabs = Phone().open("root")
        assertEquals(listOf("Home", "Library", "AI DJ", "Podcasts"), tabs.map { it.mediaMetadata.title.toString() })
        assertTrue(tabs.all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.artworkUri!!.pathSegments[0] == "icon" })
    }

    @Test fun `liked songs are the account's and the phone's`() = runBlocking {
        val phone = Phone(deviceLikes = listOf(song("k1"), song("a2")))
        assertEquals(listOf("k1", "a2", "a1", "a3"), phone.tree.songsOf("LIKED").map { it.id })
        // Signed out, only the phone's.
        assertEquals(listOf("k1"), Phone(deviceLikes = listOf(song("k1")), signedIn = false).tree.songsOf("LIKED").map { it.id })
    }

    @Test fun `saved likes show while the account is asked, and survive it failing`() = runBlocking {
        val answer = CompletableDeferred<List<Song>>()
        val phone = Phone(savedLikes = listOf(song("a1")), accountLikes = { answer.await() })
        assertEquals(listOf("a1"), phone.tree.songsOf("LIKED").map { it.id })
        answer.complete(listOf(song("a0"), song("a1")))
        kotlinx.coroutines.withTimeout(3_000) { while ("LIKED" !in phone.told) kotlinx.coroutines.delay(10) }
        assertEquals(listOf("a0", "a1"), phone.tree.songsOf("LIKED").map { it.id })
        assertEquals(listOf("a1"), Phone(savedLikes = listOf(song("a1")), accountLikes = { emptyList() }).tree.songsOf("LIKED").map { it.id })
    }

    @Test fun `a song starts the list it was tapped in`() = runBlocking {
        val phone = Phone(deviceLikes = listOf(song("a2")))
        // Liked, but tapped in a playlist: the playlist plays, not Liked Songs.
        val playlist = phone.row("LIBRARY", "Road trip")
        val queue = phone.tree.queueFor(phone.row(playlist.mediaId, "Song a2").mediaId)!!
        assertEquals(listOf("l1", "a2", "l3"), queue.songs.map { it.id })
        assertEquals(1, queue.startIndex)
        // The same song twice in a list is two rows, and the second one starts at the second.
        val twice = phone.open("PLAYLIST_PLgym").filter { it.mediaMetadata.title == "Song PLgym-1" }
        assertEquals(listOf(0, 2), twice.map { phone.tree.queueFor(it.mediaId)!!.startIndex })
    }

    @Test fun `a row from an older list still plays its song`() = runBlocking {
        val phone = Phone()
        assertEquals(1, phone.tree.queueFor("LIKED|9|a2")!!.startIndex)
        assertEquals(listOf("a1"), phone.tree.queueFor("a1").let { phone.tree.songsOf("LIKED"); phone.tree.queueFor("a1") }!!.songs.map { it.id })
        assertNull(phone.tree.queueFor("nothing-by-this-id"))
        assertTrue(phone.tree.queueFor("LIKED_SHUFFLE")!!.shuffle)
    }

    @Test fun `playlists are the phone's, without hidden ones or a second Liked Songs`() = runBlocking {
        val rows = Phone().open("LIBRARY").filter { it.group() == "Playlists" }
        assertEquals(listOf("Road trip", "Saved mix", "Gym"), rows.map { it.mediaMetadata.title.toString() })
    }

    @Test fun `menus with nothing in them are not shown`() = runBlocking {
        val phone = Phone(downloads = emptyList(), signedIn = false, deviceSongs = null)
        assertEquals(
            listOf("Recently played", "On repeat", "Road trip", "Saved mix"),
            phone.open("LIBRARY").map { it.mediaMetadata.title.toString() },
        )
        // Switched on, with nothing found, is still nothing to open.
        assertTrue(Phone(deviceSongs = emptyList()).open("LIBRARY").none { it.mediaMetadata.title == "On this device" })
    }

    @Test fun `offline, what is on the phone still opens`() = runBlocking {
        val phone = Phone(
            deviceLikes = listOf(song("k1")),
            accountLikes = { throw IOException("offline") },
            picks = { throw IOException("offline") },
            account = { throw IOException("offline") },
            search = { throw IOException("offline") },
        )
        val library = phone.open("LIBRARY").map { it.mediaMetadata.title.toString() }
        assertTrue(library.toString(), library.containsAll(listOf("Downloaded", "Recently played", "Road trip")))
        val home = phone.open("HOME").mapNotNull { it.group() }.distinct()
        assertEquals(listOf("Start listening", "Jump back in", "On repeat", "New episodes"), home)
    }

    @Test fun `episodes resume, and the finished ones leave the new ones`() = runBlocking {
        val phone = Phone(progress = mapOf(
            "f1-e1|x" to EpisodeProgress("f1-e1|x", 1_790_000L, 1_800_000L, true, now),
            "f1-e2|x" to EpisodeProgress("f1-e2|x", 600_000L, 1_800_000L, false, now),
        ))
        val rows = phone.open("PODCASTS")
        assertEquals(listOf("f1 episode 2"), rows.filter { it.group() == "Continue listening" }.map { it.mediaMetadata.title.toString() })
        assertTrue(rows.filter { it.group() == "New episodes" }.none { it.mediaMetadata.title in setOf("f1 episode 1", "f1 episode 2") })
        val queue = phone.tree.queueFor(rows.first().mediaId)!!
        assertEquals(600_000L, queue.startPositionMs)
        assertEquals("https://example.com/1.jpg", rows.first().mediaMetadata.artworkUri.toString())
        // From the show itself too, and a finished one starts over.
        val show = phone.open("PODCAST_FEED_f1")
        assertEquals(listOf(0L, 600_000L), show.take(2).map { phone.tree.queueFor(it.mediaId)!!.startPositionMs })
    }

    @Test fun `what is asked for by voice`() = runBlocking {
        val phone = Phone(deviceLikes = listOf(song("k1", "Blue Moon")))
        assertTrue(phone.tree.queueForVoice("my liked songs")!!.shuffle)
        assertTrue(phone.tree.queueForVoice("AI DJ")!!.djMix)
        assertEquals(listOf("l1", "a2", "l3"), phone.tree.queueForVoice("road trip playlist")!!.songs.map { it.id })
        assertEquals("podcast:f1-e1|x", phone.tree.queueForVoice("Daily News")!!.songs[0].id)
        val song = phone.tree.queueForVoice("something new")!!
        assertEquals(listOf("s1"), song.songs.map { it.id })
        assertTrue("songs like it follow", song.radio)
        assertNotNull(phone.tree.queueForVoice(""))
        assertNull(Phone(search = { emptyList() }).tree.queueForVoice("zzz"))
    }

    @Test fun `no set today still plays music`() = runBlocking {
        val phone = Phone(today = null, past = emptyList())
        val rows = phone.open("DJ")
        assertEquals("Make a set", rows.first().mediaMetadata.title.toString())
        assertTrue(phone.tree.queueFor(rows.first().mediaId)!!.shuffle)
        assertEquals(4, rows.count { it.group() == "Turn the music" })
    }

    @Test fun `ids carry their list`() {
        assertEquals(CarBrowseIds.SongRow("LIKED", 3, "podcast:a|b|c"), CarBrowseIds.parseSong(CarBrowseIds.song("LIKED", 3, "podcast:a|b|c")))
        assertEquals(CarBrowseIds.SongRow(null, 0, "podcast:a|1|c"), CarBrowseIds.parseSong("podcast:a|1|c"))
        val search = CarBrowseIds.search(" rock | roll & more ")
        assertEquals("rock | roll & more", CarBrowseIds.searchQuery(search))
        assertEquals(search, CarBrowseIds.parseSong(CarBrowseIds.song(search, 0, "x")).listId)
        assertEquals("PLAYLIST_PL1", CarBrowseIds.shuffledList(CarBrowseIds.shuffle("PLAYLIST_PL1")))
    }
}
