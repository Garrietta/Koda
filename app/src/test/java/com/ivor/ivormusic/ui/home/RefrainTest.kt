package com.ivor.ivormusic.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.HomeLayout
import com.ivor.ivormusic.data.NowPlayingShape
import com.ivor.ivormusic.ui.player.MINI_PLAYER_SIDE_MARGIN
import com.ivor.ivormusic.data.MusicQueueItem
import com.ivor.ivormusic.data.NavTabLabels
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.ui.components.MiniSkipCarousel
import com.ivor.ivormusic.ui.components.miniSkipGesture
import com.ivor.ivormusic.ui.components.rememberMiniSkipState
import com.ivor.ivormusic.ui.components.rememberNavBarScrubState
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Refrain layout: the circle, what holding it does, and the deck of what comes next. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h890dp-xhdpi", application = android.app.Application::class)
class RefrainTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun song(id: String) = Song.fromYouTube(id, "Song $id", "Artist $id", "", 200_000L, null)
    private fun row(id: String) = MusicQueueItem(id = "row-$id", song = song(id))

    @Test fun `a thumb pointed at a petal has it, however far it went`() {
        for (standing in listOf(false, true)) for (petal in RefrainPetal.entries) for (far in listOf(45f, 128f, 600f)) {
            val angle = Math.toRadians(petalAngle(petal.ordinal, standing).toDouble())
            assertEquals(petal, petalAt((cos(angle) * far).toFloat(), (sin(angle) * far).toFloat(), 40f, standing))
        }
    }

    @Test fun `a thumb that has not moved, or points away, has none`() {
        assertNull(petalAt(0f, -30f, 40f, standing = false))
        assertNull(petalAt(0f, 120f, 40f, standing = false))
        assertNull(petalAt(120f, 60f, 40f, standing = false))
        assertNull(petalAt(-120f, 0f, 40f, standing = true))
        assertNull(petalAt(0f, 0f, 40f, standing = true))
    }

    @Test fun `the fan gives what was chosen only when the finger lifts`() {
        val fan = RefrainFanState()
        fan.start()
        assertTrue(fan.move(RefrainPetal.LIKE))
        assertFalse("the same petal ticks once", fan.move(RefrainPetal.LIKE))
        assertEquals(RefrainPetal.LIKE, fan.end(lifted = true))
        fan.start()
        assertNull("a new hold starts with nothing", fan.end(lifted = true))
        fan.start()
        fan.move(RefrainPetal.MORE)
        assertNull("taken away, not let go", fan.end(lifted = false))
    }

    @Test fun `the deck moves up without a jump`() {
        var last = deckPlace(0f)
        assertEquals(DeckPlace(0f, 1f, 1f), last)
        var at = 0f
        while (at < 3f) {
            at += 0.05f
            val now = deckPlace(at)
            assertTrue("further back is smaller and further along", now.scale <= last.scale && now.x >= last.x)
            assertTrue("no jump at $at", now.x - last.x < 0.04f)
            last = now
        }
        assertEquals("behind the last one shown", 0f, deckPlace(9f).alpha, 0f)
    }

    @Test fun `holding opens the fan and never also taps`() {
        var taps = 0
        val seen = mutableListOf<String>()
        compose.setContent {
            Box(
                Modifier.size(100.dp).testTag("circle")
                    .refrainHold(true, { seen += "hold" }, { seen += "move" }, { seen += "end $it" })
                    .clickable { taps++ },
            )
        }
        compose.onNodeWithTag("circle").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(1, taps)
        assertEquals(emptyList<String>(), seen)

        compose.onNodeWithTag("circle").performTouchInput {
            down(center)
            advanceEventTime(500)
            moveBy(Offset(0f, -60f))
            up()
        }
        compose.waitForIdle()
        assertEquals("hold", seen.first())
        assertEquals("end true", seen.last())
        assertTrue("move" in seen)
        assertEquals("the hold is not a tap", 1, taps)
    }

    @Test fun `a push of forty dp skips from the circle, slowly, and a nudge does not`() {
        val asked = mutableListOf<String>()
        compose.setContent {
            val skip = rememberMiniSkipState("now", "after", "before", { asked += "next" }, { asked += "previous" })
            skip.standsAlone = { true }
            Box(
                Modifier.size(REFRAIN_CIRCLE).testTag("circle")
                    .refrainHold(true, { asked += "hold" }, {}, {})
                    .miniSkipGesture(skip),
            ) {
                MiniSkipCarousel(
                    // The row keeps the full bar's width inside the circle, as it does in the app.
                    state = skip, modifier = Modifier.requiredSize(400.dp, 52.dp), previousLabel = "", nextLabel = "",
                    previous = "before", next = "after", neighbour = { Box(Modifier.size(52.dp)) },
                ) { Box(Modifier.size(52.dp).clickable { asked += "tap" }) }
            }
        }
        // Unfolded there are 50dp between the circle's middle and the edge of
        // the screen, so this is about as far as a push toward it can go.
        fun push(dp: Int) {
            compose.onNodeWithTag("circle").performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(dp.dp.toPx() / 10, 0f), delayMillis = 30) }
                up()
            }
            compose.waitForIdle()
        }
        push(-20)
        assertEquals(emptyList<String>(), asked)
        push(-40)
        assertEquals(listOf("next"), asked)
        compose.mainClock.advanceTimeBy(4_000)
        push(40)
        assertEquals(listOf("next", "previous"), asked)
    }

    private var played: String? = null
    private var steered: DjSteer? = null
    private var undone = 0
    private var next by mutableStateOf(listOf("a", "b", "c", "d", "e").map(::row))
    private var playing by mutableStateOf<Song?>(null)
    private var trouble by mutableStateOf<String?>(null)
    private var turned by mutableStateOf<com.ivor.ivormusic.ui.player.PlayerViewModel.DjTurned?>(null)

    private fun stage(named: Boolean = true, panel: Boolean = false) = compose.setContent {
        NextStage(
            song = playing, next = next, liked = false, steers = STEERS, steering = null, trouble = trouble, turned = turned,
            recent = song("last"), likedSongs = listOf(song("l1"), song("l2")),
            onPlay = { played = it.song.id }, onTakeOut = { out -> next = next.filterNot { it.id == out.id } }, onPutBack = { undone++ },
            onSteer = { steered = it }, onLike = {}, onPlayRecent = { played = it.id }, onShuffleLiked = { played = "shuffled" },
            onOpenPlayer = {}, onOpenQueue = { played = "queue" }, onOpenDj = { played = "dj" },
            topInset = 24.dp, panel = panel, topBar = {}, named = named,
            modifier = if (panel) androidx.compose.ui.Modifier.width(341.dp).height(860.dp) else androidx.compose.ui.Modifier,
        )
    }

    @Test fun `tapping a card plays it and flicking it takes it out`() {
        playing = song("now")
        stage()
        compose.onNodeWithText("Song now").assertExists()
        compose.onNodeWithContentDescription("Play Song a by Artist a").performClick()
        assertEquals("a", played)
        compose.onNodeWithContentDescription("Play Song a by Artist a").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf("b", "c", "d", "e"), next.map { it.song.id })
        compose.onNodeWithText("Undo").performClick()
        assertEquals(1, undone)
    }

    @Test fun `a flick that starts on the very edge of the card at the back is the same flick`() {
        playing = song("now")
        stage()
        compose.onNodeWithContentDescription("Play Song c by Artist c").performTouchInput { swipeLeft(startX = right - 2f, endX = right - 400f) }
        compose.waitForIdle()
        assertEquals("nothing was played", null, played)
        assertEquals(listOf("b", "c", "d", "e"), next.map { it.song.id })
    }

    @Test fun `a short pull leaves the queue alone`() {
        playing = song("now")
        stage()
        compose.onNodeWithContentDescription("Play Song a by Artist a").performTouchInput { swipeLeft(startX = 300f, endX = 220f, durationMillis = 300) }
        compose.waitForIdle()
        assertEquals(5, next.size)
    }

    @Test fun `every way to turn the music is there for everybody`() {
        playing = song("now")
        stage()
        for ((words, steer) in listOf(
            "More like this" to DjSteer.MORE_LIKE_THIS, "Something new" to DjSteer.SURPRISE, "Slower" to DjSteer.SLOWER, "Faster" to DjSteer.FASTER,
        )) {
            compose.onNodeWithText(words).performScrollTo().performClick()
            assertEquals(steer, steered)
        }
    }

    @Test fun `unfolded, all four stand where they can be seen`() {
        playing = song("now")
        stage(panel = true)
        for (words in listOf("More like this", "Something new", "Slower", "Faster")) compose.onNodeWithText(words).assertIsDisplayed()
        compose.onNodeWithText("Faster").performClick()
        assertEquals(DjSteer.FASTER, steered)
    }

    @Test fun `a turn is said for a moment and then the page goes back to what is next`() {
        playing = song("now")
        stage()
        compose.onNodeWithText("Next").assertExists()
        turned = com.ivor.ivormusic.ui.player.PlayerViewModel.DjTurned(DjSteer.SLOWER, 84, 1)
        compose.waitForIdle()
        compose.onNodeWithText("Slower, around 84 BPM").assertExists()
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        compose.onNodeWithText("Next").assertExists()
        // One nobody knows the tempo of says no number.
        turned = com.ivor.ivormusic.ui.player.PlayerViewModel.DjTurned(DjSteer.FASTER, null, 2)
        compose.waitForIdle()
        compose.onNodeWithText("Faster from here").assertExists()
    }

    @Test fun `when there is no answer the page says why`() {
        playing = song("now")
        trouble = "Still learning how fast your songs are."
        stage()
        compose.onNodeWithText("Still learning how fast your songs are.").assertExists()
    }

    @Test fun `the end of the queue offers a way on`() {
        playing = song("now")
        next = emptyList()
        stage()
        compose.onNodeWithText("Keep it going").performClick()
        assertEquals(DjSteer.MORE_LIKE_THIS, steered)
    }

    @Test fun `where the bar has the song's name, the page does not say it again`() {
        playing = song("now")
        stage(named = false)
        compose.onNodeWithText("Song now").assertDoesNotExist()
        compose.onNodeWithText("Next").assertExists()
        compose.onNodeWithText("5 songs").performClick()
        assertEquals("queue", played)
        // Everything else is the same block.
        compose.onNodeWithContentDescription("Play Song a by Artist a").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithText("Song a taken out").assertExists()
    }

    @Test fun `beside a rail the bar stands inside Home's block, and centred on it`() {
        for (window in listOf(700.dp, 828.dp, 1280.dp)) for (rail in listOf(88.dp, 96.dp)) {
            val page = window - rail
            val seat = songSeat(window, pageStart = rail, pageEnd = 0.dp)!!
            // What the collapsed player makes of the room it is given.
            val left = seat.start + MINI_PLAYER_SIDE_MARGIN
            val right = window - seat.end - MINI_PLAYER_SIDE_MARGIN
            val block = rail + HERO_PANEL_MARGIN
            val before = left - block
            val after = block + heroPanelWidth(page) - right
            assertTrue("inside on the left at $window", before > 0.dp)
            assertEquals("as far from either side at $window", before.value, after.value, 0.01f)
            assertEquals("and from the foot", before.value, (seat.bottom - HERO_PANEL_MARGIN).value, 0.01f)
        }
        assertNull("no block at the side to stand in", songSeat(620.dp, pageStart = 88.dp, pageEnd = 0.dp))
    }

    @Test fun `the queue in the block ends above the song standing in it`() {
        // From the block's foot: what is kept clear, against the top of the bar.
        assertTrue(HERO_SEAT_ROOM + HERO_FOOT > songSeat(828.dp, 88.dp, 0.dp)!!.bottom - HERO_PANEL_MARGIN + REFRAIN_CIRCLE)
    }

    @Test fun `the song is a circle until a bar is asked for`() {
        assertEquals(NowPlayingShape.CIRCLE, NowPlayingShape.fromId(null))
        assertEquals(NowPlayingShape.CIRCLE, NowPlayingShape.fromId("something newer"))
        assertEquals(NowPlayingShape.BAR, NowPlayingShape.fromId("bar"))
    }

    @Test fun `nothing playing is three ways to start`() {
        stage()
        compose.onNodeWithText("Carry on with Song last").performClick()
        assertEquals("last", played)
        compose.onNodeWithText("Your DJ").performClick()
        assertEquals("dj", played)
        compose.onNodeWithText("Shuffle Liked Songs").performClick()
        assertEquals("shuffled", played)
    }

    @Test fun `the dock leaves its middle for the circle`() {
        var selected = -1
        var started = false
        var hasSong by mutableStateOf(true)
        compose.setContent {
            RefrainDock(
                tabs = listOf("One", "Two", "Three", "Four").mapIndexed { id, label -> HomeNavTab(id, label, Icons.Rounded.Home, Icons.Rounded.Home) },
                selectedTab = 0, scrub = rememberNavBarScrubState(listOf(0, 1, 2, 3), {}, {}), labels = NavTabLabels.AUTO,
                hasSong = hasSong, onStart = { started = true }, onSelect = { selected = it }, modifier = Modifier.testTag("dock"),
            )
        }
        val dock = compose.onNodeWithTag("dock").getUnclippedBoundsInRoot()
        val middle = (dock.left + dock.right) / 2
        assertTrue(compose.onNodeWithText("Two").getUnclippedBoundsInRoot().right <= middle - REFRAIN_CIRCLE / 2)
        assertTrue(compose.onNodeWithText("Three").getUnclippedBoundsInRoot().left >= middle + REFRAIN_CIRCLE / 2)
        compose.onNodeWithText("Three").performClick()
        assertEquals(2, selected)
        compose.onNodeWithContentDescription("Start playing").assertDoesNotExist()
        hasSong = false
        compose.onNodeWithContentDescription("Start playing").performClick()
        assertTrue(started)
    }

    @Test fun `an unknown or missing layout is the new one and a chosen one stands`() {
        assertEquals(HomeLayout.REFRAIN, HomeLayout.fromId(null))
        assertEquals(HomeLayout.LISTEN, HomeLayout.fromId("listen"))
        assertEquals(HomeLayout.TILES, HomeLayout.fromId("tiles"))
    }
}
