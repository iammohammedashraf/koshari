package com.instinctappsv8.koshari.ui.motion

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two press paths of docs/design/motion.md, section 4: the navigational source scales and is
 * still clickable, an ordinary control keeps its click and never scales, a disabled surface does
 * neither, a nested control inside a navigational card keeps its own click and semantics, and under
 * reduced motion the pressed state lands on the first frame instead of being interpolated.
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
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press(Offset.Zero)) } }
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
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press(Offset.Zero)) } }
        rule.waitForIdle()
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Release(PressInteraction.Press(Offset.Zero))) } }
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
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press(Offset.Zero)) } }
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

    @Test
    fun underReducedMotionThePressedStateLandsOnTheFirstFrame() {
        val source = MutableInteractionSource()
        var scale = 1f
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                scale = rememberPressScale(interactionSource = source).value
                Box(Modifier.size(48.dp))
            }
        }
        rule.waitForIdle()
        assertEquals(1f, scale, 0.0001f)
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press(Offset.Zero)) } }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        assertEquals(Motion.PressScale, scale, 0.0001f)
    }

    @Test
    fun withMotionOnThePressedStateIsInterpolatedOverFrames() {
        val source = MutableInteractionSource()
        var scale = 1f
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides false) {
                scale = rememberPressScale(interactionSource = source).value
                Box(Modifier.size(48.dp))
            }
        }
        rule.waitForIdle()
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press(Offset.Zero)) } }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        assertTrue("expected an interpolated scale, got $scale", scale < 1f && scale > Motion.PressScale)
    }

    @Test
    fun aNestedControlInsideANavigationalCardKeepsItsOwnClickAndSemantics() {
        var cardClicks = 0
        var controlClicks = 0
        rule.setContent {
            Column {
                Box(
                    Modifier
                        .size(width = 320.dp, height = 120.dp)
                        .navigationalPressSource(onClick = { cardClicks++ }, onClickLabel = "Open account"),
                ) {
                    Text(
                        text = "Archive",
                        modifier = Modifier.ordinaryPressSource(
                            onClick = { controlClicks++ },
                            onClickLabel = "Archive account",
                        ),
                    )
                }
            }
        }
        rule.onAllNodes(hasClickAction()).assertCountEquals(2)
        rule.onNodeWithText("Archive").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button),
        )
        rule.onNodeWithText("Archive").performClick()
        rule.runOnIdle {
            assertEquals(1, controlClicks)
            assertEquals("the card must not take the nested control's click", 0, cardClicks)
        }
    }
}
