package com.instinctappsv8.koshari.ledger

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
