package com.instinctappsv8.koshari.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The Material date picker counts days as UTC-midnight instants, so the value handed to it and the
 * value it hands back must both be read in UTC.
 *
 * A local midnight given to it in a zone ahead of UTC falls on the previous UTC day, and the picker
 * then selects that day: opening the picker and confirming without touching anything would move the
 * date back one day. The app's own calendar is Africa/Cairo, which is ahead of UTC, so this is the
 * ordinary case rather than an edge one.
 *
 * Pure, so the round trip is tested in Cairo rather than assumed.
 */
fun datePickerMillis(date: LocalDate): Long =
    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

fun dateFromPickerMillis(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
