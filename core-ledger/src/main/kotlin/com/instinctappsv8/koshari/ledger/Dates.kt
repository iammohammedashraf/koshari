package com.instinctappsv8.koshari.ledger

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The app's calendar is Africa/Cairo: every statement period, due date and
 * effective date is a local Cairo date. Every conversion from an [Instant] to
 * a [LocalDate] goes through this one helper, so a purchase at 23:59:30 Cairo
 * on closing day can never land in the next statement because a caller
 * converted with UTC (Egypt observes UTC+2 in winter and UTC+3 during DST).
 */
private val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")

fun localDate(instant: Instant): LocalDate = instant.atZone(CAIRO).toLocalDate()

/**
 * D-080: how long until the Cairo date next changes, so a screen showing an as-of-today figure can
 * re-read it when the day turns rather than showing yesterday's number until something else reloads
 * it. Floored at one second so a caller that loops on it cannot spin at the boundary.
 */
fun millisUntilNextCairoMidnight(instant: Instant): Long {
    val nextMidnight = localDate(instant).plusDays(1).atStartOfDay(CAIRO).toInstant()
    return Duration.between(instant, nextMidnight).toMillis().coerceAtLeast(1000L)
}
