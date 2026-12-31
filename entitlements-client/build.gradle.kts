plugins {
    alias(libs.plugins.kotlin.jvm) // plain Kotlin/JVM: the backend reuses these types
    alias(libs.plugins.kotlin.serialization)
}

// Bytecode for 17 from whichever JDK 17 or newer runs Gradle, so nothing is downloaded.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api(libs.serialization.json) // callers use EntitlementSnapshot.serializer()
    implementation(libs.coroutines.core) // the cache's Mutex

    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.kotest.property) // Chapter 1's property tests
    testImplementation(libs.coroutines.test)
}

tasks.test { useJUnitPlatform() }
