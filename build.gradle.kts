plugins {
    alias(libs.plugins.android.application) apply false
    // AGP 9 compiles Kotlin itself; this only puts the Kotlin version from libs.versions.toml on the classpath.
    alias(libs.plugins.kotlin.android) apply false
}
