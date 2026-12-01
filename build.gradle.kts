plugins {
    // Versions pinned at Phase 1 start after re-checking Google Maven, Maven Central and
    // Gradle on 2026-12-02: these are the newest stable releases (AGP 9.6.0 and Kotlin 2.5.0
    // exist only as pre-releases). See docs/03-architecture.md on branch phase0/pack.
    id("com.android.application") version "9.5.3" apply false
    kotlin("jvm") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
