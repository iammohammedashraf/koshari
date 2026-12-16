package com.instinctappsv8.koshari.ui

import androidx.annotation.StringRes
import com.instinctappsv8.koshari.R

/**
 * F-040, issue 304 finding 4915993879: what the appearance controls are called out loud.
 *
 * A swatch's value is a hex string and an icon's value is a token like `basket`. Neither is a word
 * a person reads: the token is the name of a drawable, not of the thing drawn, and it would be read
 * out in English inside an Arabic screen. So each shipped value carries a localized name here and
 * the stored value stays what it is, which keeps the two from being confused for each other.
 *
 * Zero means "no name for this value". The pickers only offer shipped values, so the callers fall
 * back to the raw value rather than crash if a palette entry ever ships without its label.
 */
@StringRes
internal fun colourLabelRes(hex: String): Int = when (hex.uppercase()) {
    "#B3261E" -> R.string.category_colour_red
    "#C05621" -> R.string.category_colour_orange
    "#8A6D00" -> R.string.category_colour_ochre
    "#2E6B30" -> R.string.category_colour_green
    "#0F6E6E" -> R.string.category_colour_teal
    "#1B5E9E" -> R.string.category_colour_blue
    "#4B3F9E" -> R.string.category_colour_indigo
    "#7A2E8E" -> R.string.category_colour_purple
    "#8E2E5A" -> R.string.category_colour_plum
    "#4A4A4A" -> R.string.category_colour_graphite
    else -> 0
}

@StringRes
internal fun iconLabelRes(name: String): Int = when (name) {
    "basket" -> R.string.category_icon_basket
    "receipt" -> R.string.category_icon_receipt
    "bus" -> R.string.category_icon_bus
    "home" -> R.string.category_icon_home
    "phone" -> R.string.category_icon_phone
    "health" -> R.string.category_icon_health
    "book" -> R.string.category_icon_book
    "wallet" -> R.string.category_icon_wallet
    "gift" -> R.string.category_icon_gift
    "star" -> R.string.category_icon_star
    "briefcase" -> R.string.category_icon_briefcase
    else -> 0
}
