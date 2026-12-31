plugins {
    // AGP 9 compiles Kotlin itself: no kotlin-android plugin
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.example.trailmark.billing"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        // java.time (Instant, Duration, Clock) needs API 26; minSdk is 24.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.all { it.useJUnitPlatform() } } // kotest runs on JUnit 5
}

kotlin {
    // runCurrent() and advanceTimeBy() in the tests
    compilerOptions { optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi") }
}

dependencies {
    coreLibraryDesugaring(libs.desugar)

    api(project(":entitlements-client"))
    implementation(libs.billing)
    implementation(libs.billing.ktx)
    implementation(libs.androidx.core) // 1.9+ lets Billing 9 report a blocked Play Store
    implementation(libs.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler) // generates the assisted factory for @HiltWorker
    implementation(libs.lifecycle.process)

    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.orgjson) // a real org.json for Purchase(json, signature)

    androidTestImplementation(libs.work.testing)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
