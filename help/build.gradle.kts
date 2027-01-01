plugins { id("sdk-multiplatform") }

kotlin {
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            implementation(libs.serialization.json)
            implementation(libs.ktor.client.core)
        }
        val okhttpMain by creating {
            dependsOn(commonMain.get())
            dependencies { implementation(libs.ktor.client.okhttp) }
        }
        androidMain { dependsOn(okhttpMain) }
        jvmMain { dependsOn(okhttpMain) }
        appleMain.dependencies { implementation(libs.ktor.client.darwin) }
    }
}
