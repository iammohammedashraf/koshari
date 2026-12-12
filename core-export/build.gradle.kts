plugins {
    kotlin("jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// D-083: this module is deliberately not a dependency of :app or of :domain. The export is
// isolated groundwork: it renders text from a ledger in memory and nothing else, and no screen,
// route or release path reaches it.
dependencies {
    api(project(":core-ledger"))
    testImplementation(kotlin("test"))
}

tasks.withType<Test> {
    useJUnitPlatform()
}
