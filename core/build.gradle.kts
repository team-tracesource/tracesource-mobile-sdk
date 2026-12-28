plugins { id("sdk-multiplatform") }

kotlin {
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies {
            api(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.kotlinx.io) // files; ktor already brings it
        }
        // Android and the JVM share OkHttp and java.io.
        val okhttpMain by creating {
            dependsOn(commonMain.get())
            dependencies { implementation(libs.ktor.client.okhttp) }
        }
        androidMain { dependsOn(okhttpMain) }
        jvmMain { dependsOn(okhttpMain) }
        appleMain.dependencies { implementation(libs.ktor.client.darwin) }
    }
}
