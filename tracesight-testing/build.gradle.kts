plugins { id("sdk-multiplatform") }

// A drawn item, a camera that looks at it, and the server's side of a check. For our tests, the mock
// server and the sample. Never published.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":tracesight"))
            api(libs.serialization.json)
        }
    }
}

tasks.withType<AbstractPublishToMaven>().configureEach { enabled = false }
