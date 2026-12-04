package com.instinctappsv8.koshari.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.money.Money

/**
 * Money as the locale writes it: English puts the currency before the number ("EGP 1,250.50"),
 * Arabic puts its word after it ("1,250.50 جنيه"). The number carries a left-to-right isolate so
 * its digits keep their order inside an Arabic layout whatever the surrounding text does.
 *
 * Every amount on screen goes through here, so the currency word lives in the string files rather
 * than in a Kotlin literal, and an Arabic screen never shows the Latin letters EGP.
 */
@Composable
fun moneyText(money: Money): String =
    stringResource(R.string.amount_with_currency, "\u2066" + money.format() + "\u2069")
