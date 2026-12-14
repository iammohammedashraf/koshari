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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.platform.testTag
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
import org.robolectric.annotation.GraphicsMode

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
        val press = PressInteraction.Press(Offset.Zero)
        rule.runOnIdle { runBlocking { source.emit(press) } }
        rule.waitForIdle()
        assertEquals(Motion.PressScale, scale, 0.0001f)
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Release(press)) } }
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

    /**
     * 294 gap 4: the scale used to be read from a source the test created, which nothing ever emits
     * into, so it stayed 1f whatever the control did. The claim is that an ordinary control keeps its
     * full size under a press, so this holds the press and measures what the control actually draws.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun anOrdinaryControlIsStillClickableAndKeepsItsFullSize() {
        var clicks = 0
        rule.setContent {
            Box(Modifier.size(160.dp).ordinaryPressSource(onClick = { clicks++ }).testTag("ordinary"))
        }

        val before = rule.onNodeWithTag("ordinary").captureToImage().width
        rule.onNodeWithTag("ordinary").performTouchInput { down(center) }
        rule.waitForIdle()
        val during = rule.onNodeWithTag("ordinary").captureToImage().width
        rule.onNodeWithTag("ordinary").performTouchInput { up() }
        rule.waitForIdle()

        rule.runOnIdle { assertEquals(1, clicks) }
        assertEquals(
            "an ordinary control must not shrink under a press: it drew $before px before and $during px during",
            before,
            during,
        )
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
    fun underReducedMotionThePressedStateIsAppliedWithoutInterpolation() {
        val source = MutableInteractionSource()
        var scale = 1f
        val seen = mutableListOf<Float>()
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
        // One frame for the press to reach the state, so the samples below start at the first frame
        // the pressed state could be drawn on. What is asserted is that no frame between the press
        // and the pressed scale carries a value in between, which is the interpolation itself.
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        repeat(4) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            seen += scale
        }
        // 294 gap 5: "every value is either 1.0 or 0.97" is satisfied by [1, 1, 1, 0.97], which is the
        // interpolation this test exists to rule out. What separates a snap from an animation is what
        // happens once the press has been observed: a snap goes straight to the pressed scale, an
        // animation passes through values in between.
        assertTrue("frames must be observed, saw $seen", seen.isNotEmpty())
        assertEquals(
            "the first frame after the press must already be the pressed scale, saw $seen",
            Motion.PressScale,
            seen.first(),
            0.0001f,
        )
        assertTrue(
            "no interpolated frame: every observed frame is ${Motion.PressScale}, saw $seen",
            seen.all { it == Motion.PressScale },
        )
        assertEquals(Motion.PressScale, scale, 0.0001f)
    }

    @Test
    fun withMotionOnThePressedStateIsInterpolatedOverFrames() {
        val source = MutableInteractionSource()
        var scale = 1f
        val seen = mutableListOf<Float>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides false) {
                scale = rememberPressScale(interactionSource = source).value
                Box(Modifier.size(48.dp))
            }
        }
        rule.waitForIdle()
        rule.runOnIdle { runBlocking { source.emit(PressInteraction.Press(Offset.Zero)) } }
        repeat(4) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            seen += scale
        }
        // The same sampling that shows no intermediate frame under reduced motion shows several here,
        // so the reduced-motion assertion is about the snap and not about nothing animating.
        assertTrue(
            "expected an interpolated frame, saw $seen",
            seen.any { it < 1f && it > Motion.PressScale },
        )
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
