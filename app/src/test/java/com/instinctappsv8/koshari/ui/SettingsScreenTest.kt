package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.settings.Digits
import com.instinctappsv8.koshari.settings.LanguageChoice
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import com.instinctappsv8.koshari.settings.ThemeChoice
import com.instinctappsv8.koshari.settings.WeekStart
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
 * F-120 and F-124 as the screen drives them: tapping a choice writes the store the rest of the app
 * reads, and a language change is handed to the activity rather than swallowed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class SettingsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun store() = PrefsSettingsStore(ctx, "test-" + UUID.randomUUID())

    private fun render(store: PrefsSettingsStore, onLanguageChanged: () -> Unit = {}) {
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SettingsScreen(
                        settingsStore = store,
                        onClose = {},
                        onLanguageChanged = onLanguageChanged,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun choosing_amoled_writes_the_theme() {
        val s = store()
        render(s)
        rule.onNodeWithText(ctx.getString(R.string.theme_amoled)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(ThemeChoice.AMOLED, s.settings.value.theme)
    }

    @Test
    fun choosing_arabic_writes_the_language_and_asks_the_activity_to_apply_it() {
        val s = store()
        var applied = 0
        render(s) { applied++ }
        rule.onNodeWithText(ctx.getString(R.string.language_arabic)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(LanguageChoice.ARABIC, s.settings.value.language)
        assertEquals(1, applied)
    }

    @Test
    fun choosing_western_digits_and_a_monday_week_writes_both() {
        val s = store()
        render(s)
        rule.onNodeWithText(ctx.getString(R.string.digits_western)).performScrollTo().performClick()
        rule.onNodeWithText(ctx.getString(R.string.week_monday)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(Digits.WESTERN, s.settings.value.digits)
        assertEquals(WeekStart.MONDAY, s.settings.value.weekStart)
    }

    @Test
    fun the_hide_balance_switch_writes_the_setting() {
        val s = store()
        render(s)
        // The row is the control - tapping the label toggles it as well as the switch does - so this
        // asserts both what was written and what the screen now shows, and the switch state is the
        // half that would have caught a row that only looked tappable.
        rule.onNodeWithText(ctx.getString(R.string.settings_hide_balance)).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue("the switch did not write hideBalance", s.settings.value.hideBalance)
        // By text, not by "the only toggleable": the screen has three switches now, and the one that
        // matters here is the row this test just tapped.
        rule.onNode(hasText(ctx.getString(R.string.settings_hide_balance)) and isOn()).assertExists()
    }

    @Test
    fun the_currency_is_stated_rather_than_offered_as_a_choice() {
        render(store())
        rule.onNodeWithText(ctx.getString(R.string.settings_currency_value)).assertExists()
    }

    @Test
    fun the_haptics_switch_writes_the_setting_it_is_on_by_default() {
        val s = store()
        render(s)
        rule.onNodeWithText(ctx.getString(R.string.settings_haptics)).performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse("the default is on, so the first tap turns it off", s.settings.value.hapticsEnabled)
    }

    @Test
    fun the_reminder_toggle_writes_the_setting() {
        val s = store()
        render(s)
        rule.onNodeWithText(ctx.getString(R.string.settings_reminder)).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue("the reminder toggle did not write reminderEnabled", s.settings.value.reminderEnabled)
    }

    @Test
    fun the_reminder_time_is_shown_as_the_store_holds_it() {
        val s = store()
        s.setReminderTime(7, 30)
        render(s)
        rule.onNodeWithText("07:30").performScrollTo().assertExists()
    }
}
