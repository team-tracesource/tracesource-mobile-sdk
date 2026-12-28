import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion

// The Android plugin would bring a newer Kotlin.
buildscript {
    configurations.classpath {
        resolutionStrategy.eachDependency { if (requested.group == "org.jetbrains.kotlin") useVersion("2.1.20") }
    }
}

plugins {
    id("com.android.application") version "9.1.0"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

check(getKotlinPluginVersion() == "2.1.20") { "This would prove nothing about old Kotlin." }

android {
    namespace = "co.tracesource.sdk.oldest"
    compileSdk = 36
    defaultConfig { minSdk = 24 }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin.compilerOptions {
    jvmTarget.set(JvmTarget.JVM_11)
    optIn.add("kotlin.time.ExperimentalTime") // Instant was still experimental then
}

dependencies {
    implementation("co.tracesource.sdk:scheduling-ui:0.1.0")
    implementation("co.tracesource.sdk:tracesight-ui:0.1.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
