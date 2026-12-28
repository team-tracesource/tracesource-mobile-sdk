plugins {
    id("sdk-library")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Android only. The iPhone screens are SwiftUI, in swift/.
kotlin {
    android {
        androidResources { enable = true }
        withHostTest { isIncludeAndroidResources = true }
    }
    sourceSets {
        androidMain.dependencies {
            api(project(":tracesight"))
            api(project(":ui"))
            implementation(project(":tracesight-camera"))
            implementation(libs.activity.compose)
            implementation(libs.lifecycle.runtime.compose)
        }
        getByName("androidHostTest").dependencies {
            implementation(project(":mock-server"))
            implementation(project(":tracesight-testing"))
            implementation(libs.ktor.client.okhttp)
            implementation(libs.junit)
            implementation(libs.robolectric)
            implementation(libs.compose.ui.test.junit4)
            implementation(libs.compose.ui.test.manifest)
        }
    }
}
