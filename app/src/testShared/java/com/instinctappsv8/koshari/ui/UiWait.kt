package com.instinctappsv8.koshari.ui

/**
 * The single wait budget every Compose UI test in this module uses, in both the unit-test source set
 * and `app/src/androidTest`. The file lives in `app/src/testShared`, which both source sets compile,
 * so a change to this number reaches the instrumented tests and the unit tests together and there is
 * no second copy to keep in step.
 *
 * These tests drive real screens against an in-memory store, and most of what they wait for arrives
 * from a coroutine rather than from the frame the assertion runs on. Each test used to carry its own
 * budget, so the budget that ran out was whichever wait happened to be slowest on a loaded runner: a
 * scroll target on one run, a failure line on the next, the history rows on a third. That is a
 * property of the suite and of the machine it runs on, not of the test that happened to be running,
 * so the number lives here and nowhere else.
 *
 * A larger budget is paid only by a test that is actually waiting: `waitUntil` returns as soon as
 * the condition holds, so a passing run is not slower. A genuine hang now takes this long to fail
 * instead of ten seconds, and it still fails with a `ComposeTimeoutException`. What that exception
 * carries is the timeout: how long it waited. It describes the condition only when the call site
 * passes a `conditionDescription`; the waits in `AppShellTest` do, and the rest of the suite does
 * not yet, so a timeout in those files still costs a stack line to identify.
 */
const val UI_WAIT_MILLIS: Long = 60_000L
