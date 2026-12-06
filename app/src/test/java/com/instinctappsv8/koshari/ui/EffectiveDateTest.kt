package com.instinctappsv8.koshari.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The date picker's unit is a UTC-midnight instant. The app's calendar is Africa/Cairo, which is
 * ahead of UTC, so a local midnight handed to the picker falls on the previous UTC day: opening the
 * picker and confirming without touching anything would save the transfer or the adjustment one day
 * early. This holds the round trip still, in the zone that makes the mistake happen.
 */
class EffectiveDateTest {

    private lateinit var original: TimeZone

    @Before
    fun cairoDevice() {
        original = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Africa/Cairo"))
    }

    @After
    fun restore() {
        TimeZone.setDefault(original)
    }

    @Test
    fun opening_and_confirming_without_a_change_keeps_the_same_day() {
        val day = LocalDate.of(2026, 12, 6)
        assertEquals(day, dateFromPickerMillis(datePickerMillis(day)))
    }

    @Test
    fun the_picker_is_given_utc_midnight_not_local_midnight() {
        val day = LocalDate.of(2026, 12, 6)
        val asInstant = Instant.ofEpochMilli(datePickerMillis(day))
        assertEquals(day.atStartOfDay(ZoneId.of("UTC")).toInstant(), asInstant)
        // The same day in Cairo would be two hours earlier in UTC, and the picker would read it as
        // the day before.
        assertEquals(LocalDate.of(2026, 12, 5), dateFromPickerMillis(
            day.atStartOfDay(ZoneId.of("Africa/Cairo")).toInstant().toEpochMilli(),
        ))
    }

    @Test
    fun a_day_either_side_of_a_month_end_survives_the_round_trip() {
        listOf(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1), LocalDate.of(2027, 2, 28))
            .forEach { assertEquals(it, dateFromPickerMillis(datePickerMillis(it))) }
    }
}
