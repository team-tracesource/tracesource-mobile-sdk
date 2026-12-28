plugins { id("sdk-library") }

// The Android camera, and nothing else. This is the only module that asks for the camera permission.
kotlin {
    android {}
    sourceSets {
        androidMain.dependencies {
            api(project(":tracesight"))
            api(libs.camerax.view)
            implementation(libs.camerax.camera2)
            implementation(libs.camerax.lifecycle)
        }
    }
}
