// A partner's app on the oldest Kotlin we support. It takes the SDK as published, not as source.
rootProject.name = "oldest-kotlin"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        maven("../../build/repo") { content { includeGroup("co.tracesource.sdk") } }
        google()
        mavenCentral()
    }
}
