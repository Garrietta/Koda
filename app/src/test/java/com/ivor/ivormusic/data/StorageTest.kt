package com.ivor.ivormusic.data

import android.content.Context
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the app keeps for the listener is written whole, and an edit never undoes another. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StorageTest {
    @get:Rule val folder = TemporaryFolder()
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun song(id: String) = Song.fromYouTube(id, "Song $id", "Artist", "", 1_000L, null)

    @Test fun `a file is replaced whole and leaves nothing beside it`() {
        val file = File(folder.root, "deep/list.json")
        file.replaceText("first")
        file.replaceText("second")
        assertEquals("second", file.readText())
        assertEquals(listOf("list.json"), file.parentFile!!.list()!!.toList())
    }

    @Test fun `a save that cannot finish leaves the last one`() {
        val file = File(folder.root, "list.json").apply { writeText("kept") }
        // What the new text is written to first is in the way, as a folder.
        File("${file.path}.part").mkdirs()
        assertTrue(runCatching { file.replaceText("lost") }.isFailure)
        assertEquals("kept", file.readText())
    }

    @Test fun `a file that makes no sense is kept to one side`() {
        val file = File(folder.root, "list.json").apply { writeText("[{\"id\":") }
        file.setAside("test")
        assertFalse(file.exists())
        assertEquals("[{\"id\":", File("${file.path}.damaged").readText())
    }

    @Test fun `an edit made through one copy survives an edit through another`() = runBlocking {
        val library = PlaylistRepository(context)
        val player = PlaylistRepository(context)
        val id = library.createPlaylist("Road trip", null)
        library.addSongsToPlaylist(id, listOf(song("a"), song("b")))
        player.addSongToPlaylist(id, song("c"))
        library.moveSongInPlaylist(id, 0, 1)
        assertEquals(listOf("b", "a", "c"), player.userPlaylists.value.single { it.id == id }.songs.map { it.id })
        // And on the disk, which is what the next launch opens.
        library.refreshPlaylists()
        assertEquals(listOf("b", "a", "c"), library.userPlaylists.value.single { it.id == id }.songs.map { it.id })
    }

    @Test fun `songs added at once are all there`() = runBlocking {
        val id = PlaylistRepository(context).createPlaylist("Busy", null)
        (1..20).map { n -> async(kotlinx.coroutines.Dispatchers.IO) { PlaylistRepository(context).addSongToPlaylist(id, song("s$n")) } }.awaitAll()
        assertEquals(20, PlaylistRepository(context).userPlaylists.value.single { it.id == id }.songs.size)
    }

    @Test fun `there is one settings object, and a change reaches whoever asked for it`() {
        val one = ThemePreferences(context)
        assertSame(one, ThemePreferences(context.applicationContext))
        val was = one.homeNavigation.value
        ThemePreferences(context).setHomeNavigation(was.copy(layout = HomeLayout.TILES))
        assertEquals(HomeLayout.TILES, one.homeNavigation.value.layout)
    }

    @Test fun `the old default layout gives way once and a later choice of it stands`() {
        context.getSharedPreferences("ivor_music_theme_prefs", Context.MODE_PRIVATE).edit().putString("home_layout", HomeLayout.LISTEN.id).commit()
        assertEquals(HomeLayout.REFRAIN, ThemePreferences(context).homeNavigation.value.layout)
        ThemePreferences(context).setHomeNavigation(HomeNavigationCustomization(layout = HomeLayout.LISTEN))
        assertEquals(HomeLayout.LISTEN, ThemePreferences(context).homeNavigation.value.layout)
    }

    @Test fun `the song's shape is kept, and changing the layout leaves it`() {
        val prefs = ThemePreferences(context)
        prefs.setHomeNavigation(prefs.homeNavigation.value.copy(nowPlaying = NowPlayingShape.BAR))
        assertEquals("bar", context.getSharedPreferences("ivor_music_theme_prefs", Context.MODE_PRIVATE).getString("refrain_now_playing", null))
        prefs.setHomeNavigation(prefs.homeNavigation.value.copy(layout = HomeLayout.TILES))
        assertEquals(NowPlayingShape.BAR, prefs.homeNavigation.value.nowPlaying)
    }

    @Test fun `tiles were always a choice and are left alone`() {
        context.getSharedPreferences("ivor_music_theme_prefs", Context.MODE_PRIVATE).edit().putString("home_layout", HomeLayout.TILES.id).commit()
        assertEquals(HomeLayout.TILES, ThemePreferences(context).homeNavigation.value.layout)
    }
}
