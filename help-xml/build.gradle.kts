plugins {
    id("sdk-library")
}

// Pure Android XML Views Help UI (no Jetpack Compose, no Camera).
kotlin {
    android {
        androidResources { enable = true }
        withHostTest { isIncludeAndroidResources = true }
    }
    sourceSets {
        androidMain.dependencies {
            api(project(":help"))
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.robolectric)
            implementation(libs.coroutines.test)
        }
    }
}

// Help XML must never pull camera, TraceSight, or Jetpack Compose dependencies.
val hasNoCamera = tasks.register("hasNoCamera") {
    val parts = configurations.named("androidRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent }
    doLast {
        val seen = mutableSetOf<org.gradle.api.artifacts.result.ResolvedComponentResult>()
        fun add(part: org.gradle.api.artifacts.result.ResolvedComponentResult) {
            if (seen.add(part)) part.dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>().forEach { add(it.selected) }
        }
        add(parts.get())
        val names = seen.map { it.id.displayName }
        check(names.size > 5) { "This check looked at nothing." }
        check(names.none { "androidx.camera" in it || "tracesight" in it }) { "Help XML carries the camera: $names" }
        check(names.none { "androidx.compose" in it }) { "Help XML unexpectedly pulls Compose: $names" }
    }
}
tasks.named("check") { dependsOn(hasNoCamera) }
