package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.Digits
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-124 on the screen: the digit choice and the hidden balances have to change what is drawn, not
 * only what is stored. Both are asserted against the rendered text, because "the setting is read
 * somewhere" and "the amount looks different" are not the same claim.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class DisplaySettingsTest {

    @get:Rule
    val rule = createComposeRule()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    @Composable
    private fun Amount(settings: AppSettings) {
        CompositionLocalProvider(LocalSettings provides settings) {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) { Text(moneyText(egp("1250.50"))) }
            }
        }
    }

    @Test
    fun arabic_indic_digits_are_drawn_when_the_user_asks_for_them_in_english() {
        rule.setContent { Amount(AppSettings(digits = Digits.ARABIC_INDIC)) }
        rule.waitForIdle()
        // 1,250.50 with the digits replaced and the separators untouched.
        rule.onNodeWithText("\u0661,\u0662\u0665\u0660.\u0665\u0660", substring = true).assertExists()
    }

    @Test
    fun western_digits_are_drawn_when_the_user_asks_for_them() {
        rule.setContent { Amount(AppSettings(digits = Digits.WESTERN)) }
        rule.waitForIdle()
        rule.onNodeWithText("1,250.50", substring = true).assertExists()
    }

    @Test
    fun hiding_balances_replaces_every_amount_with_the_mask() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        rule.setContent { Amount(AppSettings(hideBalance = true)) }
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.amount_hidden)).assertExists()
        // And the real figure must not be on screen anywhere.
        rule.onNodeWithText("1,250.50", substring = true).assertDoesNotExist()
    }
}
