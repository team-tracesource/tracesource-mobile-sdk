import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The modules that hold the logic, for Android and iPhone.
plugins {
    id("sdk-library")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun library(name: String) = catalog.findLibrary(name).get()

kotlin {
    iosArm64()
    iosSimulatorArm64()
    macosArm64() // so the Swift package can be tested without a simulator
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_11) } } // fast tests

    sourceSets {
        all { languageSettings.optIn("co.tracesource.sdk.InternalTraceSourceApi") }
        commonTest.dependencies {
            implementation(library("kotlin-test"))
            implementation(library("coroutines-test"))
            implementation(library("ktor-client-mock"))
        }
    }
}
