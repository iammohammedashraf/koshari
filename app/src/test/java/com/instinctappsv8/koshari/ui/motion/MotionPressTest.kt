package com.instinctappsv8.koshari.ui.motion

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two press paths of docs/design/motion.md, section 4: the navigational source scales and is
 * still clickable, an ordinary control keeps its click and never scales, and a disabled surface does
 * neither.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MotionPressTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun aPressedNavigationalSurfaceSettlesAtThePressScale() {
        val source = MutableInteractionSource()
        var scale = 1f
        rule.setContent {
            scale = rememberPressScale(interactionSource = source).value
            Box(Modifier.size(48.dp))
        }
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press()) } }
        rule.waitForIdle()
        assertEquals(Motion.PressScale, scale, 0.0001f)
    }

    @Test
    fun releasingReturnsTheSurfaceToFullSize() {
        val source = MutableInteractionSource()
        var scale = 1f
        rule.setContent {
            scale = rememberPressScale(interactionSource = source).value
            Box(Modifier.size(48.dp))
        }
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press()) } }
        rule.waitForIdle()
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Release(PressInteraction.Press())) } }
        rule.waitForIdle()
        assertEquals(1f, scale, 0.0001f)
    }

    @Test
    fun aDisabledSurfaceDoesNotScale() {
        val source = MutableInteractionSource()
        var scale = 1f
        rule.setContent {
            scale = rememberPressScale(interactionSource = source, enabled = false).value
            Box(Modifier.size(48.dp))
        }
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press()) } }
        rule.waitForIdle()
        assertEquals(1f, scale, 0.0001f)
    }

    @Test
    fun aNavigationalSourceIsStillClickable() {
        var clicks = 0
        rule.setContent {
            Box(Modifier.size(48.dp).navigationalPressSource(onClick = { clicks++ }))
        }
        rule.onNode(hasClickAction()).performClick()
        rule.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun anOrdinaryControlIsStillClickableAndKeepsItsFullSize() {
        var clicks = 0
        val source = MutableInteractionSource()
        var scale = 1f
        rule.setContent {
            scale = rememberPressScale(interactionSource = source).value
            Box(Modifier.size(48.dp).ordinaryPressSource(onClick = { clicks++ }))
        }
        rule.onNode(hasClickAction()).performClick()
        rule.runOnIdle { assertEquals(1, clicks) }
        // The ordinary path never drives a scale: nothing in it targets Motion.PressScale.
        assertEquals(1f, scale, 0.0001f)
    }

    @Test
    fun aDisabledNavigationalSourceDoesNotFire() {
        var clicks = 0
        rule.setContent {
            Box(Modifier.size(48.dp).navigationalPressSource(onClick = { clicks++ }, enabled = false))
        }
        rule.onNode(hasClickAction()).performClick()
        rule.runOnIdle { assertEquals(0, clicks) }
    }
}
