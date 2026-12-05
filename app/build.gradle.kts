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
    // The variant the macrobenchmark module drives. It mirrors the official benchmark template:
    // debuggable (so the benchmark can profile the process) and signed with the debug key so it
    // installs on CI. Frame numbers from it are diagnostic only, never a release smoothness claim.
    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    testBuildType = "benchmark"
    defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    testOptions {
        // Robolectric needs merged resources (strings, themes) on the unit-test classpath.
        unitTests.isIncludeAndroidResources = true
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
