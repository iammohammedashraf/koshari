plugins {
    id("com.android.library")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.instinctappsv8.koshari.data"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 29 }
    testOptions {
        // Robolectric needs merged resources on the unit-test classpath.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // The store returns live core-ledger objects: consumers need them on the
    // compile classpath, so these are api, not implementation.
    api(project(":core-money"))
    api(project(":core-ledger"))
    api(project(":domain"))
    api(project(":core-plans"))
    implementation("androidx.room:room-runtime:2.8.5")
    // Backup container (docs/03 3.5): entities double as the dump DTOs.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    ksp("androidx.room:room-compiler:2.8.5")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5:2.4.21")
    // Room DAO/transaction coverage runs on the JVM through Robolectric
    // (Apache-2.0): real SQLite, no emulator. The vintage engine lets the
    // JUnit 5 platform execute Robolectric's JUnit 4 runner.
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.6.1")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:5.10.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

ksp {
    // Schema JSONs are committed: every schema change is reviewable in diffs.
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // Robolectric loads an Android runtime per fork; keep the fork small so
    // memory-tight machines (and CI) stay clear of the OOM killer.
    maxHeapSize = "768m"
}
