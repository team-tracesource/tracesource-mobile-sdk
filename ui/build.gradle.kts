plugins {
    id("sdk-library")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The one look that every ready Android screen takes. On iPhone it is TraceSourceUI, in swift/.
kotlin {
    android {}
    sourceSets {
        androidMain.dependencies {
            implementation(project(":core"))
            api(project.dependencies.platform(libs.compose.bom))
            api(libs.compose.material3)
        }
    }
}
