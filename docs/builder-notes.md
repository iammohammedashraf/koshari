# Builder notes

Practices this repository learned the hard way. Each one exists because it was missed once, and the
cost is recorded so the next agent does not have to rediscover it.

## Compile before you push

When the environment has a toolchain, compile the affected module locally before any push that
touches Kotlin, and do not push until it builds:

```
gradle --no-daemon :app:compileDebugKotlin :app:compileDebugUnitTestKotlin
```

CI is the gate for behaviour, not the first thing that tells you a file is invalid. A push that does
not compile spends a runner, delays the real answer, and buries the actual result under noise that
has to be read past. On the night of 6 December three pushes in a row failed on compile errors that
a local compile would have caught in seconds: a missing `accountHistory` import, JUnit assertions
where `kotlin.test` was in use, and a class whose fields were referenced before they were declared.

When the environment does not have a toolchain, do not stall and do not pretend: say so in the pull
request, in plain words, and expect the first CI run to be read as a compile check rather than as
evidence that the change behaves. An instruction that cannot be followed is worth less than an
honest limitation, and holding a finished change because a toolchain is missing lets a rule about
efficiency block the work it exists to protect.

The environment this repository is built from has no Gradle on `PATH`, no Gradle wrapper in the
repository, no `~/.gradle` distribution and no Android SDK. That was found on 7 December 2026 while
preparing the screenshot-protection slice, which was pushed with the limitation stated in its pull
request rather than compiled. Read this paragraph before telling the next agent to compile locally,
and check whether the environment in front of you has changed before assuming either way.

## Match the module's assertion library

The assertion library is per module, not per repository: `app` tests import `org.junit.Assert`
throughout and no `kotlin.test` at all, while `core-ledger` and `core-money` import `kotlin.test`.
Picking the wrong one for the module you are in is a compile error, and it was one of the three
failures on the night of 6 December. Look at a neighbouring test file in the same module and match
it rather than choosing.

## A new screen ships a test that asserts what is drawn

A builder test cannot see a `when` in a composable that returns early. Two defects in one night
lived in exactly that gap. One, a narrowed list that drew a count and no rows, was found by CodeRabbit
reviewing the pull request that introduced it. The other, a screen whose test suite was green while
it did not work, was reported by the agent that built it before any reviewer named it. Every new
screen ships with at least one test that asserts what the screen draws.

## A Compose test asserts display on the row it scrolls to

A text node inside a lazy list is a viewport property: whether it is displayed depends on where the list is
scrolled and how much room is left above it, not on whether the screen drew it. Asserting `assertIsDisplayed`
on a figure inside a row makes the test pass or fail with the layout above the list rather than with the code
it covers.

PR 264 taught this. It added a search field above the all-transactions list, and the parent-category test
asserted that the -45.00 and -120.00 figures were displayed. With the field in place the second row's figures
sat under the fold while the filter was doing exactly what it should. The test took three formulations before
it asserted what it meant: scroll to the row by its tag, assert the row is displayed, assert the figures
exist. The filter itself is covered by the builder test, where no viewport is in the way.

So: scroll to the row you mean, assert display on the row tag, and use `assertExists` for text inside that
row.

## One wait budget for the UI suite

`UiWait.kt` holds the budget every Compose test in this module uses, and no test carries its own number. The
file lives in `app/src/testShared`, which both the unit-test source set and `app/src/androidTest` compile, so
the number reaches the instrumented tests and the unit tests together and there is no second copy to keep in
step.

A per-test budget makes the failing wait a property of the machine: on a loaded runner the number that runs
out is whichever wait happened to be slowest, so the test that fails says nothing about the code it covers.

`a339b63` (8 December 2026) introduced the shared budget for that reason and missed four waits in
`AppShellTest`, which kept their own five seconds. Those four were an oversight of that migration, not a
judgement about them. The migration then finished in two steps: PR 268 brought the four `AppShellTest` waits
onto the budget, and a later change moved the waits still carrying their own numbers in
`AllTransactionsScreenTest`, `TrashScreenTest`, `FormReachabilityTest`, `BudgetsScreenTest`,
`AccountDetailDeleteTest`, `SmokeTest` and `MotionLaneTest`, and put the constant in the shared directory so
both source sets read the same number.

The cost of the gap is recorded: the adopted-ledger sweep timed out on a loaded runner and passed on the same
head when it was re-run, and a real hang and a busy machine look the same when the number is local.

Two practices follow. Wait on a condition that is a state rather than a duration, and pass
`conditionDescription` so a timeout names what it waited for instead of costing a stack line to identify.
When the wait is on work that was moved to another dispatcher, say so in the description, because that wait is
on the scheduler and not on a frame.

## A behaviour fix lands its failing test first

The failing run is the evidence that the test can fail. Capture it from CI on the test-first head,
and say in the pull request that the red head was deliberate, so a later reader does not read it as
a mistake.
