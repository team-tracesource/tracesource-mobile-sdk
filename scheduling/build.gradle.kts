plugins { id("sdk-multiplatform") }

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(libs.datetime) // LocalDate and TimeZone are in the public API
            implementation(libs.serialization.json)
        }
    }
}
