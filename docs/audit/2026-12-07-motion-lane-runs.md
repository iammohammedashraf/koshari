# Motion lane: what it has actually done, and the two ways it could not fail

Recorded 7 December 2026 under D-053 (the lane stays non-blocking). This is the run history the
lane's own checks are judged against, so that a green lane is read as "the journey ran" and not as
"the checks work".

## Runs

From the `ci.yml` workflow history, the `motion-lane` job only. Times are UTC.

| Workflow run | Head | Result | Started | Finished | Duration |
| --- | --- | --- | --- | --- | --- |
| 47773887169 | `d7b6e352` | success | 07:41:52 | 07:47:57 | 6m05s |
| 47772705367 | `1eaedf1d` | success | 07:33:11 | 07:39:19 | 6m08s |
| 47775847892 | `71c36f3c` | cancelled (superseded by a newer push) | 07:55:59 | 07:59:42 | 3m43s |

Every other `ci.yml` run on a pull request in that window skipped the lane, because the path filter
did not match the change. That is the designed behaviour, not an absence of evidence: the job that
decides whether the lane runs (`motion-paths`) is a required check and reports on every pull request.

## What the runs prove, and what they do not

They prove the journey completes on an API 36 emulator at 360dp with animations on, in English LTR
and Arabic RTL, and produces recordings, stills, reports and a keyboard retry count.

They do not prove the lane's failure paths work, because no run has ever had a failed build, a
refused install, a failed test, a missing still, a missing recording or a missing retry count. That
is what `ci/motion-lane-selftest.sh` is for, and it is now a CI step.

## Two paths that could not fail, found and fixed

1. The build was piped into `tail -5`. `pipefail` made the pipeline's status Gradle's, but nothing
   read it, so a failed assemble carried on to an install that could not succeed and a pass that
   measured an app that was never built. It now stops the lane before anything is measured.
2. `adb install ... || echo "::error::..."` reported the failure and then succeeded, so a device that
   refused both APKs still ran the journey against whatever was installed before it. Both installs
   are now errors that count.

The self-test fails on the previous version of the script for exactly those two cases (5 of 7
passing) and passes on this one (7 of 7).
