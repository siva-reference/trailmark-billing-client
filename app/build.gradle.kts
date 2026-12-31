plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.example.trailmark"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
        targetSdk = 36
        applicationId = "com.example.trailmark"
        versionCode = 1
        versionName = "1.0"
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
    implementation(project(":entitlements-client"))
    implementation(project(":paywall"))
    implementation(libs.billing) // Hilt reads the types :billing's module provides
    implementation(libs.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.lifecycle.process)
    implementation(libs.datastore)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
}
