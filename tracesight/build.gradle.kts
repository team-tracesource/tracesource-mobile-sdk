plugins { id("sdk-multiplatform") }

// The logic of a photo check: picture checks, the check flow and photos that wait. No camera, no screens.
kotlin {
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") } // only for PictureTest
    // Robolectric runs the real Android picture code on the computer.
    android { withHostTest { isIncludeAndroidResources = true } }
    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            implementation(libs.serialization.json)
        }
        androidMain.dependencies { implementation(libs.exifinterface) }
        commonTest.dependencies {
            implementation(project(":tracesight-testing"))
            implementation(libs.kotlinx.io)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.robolectric)
            implementation(libs.junit)
        }
    }
}
