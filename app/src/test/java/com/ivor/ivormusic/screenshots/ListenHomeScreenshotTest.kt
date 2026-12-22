package com.ivor.ivormusic.screenshots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjTrack
import com.ivor.ivormusic.data.DjBalance
import com.ivor.ivormusic.data.DjNow
import com.ivor.ivormusic.data.DjPastSet
import com.ivor.ivormusic.data.DjTalk
import com.ivor.ivormusic.data.DjUpcoming
import com.ivor.ivormusic.data.NavTabLabels
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.ui.components.rememberNavBarScrubState
import com.ivor.ivormusic.ui.home.ConnectedTabs
import com.ivor.ivormusic.ui.home.HeroCard
import com.ivor.ivormusic.ui.home.HomeNavTab
import com.ivor.ivormusic.ui.home.ListenDjPage
import com.ivor.ivormusic.ui.home.ListenHero
import com.ivor.ivormusic.ui.home.PlayerNavBar
import com.ivor.ivormusic.ui.home.SongListRow
import com.ivor.ivormusic.ui.home.SpotlightSectionHeader
import com.ivor.ivormusic.ui.library.LibraryTiles
import com.ivor.ivormusic.ui.theme.DYNAMIC_PALETTE_ID
import com.ivor.ivormusic.ui.theme.IvorMusicTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws the Listen now layout on the JVM, at the size of a folded phone's
 * outer screen, in the colors of a few covers. See [BlocksHomeScreenshotTest]
 * for how to run it; the covers themselves are placeholders here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h690dp-xhdpi", application = android.app.Application::class)
class ListenHomeScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val rust = Color(0xFFC64D31)
    private val blue = Color(0xFF3A66E3)
    private val green = Color(0xFF45A357)
    private val gold = Color(0xFFF2A928)
    private val grey = Color(0xFF777777)

    private fun song(index: Int, title: String = "Song number $index", artist: String = "Artist $index") =
        Song.fromYouTube("song$index", title, artist, "Album", 200_000L, null)

    private val cards = listOf(
        HeroCard("b", song(0), -1),
        HeroCard("n", song(1, "Low Sun", "Marigold Hour"), 0),
        HeroCard("1", song(2), 1),
        HeroCard("2", song(3), 2),
    )

    private fun shoot(name: String, seed: Color?, dark: Boolean, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IvorMusicTheme(darkTheme = dark, colorPalette = DYNAMIC_PALETTE_ID, artworkSeed = seed, artworkWholeApp = true) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Composable
    private fun Bar(selected: Int, player: Float) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            PlayerNavBar(
                tabs = listOf(
                    HomeNavTab(0, "Home", Icons.Rounded.Home, Icons.Rounded.Home),
                    HomeNavTab(1, "Search", Icons.Filled.Search, Icons.Filled.Search),
                    HomeNavTab(4, "DJ", Icons.Rounded.GraphicEq, Icons.Rounded.GraphicEq),
                    HomeNavTab(3, "Library", Icons.Filled.LibraryMusic, Icons.Filled.LibraryMusic),
                ),
                selectedTab = selected,
                scrub = rememberNavBarScrubState(listOf(0, 1, 4, 3), {}, {}),
                labels = NavTabLabels.AUTO,
                playerFraction = { player },
                onSelect = {},
                modifier = Modifier.padding(12.dp),
            )
        }
    }

    private fun home(name: String, seed: Color?, dark: Boolean, hasSong: Boolean = true, fromDj: Boolean = false) = shoot(name, seed, dark) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                ListenHero(
                    cards = if (hasSong) cards else cards.filter { it.distance >= 0 },
                    hasSong = hasSong,
                    isPlaying = hasSong,
                    isLoading = false,
                    liked = true,
                    fromDj = fromDj,
                    progress = { if (hasSong) 0.38f else 0f },
                    upNext = emptyList(),
                    onCard = {}, onToggle = {}, onNext = {}, onPrevious = {}, onLike = {}, onOpenPlayer = {}, onOpenDj = {},
                    topInset = 24.dp,
                    panel = false,
                    topBar = { Box(Modifier.fillMaxWidth().height(60.dp).padding(start = 20.dp), Alignment.CenterStart) { Text("Good evening") } },
                )
            }
            item { ConnectedTabs(listOf("All", "Music", "Podcasts", "New"), 0, {}, Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) }
            item { SpotlightSectionHeader(title = "Quick picks") }
            items(4) { SongListRow(song(it), it, 4) {} }
        }
        Bar(0, 0f)
    }

    @Test fun homeRust() = home("listen_home_rust", rust, dark = false)
    @Test fun homeBlueDark() = home("listen_home_blue_dark", blue, dark = true)
    @Test fun homeGoldFromDj() = home("listen_home_gold_dj", gold, dark = false, fromDj = true)
    @Test fun homeGrey() = home("listen_home_grey", grey, dark = false)
    @Test fun homeNothingPlaying() = home("listen_home_idle", green, dark = true, hasSong = false)

    private fun dj(name: String, seed: Color, dark: Boolean, playing: Boolean) = shoot(name, seed, dark) {
        val tracks = List(6) { AiDjTrack(song(it), if (it % 3 == 0) "Slowing it down with this one." else null) }
        ListenDjPage(
            playing = playing,
            isPlaying = playing,
            now = if (playing) DjNow(song(1), "Staying in the same mood, here's a slower one from Marigold Hour.", tracks.mapIndexed { i, t -> DjUpcoming("q$i", t.song, t.djLine) })
            else DjNow(null, null, emptyList()),
            today = AiDjMix("Midnight Drift", tracks),
            work = null,
            error = null,
            balance = DjBalance.BALANCED,
            talk = DjTalk.NORMAL,
            past = listOf(DjPastSet("Sunday, slow start", 1L, tracks)),
            onSteer = {}, onAsk = {}, onPlay = {}, onNewSet = {}, onUpcoming = {}, onPreview = { _, _ -> },
            onBalance = {}, onTalk = {}, onOpenSettings = {},
            contentPadding = PaddingValues(top = 24.dp, bottom = 160.dp),
            listState = rememberLazyListState(),
        )
        Bar(4, 1f)
    }

    @Test fun djPlaying() = dj("listen_dj_playing", blue, dark = false, playing = true)
    @Test fun djReady() = dj("listen_dj_ready", rust, dark = true, playing = false)

    @Test
    @Config(qualifiers = "w412dp-h1500dp-xhdpi")
    fun djWholePage() = dj("listen_dj_whole", green, dark = false, playing = true)

    @Test
    fun library() = shoot("listen_library", blue, dark = false) {
        Column(Modifier.padding(16.dp)) {
            LibraryTiles(614, 212, 9, 1840, {}, {}, {}, {})
        }
        Bar(3, 1f)
    }
}
