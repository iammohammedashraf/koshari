package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-125 at the shell: a first run shows the onboarding and nothing else, and a finished one shows
 * the app. Without this the gate could exist in the screen and still be bypassed by the shell.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class AppShellTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun repo(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        return LedgerStore(db)
    }

    private fun store(onboardingDone: Boolean): PrefsSettingsStore {
        val s = PrefsSettingsStore(ctx, "test-" + UUID.randomUUID())
        if (onboardingDone) s.finishOnboarding()
        return s
    }

    private fun render(onboardingDone: Boolean) {
        val s = store(onboardingDone)
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KoshariApp(
                        repo = repo(),
                        defaultCashAccountName = ctx.getString(R.string.default_cash_account),
                        defaultCategoryNames = DefaultCategoryNames.resolver(ctx),
                        settingsStore = s,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun a_first_run_shows_the_onboarding_instead_of_the_app() {
        render(onboardingDone = false)
        rule.onNodeWithText(ctx.getString(R.string.onboarding_title)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.nav_statements)).assertDoesNotExist()
    }

    @Test
    fun a_finished_onboarding_shows_the_app() {
        render(onboardingDone = true)
        rule.onNodeWithText(ctx.getString(R.string.onboarding_title)).assertDoesNotExist()
        rule.onNodeWithText(ctx.getString(R.string.nav_statements)).assertExists()
    }
}
