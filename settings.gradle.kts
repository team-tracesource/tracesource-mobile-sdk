rootProject.name = "tracesource-mobile-sdk"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":core", ":scheduling", ":scheduling-ui")
include(":apple") // the one XCFramework
include(":mock-server")
include(":sample-android")
project(":sample-android").projectDir = file("samples/android")
