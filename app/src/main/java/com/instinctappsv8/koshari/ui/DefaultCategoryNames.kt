package com.instinctappsv8.koshari.ui

import android.content.Context
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.DefaultCategory

/**
 * D-037: the default category set in the language the app is running in.
 *
 * Arabic and English both carry the whole set, so an Arabic first run opens in Arabic names and an
 * English one in English names, and neither ledger is a translation of the other afterwards: the
 * seeded name is the category's name from then on.
 */
object DefaultCategoryNames {
    fun resolver(context: Context): (DefaultCategory) -> String {
        val resources = context.resources
        return { default ->
            resources.getString(
                when (default) {
                    DefaultCategory.GROCERIES -> R.string.default_category_groceries
                    DefaultCategory.RESTAURANTS -> R.string.default_category_restaurants
                    DefaultCategory.TRANSPORT -> R.string.default_category_transport
                    DefaultCategory.BILLS -> R.string.default_category_bills
                    DefaultCategory.RENT -> R.string.default_category_rent
                    DefaultCategory.PHONE_AND_INTERNET -> R.string.default_category_phone_internet
                    DefaultCategory.HEALTH -> R.string.default_category_health
                    DefaultCategory.EDUCATION -> R.string.default_category_education
                    DefaultCategory.CLOTHING -> R.string.default_category_clothing
                    DefaultCategory.HOME -> R.string.default_category_home
                    DefaultCategory.GIFTS_AND_OCCASIONS -> R.string.default_category_gifts
                    DefaultCategory.ENTERTAINMENT -> R.string.default_category_entertainment
                    DefaultCategory.OTHER_EXPENSE -> R.string.default_category_other_expense
                    DefaultCategory.SALARY -> R.string.default_category_salary
                    DefaultCategory.SELF_EMPLOYMENT -> R.string.default_category_self_employment
                    DefaultCategory.GIFTS_RECEIVED -> R.string.default_category_gifts_received
                    DefaultCategory.OTHER_INCOME -> R.string.default_category_other_income
                },
            )
        }
    }
}
