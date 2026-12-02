plugins {
    id("com.android.library")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.instinctappsv8.koshari.data"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 29 }
}

dependencies {
    // The store returns live core-ledger objects: consumers need them on the
    // compile classpath, so these are api, not implementation.
    api(project(":core-money"))
    api(project(":core-ledger"))
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5:2.4.21")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

ksp {
    // Schema JSONs are committed: every schema change is reviewable in diffs.
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

tasks.withType<Test> {
    useJUnitPlatform()
}
