plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.example.trailmark.paywall"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
    }
    compileOptions {
        // java.time (Instant, Duration, Clock) needs API 26; minSdk is 24.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.all { it.useJUnitPlatform() } } // kotest runs on JUnit 5
}

dependencies {
    coreLibraryDesugaring(libs.desugar)
    implementation(project(":billing"))

    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
}
