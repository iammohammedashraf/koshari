package com.instinctappsv8.koshari.ledger

import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class DatesTest {

    @Test fun cairo_midnight_boundaries_winter() {
        // UTC+2: 21:59:59Z is still the same Cairo day; 22:00:00Z is the next.
        assertEquals(LocalDate.parse("2027-01-15"), localDate(Instant.parse("2027-01-15T21:59:59Z")))
        assertEquals(LocalDate.parse("2027-01-16"), localDate(Instant.parse("2027-01-15T22:00:00Z")))
    }

    @Test fun cairo_midnight_boundaries_summer_dst() {
        // Egypt DST (UTC+3): 20:59:59Z is still the same Cairo day; 21:00:00Z is the next.
        assertEquals(LocalDate.parse("2027-07-15"), localDate(Instant.parse("2027-07-15T20:59:59Z")))
        assertEquals(LocalDate.parse("2027-07-16"), localDate(Instant.parse("2027-07-15T21:00:00Z")))
    }

    @Test fun closing_day_edge_lands_on_the_right_statement_day() {
        // A purchase at 23:59:30 Cairo on closing day is 21:59:30Z in winter:
        // converting with UTC would push it to the next day, Cairo does not.
        val instant = Instant.parse("2027-01-31T21:59:30Z")
        assertEquals(LocalDate.parse("2027-01-31"), localDate(instant))
    }
}
