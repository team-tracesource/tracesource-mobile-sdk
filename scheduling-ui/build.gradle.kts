plugins {
    id("sdk-library")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Android only. The iPhone screen is SwiftUI, in swift/.
kotlin {
    android {
        androidResources { enable = true }
        // Robolectric draws the real screen on the computer, so no emulator is needed.
        withHostTest { isIncludeAndroidResources = true }
    }
    sourceSets {
        androidMain.dependencies {
            api(project(":scheduling"))
            api(project(":ui"))
            implementation(libs.lifecycle.runtime.compose)
        }
        getByName("androidHostTest").dependencies {
            implementation(project(":mock-server"))
            implementation(libs.junit)
            implementation(libs.robolectric)
            implementation(libs.compose.ui.test.junit4)
            implementation(libs.compose.ui.test.manifest)
        }
    }
}

// An app that only shows shifts must not ask for the camera.
val hasNoCamera = tasks.register("hasNoCamera") {
    val parts = configurations.named("androidRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent }
    doLast {
        val seen = mutableSetOf<org.gradle.api.artifacts.result.ResolvedComponentResult>()
        fun add(part: org.gradle.api.artifacts.result.ResolvedComponentResult) {
            if (seen.add(part)) part.dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>().forEach { add(it.selected) }
        }
        add(parts.get())
        val names = seen.map { it.id.displayName }
        check(names.size > 20) { "This check looked at nothing." }
        check(names.none { "androidx.camera" in it || "tracesight" in it }) { "Scheduling carries the camera: $names" }
    }
}
tasks.named("check") { dependsOn(hasNoCamera) }
