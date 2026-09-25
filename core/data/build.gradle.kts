import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Provider adapters (Nominatim, OSRM, Overpass), map style localisation, JSON export/import and demo
// fixtures. Plain JVM so that parsing/HTTP behaviour is tested fast with MockWebServer (no public network).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.lint)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
    target.compilations.named("test") {
        compileTaskProvider.configure {
            compilerOptions.optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")
        }
    }
}

dependencies {
    api(project(":core:domain"))
    api(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(testFixtures(project(":core:domain")))
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "512m"
}

tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "Runs the JVM unit tests of this module (alias used by the Android acceptance gate)."
    dependsOn(tasks.named("test"))
}
