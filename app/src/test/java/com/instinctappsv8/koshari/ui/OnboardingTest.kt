package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.settings.LanguageChoice
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import com.instinctappsv8.koshari.settings.ThemeChoice
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-125: the first run. The two choices it offers have to be the ones the app then uses, and the
 * only way out has to be the button that records the run as done, so a user who closes the app
 * mid-onboarding sees it again rather than landing in a half-configured state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class OnboardingTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun store() = PrefsSettingsStore(ctx, "test-" + UUID.randomUUID())

    private fun render(s: PrefsSettingsStore) {
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    OnboardingScreen(settingsStore = s, onStart = {})
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun the_first_run_offers_the_language_and_the_theme() {
        val s = store()
        render(s)
        rule.onNodeWithText(ctx.getString(R.string.onboarding_title)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.onboarding_language)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.onboarding_theme)).assertExists()
        assertFalse("nothing may mark onboarding done before the button", s.settings.value.onboardingDone)
    }

    @Test
    fun choosing_a_language_and_a_theme_then_starting_records_all_three() {
        val s = store()
        render(s)
        rule.onNodeWithText(ctx.getString(R.string.language_english)).performScrollTo().performClick()
        rule.onNodeWithText(ctx.getString(R.string.theme_dark)).performScrollTo().performClick()
        rule.onNodeWithText(ctx.getString(R.string.onboarding_start)).performScrollTo().performClick()
        rule.waitForIdle()

        val saved = s.settings.value
        assertEquals(LanguageChoice.ENGLISH, saved.language)
        assertEquals(ThemeChoice.DARK, saved.theme)
        assertTrue(saved.onboardingDone)
    }
}
