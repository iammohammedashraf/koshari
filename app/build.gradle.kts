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
}

dependencies {
    // Screens read the ledger through the store; :data re-exports core-ledger,
    // core-money, core-plans and domain as api dependencies.
    implementation(project(":data"))
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
}
