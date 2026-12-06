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

## A behaviour fix lands its failing test first

The failing run is the evidence that the test can fail. Capture it from CI on the test-first head,
and say in the pull request that the red head was deliberate, so a later reader does not read it as
a mistake.
