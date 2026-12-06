# Third-party notices

Koshari is built on other people's work. This file records what is used, under which licence, and
whether it is distributed inside the app.

Kept accurate by two things: `docs/generated/dependencies.md` is generated from the build files, and
`ci/docs-check.sh` fails when a dependency in that generated list has no entry here. The licence
column is filled from each artifact's own published POM, not from memory.

## Shipped inside the APK

These are distributed to anyone who installs Koshari.

| Component | Coordinate | Licence |
| --- | --- | --- |
| Kotlin standard library | `org.jetbrains.kotlin:kotlin-stdlib` (Kotlin 2.4.21) | Apache-2.0 |
| Jetpack Compose UI | `androidx.compose.ui:ui`, via `androidx.compose:compose-bom:2026.11.01` (resolves to 1.13.0) | Apache-2.0 |
| Compose Foundation | `androidx.compose.foundation:foundation` (BOM-managed) | Apache-2.0 |
| Compose Animation | `androidx.compose.animation:animation` (BOM-managed) | Apache-2.0 |
| Compose Material 3 | `androidx.compose.material3:material3` (BOM-managed) | Apache-2.0 |
| Activity Compose | `androidx.activity:activity-compose:1.13.0` | Apache-2.0 |
| Room runtime | `androidx.room:room-runtime:2.8.5` | Apache-2.0 |
| WorkManager runtime | `androidx.work:work-runtime:2.10.0` | Apache-2.0 |
| kotlinx-serialization-json | `org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0` | Apache-2.0 |

Every shipped component is Apache-2.0. The project's own `LICENSE` is the GNU GPL v3, so it does not
carry the Apache text: a copy of the Apache License 2.0 for these components is kept at
`licences/Apache-2.0.txt` and must be included with any distribution of the app. Apache-2.0 is
compatible with GPLv3, which is why the combination is permitted at all.

Transitive dependencies of these artifacts (coroutines, lifecycle, annotation, collection, SQLite
bindings and the rest) ship too. They are resolved at build time and are not listed above; a release
build's resolved graph is the authority for that wider list, and it is recorded here before any release
is distributed.

## Build-time only, not distributed

Android Gradle Plugin 9.5.3, the Kotlin 2.4.21 compiler and plugins, KSP 2.3.14, Gradle 9.9.3, Temurin
JDK 21, the Android SDK platform and build-tools, and the Room annotation processor
(`androidx.room:room-compiler:2.8.5`, Apache-2.0, run by KSP at build time and never shipped). Gradle and AGP are Apache-2.0. None of this is
shipped in the app, so no notice obligation attaches to a user's copy.

CI actions (`actions/checkout`, `actions/setup-java`, `gradle/actions/setup-gradle`,
`actions/upload-artifact`, `reactivecircus/android-emulator-runner`) run on GitHub's runners and are
not distributed. CodeRabbit reviews pull requests through configuration; no code from it is in the
tree.

## Test-only, not distributed

| Component | Coordinate | Licence |
| --- | --- | --- |
| JUnit 4 | `junit:junit:4.13.2` | EPL-1.0 |
| JUnit 5 vintage engine | `org.junit.vintage:junit-vintage-engine:5.10.1` | EPL-2.0 |
| JUnit Platform launcher | `org.junit.platform:junit-platform-launcher` | EPL-2.0 |
| Robolectric | `org.robolectric:robolectric:4.15.1` | MIT |
| AndroidX Test core, ext-junit, runner | `androidx.test:core:1.6.1`, `androidx.test.ext:junit:1.3.0`, `androidx.test:runner:1.7.0` | Apache-2.0 |
| Compose UI test | `androidx.compose.ui:ui-test-junit4`, `androidx.compose.ui:ui-test-manifest` | Apache-2.0 |
| Kotlin test | `org.jetbrains.kotlin:kotlin-test`, `org.jetbrains.kotlin:kotlin-test-junit5:2.4.21` | Apache-2.0 |
| Macrobenchmark | `androidx.benchmark:benchmark-macro-junit4:1.5.0`, `androidx.test.uiautomator:uiautomator:2.4.1` | Apache-2.0 |

None of these ships in a release APK, so their licence texts are not reproduced here. One of them
does reach a build that leaves CI: `androidx.compose.ui:ui-test-manifest` is also declared
`debugImplementation` (`app/build.gradle.kts:70`), so it is packaged in a debug build, and the CI
workflow uploads a debug APK. No release build carries it and no artifact distributed to a user comes
from it, which is why its licence text is still not reproduced here; it is called out so that "not
distributed" is not read as covering every build. They are recorded so
that the inventory is complete and so that a future decision to distribute a test artifact does not
start from a blank page.

## Bundled assets, fonts and artwork

There are none in the tree today. The app declares no launcher icon and bundles no font files, images
or artwork, so no asset licence obligation is triggered by what ships.

The approved typography is Plus Jakarta Sans for Latin and IBM Plex Sans Arabic for Arabic, both under
OFL-1.1. When those font files enter the app, this file gains their copyright lines and licence texts,
and the OFL conditions apply: the fonts may be bundled but not sold on their own, and a modified file
may not keep a Reserved Font Name. Their licence texts join `licences/` in the same change that adds the
fonts.

## Material that is not a third-party component

The project's own documentation, governance records and design material are first-party. They are
covered by the project licence and `COPYRIGHT.md`, not by this file.
