package com.ivor.ivormusic.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.ivor.ivormusic.data.NowPlayingShape
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Choosing between the circle and the bar in Settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h890dp-xhdpi", application = android.app.Application::class)
class NowPlayingChoiceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun `one tap makes it a bar and one more a circle`() {
        var chosen by mutableStateOf(NowPlayingShape.CIRCLE)
        compose.setContent { NowPlayingShapeChoice(chosen, standardBar = false) { chosen = it } }
        compose.onNodeWithText("Circle").assertIsSelected()
        compose.onNodeWithText("Bar").assertIsNotSelected().performClick()
        assertEquals(NowPlayingShape.BAR, chosen)
        compose.onNodeWithText("Bar").assertIsSelected()
        compose.onNodeWithText("Circle").performClick()
        assertEquals(NowPlayingShape.CIRCLE, chosen)
    }

    @Test fun `with the standard bar it explains rather than offers`() {
        compose.setContent { NowPlayingShapeChoice(NowPlayingShape.CIRCLE, standardBar = true) {} }
        compose.onNodeWithText("Circle").assertDoesNotExist()
        compose.onNodeWithText("With the standard navigation bar, the song is always a bar above it.").assertExists()
    }
}
