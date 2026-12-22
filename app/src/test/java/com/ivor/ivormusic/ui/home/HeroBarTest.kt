package com.ivor.ivormusic.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The playing song's block closes into the top bar, and never rests part way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h690dp-xhdpi", application = android.app.Application::class)
class HeroBarTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var list: LazyListState
    private lateinit var collapse: HeroCollapse

    private fun page() {
        compose.setContent {
            list = rememberLazyListState()
            collapse = rememberHeroCollapse(list, 24.dp)
            val fling = rememberHeroFling(collapse)
            Box(Modifier.fillMaxSize().testTag("page")) {
                LazyColumn(Modifier.fillMaxSize(), state = list, flingBehavior = fling) {
                    item(key = LISTEN_HERO_KEY) { Spacer(Modifier.fillMaxWidth().height(440.dp)) }
                    items(40) { Spacer(Modifier.fillMaxWidth().height(80.dp)) }
                }
                HeroBar(collapse, fling)
            }
        }
        compose.waitForIdle()
    }

    /** Drags the page by [dp] over [millis]; negative is up. Slow enough, it lets go at rest. */
    private fun drag(from: Float, dp: Float, millis: Long) {
        compose.onNodeWithTag("page").performTouchInput {
            swipe(Offset(centerX, from * density), Offset(centerX, (from + dp) * density), millis)
        }
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
    }

    private fun assertClosed() {
        assertEquals("the block's foot is at the bar's", 0f, collapse.room, 1.5f)
        assertEquals(0, list.firstVisibleItemIndex)
        assertEquals(1f, collapse.name, 0.05f)
        assertEquals(0f, collapse.contents, 0f)
    }

    private fun assertOpen() {
        assertTrue(list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= 1)
        assertEquals(0f, collapse.name, 0f)
        assertEquals(1f, collapse.contents, 0f)
    }

    @Test
    fun opensAsTheBlock() {
        page()
        assertOpen()
    }

    @Test
    fun aShortDragSpringsBackOpen() {
        page()
        drag(600f, -100f, 2_000)
        assertOpen()
    }

    @Test
    fun aLongerDragClosesIntoTheBar() {
        page()
        drag(600f, -260f, 2_000)
        assertClosed()
    }

    @Test
    fun aPullOnTheBarOpensIt() {
        page()
        drag(600f, -260f, 2_000)
        assertClosed()
        drag(50f, 330f, 2_000)
        assertOpen()
    }

    @Test
    fun aLongFlingPassesTheBlock() {
        page()
        drag(650f, -500f, 90)
        assertTrue(list.firstVisibleItemIndex > 0)
        assertFalse(collapse.partWay)
        assertEquals(1f, collapse.name, 0f)
    }

    @Test
    fun theRestIsAFlickOrTheNearerEnd() {
        assertEquals(400f, heroRest(at = 20f, range = 400f, velocity = 900f, flick = 300f), 0f)
        assertEquals(0f, heroRest(at = 390f, range = 400f, velocity = -900f, flick = 300f), 0f)
        assertEquals(0f, heroRest(at = 120f, range = 400f, velocity = 10f, flick = 300f), 0f)
        assertEquals(400f, heroRest(at = 200f, range = 400f, velocity = 0f, flick = 300f), 0f)
        assertFalse(heroPartWay(0f, 400f))
        assertFalse(heroPartWay(400f, 400f))
        assertFalse(heroPartWay(10f, 0f))
        assertTrue(heroPartWay(200f, 400f))
    }
}
