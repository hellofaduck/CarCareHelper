// AGP 9 uses built-in Kotlin: the org.jetbrains.kotlin.android plugin is NOT applied.
// The embedded Kotlin version is pinned by putting KGP on the classpath; the Compose
// Compiler plugin (version-matched to that Kotlin) is still required for compose.
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.cyclonedx) apply false
}
