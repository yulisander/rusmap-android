plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Optional operator contact appended to the HTTP User-Agent (recommended by Nominatim/FOSSGIS for production
// deployments). Empty by default so that no personal data is hard-coded: pass -Prusmap.providerContact=<url>.
val providerContact: String = providers.gradleProperty("rusmap.providerContact").getOrElse("")

// Optional developer key for Seoul's T-DATA traffic-signal API, for one's own builds only: pass
// -Prusmap.signalApiKey=<key> or set it in ~/.gradle/gradle.properties (never in this repository). A key compiled into
// an APK can be read out of it; the key entered in the app (Ещё → Светофоры) is kept in private storage instead.
val signalApiKey: String = providers.gradleProperty("rusmap.signalApiKey").getOrElse("")

// Optional: build for one ABI only (see ndk.abiFilters below).
val singleAbi: String? = providers.gradleProperty("rusmap.abiFilter").orNull
    ?.also { require(it in setOf("arm64-v8a", "armeabi-v7a", "x86_64")) { "rusmap.abiFilter: arm64-v8a, armeabi-v7a or x86_64" } }

android {
    namespace = "com.alex.rusmap"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.alex.rusmap"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "0.2.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "PROVIDER_CONTACT", "\"${providerContact.replace("\"", "")}\"")
        buildConfigField("String", "SIGNAL_API_KEY", "\"${signalApiKey.filter { it.code in 0x21..0x7e && it != '"' && it != '\\' }}\"")
        ndk {
            // 32-bit x86 emulators are obsolete; keep ARM (phones) and x86_64 (emulators/Chromebooks). A single-ABI APK
            // (e.g. a small phone-only release to share) is built with -Prusmap.abiFilter=arm64-v8a.
            abiFilters += singleAbi?.let { listOf(it) } ?: listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // The UI is Russian-only; drop other translations shipped by libraries.
        localeFilters += listOf("ru")
    }

    bundle {
        // The activity forces the Russian locale; keep all (Russian) resources in the base module.
        language {
            enableSplit = false
        }
    }

    packaging {
        resources {
            excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/LICENSE*.md")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }


    lint {
        abortOnError = true
        checkDependencies = true
        warningsAsErrors = false
        checkReleaseBuilds = false
        lintConfig = file("lint.xml")
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(false)
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

// Robolectric runs offline against an Android runtime jar resolved (and locked/cached) by Gradle,
// instead of downloading it at test time into ~/.m2.
val robolectricRuntime = configurations.register("robolectricRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

val syncRobolectricAndroidAll = tasks.register<Sync>("syncRobolectricAndroidAll") {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric-android-all"))
}

tasks.withType<Test>().configureEach {
    dependsOn(syncRobolectricAndroidAll)
    maxHeapSize = "1280m"
    systemProperty("robolectric.offline", "true")
    systemProperty(
        "robolectric.dependency.dir",
        layout.buildDirectory.dir("robolectric-android-all").get().asFile.absolutePath,
    )
    systemProperty("robolectric.logging.enabled", "false")
    // Golden images of the map symbols (src/test/resources/golden) are written anew with -Prusmap.recordGoldens=true.
    systemProperty("rusmap.recordGoldens", providers.gradleProperty("rusmap.recordGoldens").getOrElse("false"))
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:data"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.maplibre.android)

    testImplementation(testFixtures(project(":core:domain")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.room.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    "robolectricRuntime"(libs.robolectric.android.all)
}
