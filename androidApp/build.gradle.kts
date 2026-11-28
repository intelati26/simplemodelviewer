plugins {
    id("com.android.application") version "8.9.3"
    kotlin("android") version "2.2.20"
    kotlin("plugin.compose") version "2.2.20"
    kotlin("plugin.serialization") version "2.2.20"
}

base { archivesName.set("simplemodelview") }

android {
    namespace = "io.github.intelati26.simplemodelview"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.intelati26.simplemodelview"
        minSdk = 26
        targetSdk = 35
        versionCode = 20
        versionName = "0.5.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_static") } }
    }

    externalNativeBuild { cmake { path = file("../core/CMakeLists.txt") } }

    // releases are signed with one fixed key (RELEASE_KEYSTORE / RELEASE_KEYSTORE_PASSWORD in the environment: the release workflow's secrets), so each release
    // installs over the last; without them (a plain local build) the release is left unsigned
    val releaseKeystore = System.getenv("RELEASE_KEYSTORE")
    // dev (debug) builds have their own fixed key too (DEBUG_KEYSTORE / DEBUG_KEYSTORE_PASSWORD: the android workflow's secrets): a CI runner makes up a new debug key on every run,
    // and Android will not install a build over one signed with another key ("App not installed"). Without them (a local build, a fork's pull request) the default debug key is used.
    val devKeystore = System.getenv("DEBUG_KEYSTORE")?.takeIf { file(it).exists() }
    signingConfigs {
        if (devKeystore != null) create("dev") {
            storeFile = file(devKeystore)
            storePassword = System.getenv("DEBUG_KEYSTORE_PASSWORD")
            keyAlias = "dev"
            keyPassword = System.getenv("DEBUG_KEYSTORE_PASSWORD")
        }
        if (releaseKeystore != null) create("release") {
            storeFile = file(releaseKeystore)
            storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
            keyAlias = "release"
            keyPassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        debug {
            // the alpha app: a separate app next to the release (beta) one, for the builds of the Actions; both can be installed, and neither replaces the other
            applicationIdSuffix = ".alpha"
            versionNameSuffix = "-alpha"
            signingConfigs.findByName("dev")?.let { signingConfig = it }
        }
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            if (project.hasProperty("debuggableRelease")) isDebuggable = true      // a minified build that run-as can read, for testing only
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }

    // the platform-independent Kotlin (catalog, Zarr metadata, repository) is shared with the iOS target, so compile it in directly
    sourceSets["main"].kotlin.srcDir("../shared/src/commonMain/kotlin")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.car.app:app:1.7.0")          // Android Auto: the weather category (WeatherCarService)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    testImplementation("junit:junit:4.13.2")             // plain JVM tests of the app's own helpers (RainHistory)

    // UI tests that run on a device / emulator (./gradlew :androidApp:connectedDebugAndroidTest)
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
