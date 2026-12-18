// Step 4 of Entry 025: frame timing and a baseline profile for the motion work, measured on a real
// Android image rather than asserted from a screenshot.
//
// A test-only module that instruments :app. It is deliberately not part of `verify`: the benchmark
// job is opt-in and non-blocking (see .github/workflows/ci.yml), because emulator frame timing is
// diagnostic evidence, not a gate.
plugins {
    id("com.android.test")
}

android {
    namespace = "com.instinctappsv8.koshari.macrobenchmark"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The module instruments the app rather than shipping anything of its own.
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
}

// This module has no unit tests, and `gradle test` in the verify job walks every module.
tasks.withType<Test>().configureEach { enabled = false }

// What these dependencies bring into the test APK's manifest is not automatically wanted:
// androidx.test:core declares REORDER_TASKS, and src/main/AndroidManifest.xml removes it. A new
// dependency that adds a permission is a change to read here, not something to inherit quietly
// (issue 120, item 48).
dependencies {
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test:runner:1.7.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.1")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.5.0")
}
