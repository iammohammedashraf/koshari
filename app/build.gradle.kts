plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.instinctappsv8.koshari"
    // compileSdk may lead targetSdk: 37.1 gives the latest APIs to compile
    // against while runtime behaviour stays gated to targetSdk 36. This is the
    // standard AGP pattern, not a mismatch.
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.instinctappsv8.koshari"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-phase1"
    }
    buildFeatures { compose = true }
    // The variant the macrobenchmark module drives. It follows the official benchmark template:
    // not debuggable, and signed with the debug key so it installs on CI. androidx.benchmark refuses
    // to measure a debuggable target - it fails with "ERRORS (not suppressed): DEBUGGABLE" before any
    // frame is recorded - so a debuggable app here means a lane that reports no numbers at all. The
    // benchmark test APK in :macrobenchmark stays debuggable; only the app under test must not be.
    // Frame numbers from it are diagnostic only, never a release smoothness claim.
    buildTypes {
        create("benchmark") {
            initWith(getByName("release"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    testOptions {
        // Robolectric needs merged resources (strings, themes) on the unit-test classpath.
        unitTests.isIncludeAndroidResources = true
    }
    sourceSets {
        // One wait budget for both test source sets. The constant lives in `src/testShared` and is
        // compiled into each of them, so the unit tests and the instrumented tests cannot drift to
        // two numbers. `kotlin.srcDir` is the one that matters: with AGP 9's built-in Kotlin the
        // Kotlin sources come from the source set's Kotlin directory set, and adding the directory
        // to `java` alone leaves it out of the Kotlin compilation.
        getByName("test") {
            java.srcDir("src/testShared/java")
            kotlin.srcDir("src/testShared/java")
        }
        getByName("androidTest") {
            java.srcDir("src/testShared/java")
            kotlin.srcDir("src/testShared/java")
        }
    }
}

dependencies {
    // Screens read the ledger through the store; :data re-exports core-ledger,
    // core-money, core-plans and domain as api dependencies.
    implementation(project(":data"))
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    // The shared bounds primitives in ui/motion. BOM-managed, so the version stays the BOM's.
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    // Reminders (F-128). The Phase 0 architecture names WorkManager as the mechanism for reminders
    // and scheduled local backup, and for nothing else; this is the reminders use.
    implementation("androidx.work:work-runtime:2.10.0")

    // Test-only tooling: JVM rendering of Compose screens with Robolectric, so the
    // screens can be inspected as images without an emulator. None of this ships.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("androidx.test:core:1.6.1")
    // Driving the real screens on the JVM, so a layout that hides its own primary action
    // behind the keyboard fails here instead of on a user's phone.
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.compose.ui:ui-test-manifest")
    // The emulator smoke lane (Director Entry 017, item 2): real device, real database, real screens.
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.11.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // In-memory database for the screenshot fixtures (same version :data uses).
    testImplementation("androidx.room:room-runtime:2.8.5")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:5.10.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
