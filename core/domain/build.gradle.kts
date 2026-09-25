import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin module: domain models, provider contracts and platform-independent logic.
// Must not depend on Android, OkHttp or any provider implementation.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.android.lint)
    // Shared deterministic fakes (providers, repositories, clocks) reused by :core:data and :app tests.
    `java-test-fixtures`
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
    api(libs.kotlinx.coroutines.core)

    testFixturesApi(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "512m"
}

// The acceptance gate runs `./gradlew testDebugUnitTest`; make that task name cover this JVM module too.
tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "Runs the JVM unit tests of this module (alias used by the Android acceptance gate)."
    dependsOn(tasks.named("test"))
}
