# Builder notes

Practices this repository learned the hard way. Each one exists because it was missed once, and the
cost is recorded so the next agent does not have to rediscover it.

## Compile before you push

Before any push that touches Kotlin, compile the affected module locally and do not push until it
builds:

```
./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin
```

CI is the gate for behaviour, not the first thing that tells you a file is invalid. A push that does
not compile spends a runner, delays the real answer, and buries the actual result under noise that
has to be read past. On the night of 6 December three pushes in a row failed on compile errors that
a local compile would have caught in seconds: a missing `accountHistory` import, JUnit assertions
where `kotlin.test` was in use, and a class whose fields were referenced before they were declared.

If the module genuinely cannot be compiled locally, say so in the pull request rather than pushing
and hoping, and expect the first CI run to be read as a compile check rather than as evidence.

## A new screen ships a test that asserts what is drawn

A builder test cannot see a `when` in a composable that returns early. Two defects in one night
lived in exactly that gap. One, a narrowed list that drew a count and no rows, was found by CodeRabbit
reviewing the pull request that introduced it. The other, a screen whose test suite was green while
it did not work, was reported by the agent that built it before any reviewer named it. Every new
screen ships with at least one test that asserts what the screen draws.

## A behaviour fix lands its failing test first

The failing run is the evidence that the test can fail. Capture it from CI on the test-first head,
and say in the pull request that the red head was deliberate, so a later reader does not read it as
a mistake.
