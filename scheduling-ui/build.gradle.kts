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
            api(project.dependencies.platform(libs.compose.bom))
            api(libs.compose.material3)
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
