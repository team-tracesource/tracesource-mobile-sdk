plugins {
    id("sdk-library")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Android Jetpack Compose Help UI. The iPhone screen is SwiftUI (TraceSourceHelpUI) in swift/.
kotlin {
    android {
        androidResources { enable = true }
        withHostTest { isIncludeAndroidResources = true }
    }
    sourceSets {
        androidMain.dependencies {
            api(project(":help"))
            api(project(":ui"))
            implementation(libs.lifecycle.runtime.compose)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.robolectric)
            implementation(libs.coroutines.test)
            implementation(libs.compose.ui.test.junit4)
            implementation(libs.compose.ui.test.manifest)
        }
    }
}

// Help must never pull camera dependencies or TraceSight into a host app.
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
        check(names.none { "androidx.camera" in it || "tracesight" in it }) { "Help Compose carries the camera: $names" }
    }
}
tasks.named("check") { dependsOn(hasNoCamera) }
