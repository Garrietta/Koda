package com.ivor.ivormusic.service

import android.content.ComponentName
import android.content.Context
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.AiDjTrack
import com.ivor.ivormusic.data.EpisodeProgressRepository
import com.ivor.ivormusic.data.LikedSongsRepository
import com.ivor.ivormusic.data.PlayHistoryEntry
import com.ivor.ivormusic.data.PlaylistRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.StatsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The running service, asked the way a car asks it: over the platform's own
 * media browser, with nothing but ids going back. Run by the build's car mode
 * (tools/car_walk.py), which then opens the same menus on the car's screen.
 *
 * [seed] gives a signed-out install something in every menu.
 */
@RunWith(AndroidJUnit4::class)
class CarWalkTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun song(id: String, title: String, artist: String) =
        Song.fromYouTube(id, title, artist, "", 200_000L, "https://i.ytimg.com/vi/$id/hqdefault.jpg")

    private val songs = listOf(
        song("dQw4w9WgXcQ", "Never Gonna Give You Up", "Rick Astley"),
        song("fJ9rUzIMcZQ", "Bohemian Rhapsody", "Queen"),
        song("djV11Xbc914", "Take On Me", "a-ha"),
        song("FTQbiNvZqaY", "Africa", "TOTO"),
        song("1w7OgIMMRc4", "Sweet Child O' Mine", "Guns N' Roses"),
        song("btPJPFnesV4", "Eye of the Tiger", "Survivor"),
    )

    @Test fun seed() = runBlocking {
        val likes = LikedSongsRepository(context)
        songs.reversed().forEach(likes::likeSong)
        val now = System.currentTimeMillis()
        StatsRepository(context).restoreHistory(songs.flatMapIndexed { index, song ->
            List(if (index < 2) 4 else 1) {
                PlayHistoryEntry(song.id, song.title, song.artist, "", now - index * 600_000L - it, song.duration, song.thumbnailUrl)
            }
        })
        val playlists = PlaylistRepository(context)
        playlists.addSongsToPlaylist(playlists.createPlaylist("Road trip", null), listOf(songs[3], songs[0], songs[4]))
        val dj = AiDjRepository(context)
        dj.keepSet(AiDjMix("Last night", songs.take(3).map { AiDjTrack(it, null) }), now - 86_400_000L)
        dj.cacheMix(AiDjMix("Morning drive", songs.takeLast(3).map { AiDjTrack(it, null) }))
        fun episodes(feed: String, count: Int) = (1..count).joinToString(",") {
            """{"id":"$feed-$it","feedId":"$feed","title":"$feed episode $it","audioUrl":"${if (feed == "news") "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-$it.mp3" else "https://example.com/$feed/$it.mp3"}","pubDate":${now - it * 86_400_000L},"durationMs":1800000}"""
        }
        File(context.filesDir, "podcast_store.json").writeText(
            """{"feeds":[{"id":"news","title":"Daily News","feedUrl":"https://example.com/1"},{"id":"talks","title":"Long Talks","feedUrl":"https://example.com/2"}],"episodes":{"news":[${episodes("news", 4)}],"talks":[${episodes("talks", 2)}]}}""",
        )
        EpisodeProgressRepository(context).apply {
            delay(1_000)
            saveProgress("news-2", 60_000L, 1_800_000L)
        }
        delay(2_000)
    }

    /**
     * A queue left paused, for the app to open on (tools/phone_walk.py): episodes
     * from an ordinary web server, so that it can play without an account.
     */
    @Test fun leaveSomethingToPlay() = runBlocking {
        // Written as stored rather than through the app's own classes, so this
        // test also runs against an earlier version of them.
        context.getSharedPreferences("ivor_music_theme_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("onboarding_completed", true).putBoolean("video_mode", false).commit()
        com.ivor.ivormusic.data.TasteProfileStore(context).setupSeen = true
        com.ivor.ivormusic.data.UpdatePromptStore(context).markWhatsNewSeen(com.ivor.ivormusic.BuildConfig.VERSION_NAME)
        val connected = CompletableDeferred<Boolean>()
        val browser = withContext(Dispatchers.Main) {
            lateinit var made: MediaBrowser
            made = MediaBrowser(context, ComponentName(context, MusicService::class.java), object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() { connected.complete(true) }
                override fun onConnectionFailed() { connected.complete(false) }
            }, null)
            made.connect()
            made
        }
        assertTrue(withTimeout(20_000) { connected.await() })
        val controller = MediaController(context, browser.sessionToken)
        controller.transportControls.playFromMediaId(CarBrowseIds.song(CarBrowseIds.FEED_PREFIX + "news", 0, "podcast:news-1"), null)
        withTimeout(30_000) { while (controller.playbackState?.state != PlaybackState.STATE_PLAYING) delay(200) }
        delay(6_000)
        controller.transportControls.pause()
        delay(3_000)
        withContext(Dispatchers.Main) { browser.disconnect() }
    }

    @Test fun walk() = runBlocking {
        val connected = CompletableDeferred<Boolean>()
        val browser = withContext(Dispatchers.Main) {
            lateinit var made: MediaBrowser
            made = MediaBrowser(context, ComponentName(context, MusicService::class.java), object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() { connected.complete(true) }
                override fun onConnectionFailed() { connected.complete(false) }
            }, null)
            made.connect()
            made
        }
        assertTrue("the service lets a car connect", withTimeout(20_000) { connected.await() })
        val problems = mutableListOf<String>()

        suspend fun open(id: String): List<MediaBrowser.MediaItem>? {
            val answer = CompletableDeferred<List<MediaBrowser.MediaItem>?>()
            withContext(Dispatchers.Main) {
                browser.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
                    override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) { answer.complete(children) }
                    override fun onError(parentId: String) { answer.complete(null) }
                })
            }
            return withTimeoutOrNull(15_000) { answer.await() }.also { withContext(Dispatchers.Main) { browser.unsubscribe(id) } }
        }

        suspend fun walk(id: String, path: String): JSONArray {
            val started = System.currentTimeMillis()
            val rows = open(id)
            Log.i(TAG, "$path: ${rows?.size ?: "failed"} rows in ${System.currentTimeMillis() - started} ms")
            if (rows == null) problems += "$path did not open"
            if (rows?.isEmpty() == true) problems += "$path is empty"
            val out = JSONArray()
            rows.orEmpty().forEach { row ->
                val title = row.description.title.toString()
                Log.i(TAG, "$path > $title | ${row.description.subtitle} | ${if (row.isBrowsable) "menu" else "plays"} | ${row.mediaId}")
                out.put(JSONObject().put("title", title).put("id", row.mediaId).put("menu", row.isBrowsable).apply {
                    if (row.isBrowsable) put("rows", walk(row.mediaId!!, "$path > $title"))
                })
            }
            return out
        }

        val tree = walk(browser.root, "Car")
        File(context.filesDir, "car_walk.json").writeText(tree.toString())

        val controller = MediaController(context, browser.sessionToken)
        fun queued() = controller.queue.orEmpty().map { it.description.title.toString() }
        // [songs] is what should be queued, in any order; [title] what should be playing.
        suspend fun play(what: String, title: String?, songs: List<String>?, start: MediaController.TransportControls.() -> Unit) {
            controller.transportControls.start()
            val ok = withTimeoutOrNull(15_000) {
                while ((songs != null && queued().sorted() != songs.sorted()) ||
                    controller.metadata?.description?.title?.toString().let { if (title != null) it != title else it !in queued() }
                ) delay(100)
                true
            }
            val now = "${controller.metadata?.description?.title}, ${controller.queue?.size ?: 0} in the queue, at ${(controller.playbackState?.position ?: 0) / 1000} s"
            Log.i(TAG, "play $what: $now")
            if (ok != true) problems += "$what did not start; the car shows $now"
        }
        val liked = songs.map { it.title }
        fun titles(rows: JSONArray) = (0 until rows.length()).map(rows::getJSONObject)
            .filter { CarBrowseIds.parseSong(it.getString("id")).listId != null }.map { it.getString("title") }
        // One row of every menu, by its id alone.
        suspend fun playIn(rows: JSONArray, path: String) {
            var played = false
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val here = "$path > ${row.getString("title")}"
                if (row.getBoolean("menu")) playIn(row.getJSONArray("rows"), here)
                else if (!played || row.getString("id").startsWith("AIDJ") || row.getString("id").startsWith("SHUFFLE")) {
                    val list = CarBrowseIds.parseSong(row.getString("id")).listId
                    if (list != null) played = true
                    val expected = when (row.getString("title")) {
                        "Shuffle Liked Songs" -> liked
                        "Shuffle" -> titles(rows)
                        "Morning drive" -> liked.takeLast(3)
                        "Last night" -> liked.take(3)
                        else -> null
                    }
                    play(here, row.getString("title").takeIf { list != null }, expected) { playFromMediaId(row.getString("id"), null) }
                }
            }
        }
        playIn(tree, "Car")
        play("by voice: my liked songs", null, liked) { playFromSearch("my liked songs", null) }
        play("by voice: road trip", "Africa", listOf(songs[3], songs[0], songs[4]).map { it.title }) { playFromSearch("road trip", null) }
        // Sound, not just a title: an episode comes from an ordinary web server.
        val daily = tree.getJSONObject(tree.length() - 1).getJSONArray("rows").getJSONObject(0)
        play("the half-heard episode", daily.getString("title"), null) { playFromMediaId(daily.getString("id"), null) }
        val heard = withTimeoutOrNull(30_000) {
            while (controller.playbackState?.state != PlaybackState.STATE_PLAYING) delay(200)
            delay(4_000)
            controller.playbackState?.position ?: 0
        }
        Log.i(TAG, "the episode is at ${heard?.div(1000)} s, started from 60 s")
        if (heard == null || heard < 60_000) problems += "the episode did not carry on: $heard"
        val actions = controller.playbackState?.customActions.orEmpty().map { it.name.toString() }
        Log.i(TAG, "buttons: $actions")
        if (actions.size < 3) problems += "the car shows only these buttons: $actions"
        controller.transportControls.pause()
        withContext(Dispatchers.Main) { browser.disconnect() }
        problems.forEach { Log.e(TAG, "PROBLEM $it") }
        assertEquals(emptyList<String>(), problems)
    }

    private companion object {
        const val TAG = "CarWalk"
    }
}
