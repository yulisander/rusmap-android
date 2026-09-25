// Root build: plugin versions only. Declaring the Kotlin JVM plugin here also puts the pinned KGP
// on the shared classpath, so AGP's built-in Kotlin support compiles the app with the same Kotlin version.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.lint) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}

buildscript {
    dependencyLocking {
        lockAllConfigurations()
    }
}

subprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
}
