// AGP 9 compiles Kotlin itself ("built-in Kotlin"); declaring the Kotlin plugin here only pins
// the Kotlin Gradle plugin version on the build classpath.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
