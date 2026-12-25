package com.ivor.ivormusic.service

import android.content.ComponentName
import android.content.Context
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.AiDjTrack
import com.ivor.ivormusic.data.AudioProfiler
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.EpisodeProgressRepository
import com.ivor.ivormusic.data.LikedSongsRepository
import com.ivor.ivormusic.data.PlayHistoryEntry
import com.ivor.ivormusic.data.PlaylistRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.data.crate.BlockDataSource
import com.ivor.ivormusic.data.crate.CrateDj
import com.ivor.ivormusic.data.crate.CrateFiller
import com.ivor.ivormusic.data.crate.CrateStore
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

    /**
     * The DJ on a phone with no AI key, timed (tools/phone_walk.py): what each
     * button answers in the first minute, then the background run that finds
     * songs and listens for their tempo, then the same buttons again.
     */
    @Test fun fillTheDj() = runBlocking {
        val dj = CrateDj(context)
        val filler = CrateFiller(context)
        assertTrue("this phone has no key", AiDjRepository(context).getApiKey().isBlank())
        val problems = mutableListOf<String>()
        suspend fun ask(whenever: String) {
            for (steer in DjSteer.entries) {
                val from = SystemClock.elapsedRealtime()
                val turn = dj.turn(steer, songs[3], setOf(songs[3].id))
                val took = SystemClock.elapsedRealtime() - from
                Log.i(DJ_TAG, "$whenever, $steer from ${songs[3].title}: ${turn?.tracks?.size ?: "no"} songs in $took ms, ${turn?.bpm} BPM")
                turn?.tracks?.take(8)?.forEach { Log.i(DJ_TAG, "      ${it.song.title} - ${it.song.artist}") }
                if (took > 1_500) problems += "$whenever, $steer took $took ms"
                if (turn == null && whenever == "filled") problems += "$steer had no answer"
            }
        }
        val known = filler.refreshKnown()
        Log.i(DJ_TAG, "to begin with: ${known.songs.size} songs, ${known.fresh} new, ${known.paced} with a tempo")
        ask("empty")
        val from = SystemClock.elapsedRealtime()
        filler.run(budgetMs = 150_000L, askAi = true, newSet = true)
        val full = CrateStore(context).current()
        Log.i(DJ_TAG, "filled in ${(SystemClock.elapsedRealtime() - from) / 1000} s: ${full.songs.size} songs, ${full.fresh} new, ${full.paced} with a tempo, " +
            "${full.songs.count { it.pace != null }} with a pace, ${full.crate.ready.size} sets waiting")
        full.songs.filter { it.entry.measured?.bpm != null }.take(20).forEach {
            Log.i(DJ_TAG, "      ${it.entry.measured?.bpm?.toInt()} BPM, energy ${"%.2f".format(it.entry.measured?.energy ?: -1f)}: ${it.entry.song.title} - ${it.entry.song.artist}")
        }
        if (full.fresh < 20) problems += "only ${full.fresh} new songs were found"
        ask("filled")
        val began = SystemClock.elapsedRealtime()
        val set = dj.nextSet()
        Log.i(DJ_TAG, "a set, ${set?.title}: ${set?.tracks?.size ?: "no"} songs in ${SystemClock.elapsedRealtime() - began} ms")
        set?.tracks?.take(12)?.forEach { track ->
            track.djLine?.let { Log.i(DJ_TAG, "      \"$it\"") }
            Log.i(DJ_TAG, "      ${track.song.title} - ${track.song.artist}")
        }
        if (set == null) problems += "no set"
        CrateStore.writePending()
        problems.forEach { Log.e(DJ_TAG, "PROBLEM $it") }
        assertEquals(emptyList<String>(), problems)
    }

    /**
     * Tempo as the phone's own decoder hears it: two drum loops whose tempo is
     * known, and songs read from an ordinary web server a block at a time, the
     * way one nobody has played is.
     */
    @Test fun measureTempos() = runBlocking {
        val problems = mutableListOf<String>()
        for (bpm in listOf(92, 128)) {
            val file = File(context.cacheDir, "beat_$bpm.wav").apply { writeBytes(drums(bpm)) }
            val from = SystemClock.elapsedRealtime()
            val pace = AudioProfiler.measurePace("beat$bpm", context, Uri.fromFile(file), 60_000L)
            Log.i(DJ_TAG, "drums at $bpm: heard ${pace?.bpm}, sure ${pace?.sure}, energy ${pace?.energy}, in ${SystemClock.elapsedRealtime() - from} ms")
            if (pace?.bpm == null || kotlin.math.abs(pace.bpm!! - bpm) > 3f) problems += "drums at $bpm were heard at ${pace?.bpm}"
        }
        for (n in 1..4) {
            val uri = Uri.parse("https://www.soundhelix.com/examples/mp3/SoundHelix-Song-$n.mp3")
            val bytes = withContext(Dispatchers.IO) {
                val asked = java.net.URL(uri.toString()).openConnection() as java.net.HttpURLConnection
                asked.requestMethod = "HEAD"
                asked.contentLengthLong.also { asked.disconnect() }
            }
            val from = SystemClock.elapsedRealtime()
            val pace = AudioProfiler.measurePace(
                "helix$n", context, uri, 360_000L,
                data = BlockDataSource(androidx.media3.datasource.DefaultHttpDataSource.Factory(), uri, "helix$n", bytes),
            )
            Log.i(DJ_TAG, "web song $n, $bytes bytes: ${pace?.bpm} BPM, sure ${pace?.sure}, energy ${pace?.energy}, in ${SystemClock.elapsedRealtime() - from} ms")
            if (pace == null) problems += "web song $n was not read"
        }
        problems.forEach { Log.e(DJ_TAG, "PROBLEM $it") }
        assertEquals(emptyList<String>(), problems)
    }

    /** A minute of kick, snare and hats at [bpm], as a WAV file. */
    private fun drums(bpm: Int): ByteArray {
        val rate = 44_100
        val random = java.util.Random(7)
        val beat = rate * 60 / bpm
        val out = java.nio.ByteBuffer.allocate(44 + rate * 60 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + rate * 60 * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(rate * 60 * 2)
        for (at in 0 until rate * 60) {
            val since = (at % beat) / rate.toDouble()
            val hat = (at % (beat / 2)) / rate.toDouble()
            val kick = if ((at / beat) % 2 == 0) kotlin.math.sin(2 * Math.PI * 58 * since) * kotlin.math.exp(-since * 14) else 0.0
            val snare = if ((at / beat) % 2 == 1) (random.nextDouble() * 2 - 1) * kotlin.math.exp(-since * 22) * 0.7 else 0.0
            out.putShort(((kick + snare + (random.nextDouble() * 2 - 1) * kotlin.math.exp(-hat * 90) * 0.18) * 20_000).toInt().coerceIn(-32_000, 32_000).toShort())
        }
        return out.array()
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
        const val DJ_TAG = "CrateWalk"
    }
}
