import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.cyclonedx)
}

// Security gate scans exactly what ships in the APK: dependency locking is
// enabled for the release runtime classpath, the lockfile is committed, and
// osv-scanner consumes it (see compose.yaml scan-deps). Build-tool deps
// (detekt/AGP/SDK internals) never reach devices and stay out of the gate.
configurations.configureEach {
    if (name == "releaseRuntimeClasspath") {
        resolutionStrategy.activateDependencyLocking()
    }
}

// Conditional release signing (docs/PUBLISHING.md): when release/keystore.properties
// exists (created by scripts/release.sh init locally, or by CI from secrets), the
// release buildType signs with it; when absent — CI runs and contributors' builds —
// the release APK stays unsigned exactly as before, no error. The keystore/properties
// are gitignored and must be the SAME key forever: updates install only over APKs
// signed with the same key (system installer signature continuity).
val releaseKeystore =
    Properties().apply {
        val f = rootProject.file("release/keystore.properties")
        if (f.exists()) {
            f.inputStream().use { load(it) }
        }
    }

android {
    namespace = "com.carcarehelper.app"
    // 37.1 — minor SDK releases need the CompileSdkSpec block (int cannot
    // express the minor; AGP 8.13+). Keep in sync with docker/Dockerfile.
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 1
            }
    }

    defaultConfig {
        applicationId = "com.carcarehelper.app"
        minSdk = 26
        targetSdk = 37
        // Derived: major*10000 + minor*100 + patch → 0.1.0 = 100.
        versionCode = 200
        versionName = "0.2.0"
    }

    signingConfigs {
        if (!releaseKeystore.isEmpty) {
            create("release") {
                storeFile = rootProject.file(releaseKeystore.getProperty("storeFile"))
                storePassword = releaseKeystore.getProperty("storePassword")
                keyAlias = releaseKeystore.getProperty("keyAlias")
                keyPassword = releaseKeystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (!releaseKeystore.isEmpty) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            // Robolectric + Compose UI tests on the JVM
            isIncludeAndroidResources = true
            all { test ->
                // Fresh JVM per test class: past ~260 tests, cross-class state
                // bleed (Compose/Robolectric statics) made DIFFERENT tests
                // flake on different full runs. Isolation costs a couple of
                // minutes and buys deterministic greens.
                test.forkEvery = 1
                // Gradle's default 512m is too tight for a fork that boots the
                // Robolectric sandbox + Compose + Room: near the ceiling, GC
                // storms starved repository-write coroutines so hard that
                // "click Save/Delete then wait for the row" tests timed out on
                // DIFFERENT victims in different full runs (10s or 30s — the
                // write never landed), while the same classes passed solo.
                test.maxHeapSize = "2g"
            }
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/detekt.yml"))
}

dependencies {
    // Shared KMP domain module (phase 1 of docs/ios-port.md) — hosts core/
    // logic; same package com.carcarehelper.app.core, no import churn.
    implementation(project(":shared"))
    // core/ signatures speak kotlinx.datetime; shared's implementation-scoped
    // dep is not exported, and the boundary converters (core/KdxDates.kt)
    // need the types at compile time.
    implementation(libs.kotlinx.datetime)

    implementation(libs.androidx.core.ktx)
    // AppCompatActivity + AppCompatDelegate per-app locales (language switcher).
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    // App-shell navigation: Jetpack Navigation 3 (navigation-3 skill).
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    // BOM-managed icon set for NavigationBar items (material3 1.4 dropped transitive icons).
    implementation(libs.compose.material.icons.core)
    debugImplementation(libs.compose.ui.tooling)

    // Room runtime for the framework-SQLite builder (Room.databaseBuilder in
    // CarCareApp). Entities/DAOs/database/compiler moved to :shared (Room-KMP,
    // phase 2 of docs/ios-port.md); schema export is configured there too.
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)

    // Background reminder checks (notifications workstream) — persisted
    // periodic work, no network involved.
    implementation(libs.work.runtime.ktx)

    // kotlinx-serialization-json: org.json (Android framework) replacement in
    // the MyCar import parser — tree navigation only, no @Serializable codegen,
    // no serialization compiler plugin (iOS-port phase 1, docs/ios-port.md).
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.work.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)

    detektPlugins(libs.detekt.compose.rules)
}
