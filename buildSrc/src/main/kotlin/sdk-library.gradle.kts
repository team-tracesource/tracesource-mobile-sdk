import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

// What every published Kotlin module shares: Android 24, a deliberate public API, and a check on it.
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    `maven-publish`
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun version(name: String) = catalog.findVersion(name).get().requiredVersion

@OptIn(ExperimentalAbiValidation::class)
kotlin {
    explicitApi()

    // So apps on an older Kotlin can use us. The app in tests/oldest-kotlin proves it.
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_2)
        apiVersion.set(KotlinVersion.KOTLIN_2_2)
        optIn.add("kotlin.time.ExperimentalTime")
    }
    coreLibrariesVersion = version("kotlin-oldest-stdlib")

    sourceSets.all { languageSettings.optIn("co.tracesource.sdk.InternalTraceSourceApi") }

    // `check` fails when the public API changes. If you meant it: ./gradlew updateKotlinAbi
    abiValidation {
        filters {
            exclude {
                annotatedWith.add("co.tracesource.sdk.InternalTraceSourceApi")
                byNames.addAll("co.tracesource.sdk.internal.**", "co.tracesource.sdk.*.internal.**")
            }
        }
    }

    android {
        namespace = "co.tracesource.sdk." + project.name.replace('-', '.')
        compileSdk = version("android-compileSdk").toInt()
        minSdk = version("android-minSdk").toInt()
        // Dates need java.time, which Android has only from 26. This makes the partner's build
        // say so, instead of the app crashing on 24 and 25.
        enableCoreLibraryDesugaring = true
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }
}

dependencies { "coreLibraryDesugaring"(catalog.findLibrary("desugar").get()) }

// No remote on purpose: where the SDK is published is not decided yet. This writes to build/repo.
publishing {
    repositories {
        maven {
            name = "build"
            url = uri(rootProject.layout.buildDirectory.dir("repo"))
        }
    }
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("TraceSource mobile SDK: ${project.name}")
            description.set("TraceSource scheduling and photo checks for Android and iPhone apps.")
            url.set("https://tracesource.co")
        }
    }
}
