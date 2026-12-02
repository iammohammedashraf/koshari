package com.instinctappsv8.koshari.money

/**
 * Koshari 1.0 boundary rule (P-12): the app is EGP only. Amounts carry any
 * currency code in the data model for future expansion, but nothing non-EGP may
 * be posted or accepted as input in 1.0.
 */
object Koshari10 {
    val onlyCurrency: Currency = Currency.EGP

    fun requireEgp(money: Money): Money {
        require(money.currency == Currency.EGP) {
            "Koshari 1.0 is EGP only; got ${money.currency.code}"
        }
        return money
    }
}
