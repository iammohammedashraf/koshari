package com.instinctappsv8.koshari.ui.motion

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The host of docs/design/motion.md: it provides the scope and registry beneath it, and only there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MotionHostTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun contentUnderTheHostSeesTheScopeAndTheRegistry() {
        var scopeSeen = false
        var registrySeen: MotionBoundsRegistry? = null
        val registry = MotionBoundsRegistry()
        rule.setContent {
            MotionHost(registry = registry) {
                Probe { scope, reg -> scopeSeen = scope; registrySeen = reg }
            }
        }
        rule.runOnIdle {
            assertNotNull(registrySeen)
            assertSame(registry, registrySeen)
            assertTrue(scopeSeen)
        }
    }

    @Test
    fun contentOutsideAnyHostSeesNothing() {
        var scopeSeen = true
        var registrySeen: MotionBoundsRegistry? = MotionBoundsRegistry()
        rule.setContent { Probe { scope, reg -> scopeSeen = scope; registrySeen = reg } }
        rule.runOnIdle {
            assertFalse(scopeSeen)
            assertNull(registrySeen)
        }
    }

    @Test
    fun requiringTheScopeOutsideAHostFailsLoudly() {
        var failure: Throwable? = null
        rule.setContent {
            try { requireMotionSharedTransitionScope() } catch (t: IllegalStateException) { failure = t }
            Box { }
        }
        rule.runOnIdle { assertNotNull(failure) }
    }

    @Composable
    private fun Probe(report: (Boolean, MotionBoundsRegistry?) -> Unit) {
        report(LocalMotionSharedTransitionScope.current != null, LocalMotionBoundsRegistry.current)
    }
}
