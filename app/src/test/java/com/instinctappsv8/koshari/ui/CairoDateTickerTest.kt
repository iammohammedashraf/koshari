package com.instinctappsv8.koshari.ui

import java.time.Instant
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * D-080: a screen showing an as-of-today figure has to notice when the Cairo day turns.
 *
 * Without this the account list kept yesterday's balances until something else reloaded it, and an
 * entry whose effective date had just arrived stayed excluded from the figure that is supposed to
 * include it. The wait is injected so the test can cross midnight without waiting for one.
 */
class CairoDateTickerTest {

    @Test
    fun the_date_is_reread_when_the_cairo_day_turns() {
        var clock = Instant.parse("2027-03-01T21:30:00Z") // 23:30 in Cairo
        val seen = mutableListOf<LocalDate>()
        var waits = 0

        // The loop is endless by design, so the test stops it by cancelling from inside the wait.
        runCatching {
            runBlocking {
                keepCairoDateCurrent(
                    now = { clock },
                    wait = { millis ->
                        if (++waits > 1) throw CancellationException("the test has seen what it needs")
                        // The wait the loop asked for is the rest of the Cairo day, so moving the clock
                        // by it is exactly what a real midnight would do.
                        clock = clock.plusMillis(millis)
                    },
                    onDate = { seen += it },
                )
            }
        }

        assertEquals(listOf(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 2)), seen)
        assertEquals(2, waits)
    }

    @Test
    fun the_wait_ends_the_cairo_day_and_not_the_device_day() {
        // 22:00 UTC on 1 March is 00:00 on 2 March in Cairo, so a device in UTC would have said the
        // day still had two hours to run.
        val justBefore = Instant.parse("2027-03-01T21:59:59Z")
        assertEquals(
            "one second before Cairo midnight, floored at one second",
            1000L,
            com.instinctappsv8.koshari.ledger.millisUntilNextCairoMidnight(justBefore),
        )
        assertEquals(
            3_600_000L,
            com.instinctappsv8.koshari.ledger.millisUntilNextCairoMidnight(Instant.parse("2027-03-01T21:00:00Z")),
        )
    }
}
