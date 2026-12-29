// Top-level build file where you can add configuration options common to all sub-projects/modules.
buildscript {
    dependencies {
        // Override AGP's bundled Kotlin compiler (2.2.x) to read 2.4.0 metadata from Firebase/GoogleID libraries
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin") {
            version {
                strictly("2.4.20")
            }
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.google.gms.google.services) apply false
}