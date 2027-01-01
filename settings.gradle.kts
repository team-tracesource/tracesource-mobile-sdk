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

include(":core", ":ui")
include(":help", ":help-compose", ":help-xml")
include(":scheduling", ":scheduling-ui")
include(":tracesight", ":tracesight-camera", ":tracesight-ui")
include(":tracesight-testing") // made-up items and answers, never published
include(":apple") // the one XCFramework
include(":mock-server")
include(":sample-android")
project(":sample-android").projectDir = file("samples/android")
