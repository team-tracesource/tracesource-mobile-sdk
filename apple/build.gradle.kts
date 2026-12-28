import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

// The one framework for every TraceSource product on iPhone. A new product joins `products` here:
// a second framework would ship the Kotlin runtime twice.
plugins { id("org.jetbrains.kotlin.multiplatform") }

kotlin {
    explicitApi()

    val products = listOf(":core", ":scheduling", ":tracesight")
    val framework = XCFramework("TraceSourceKit")
    listOf(iosArm64(), iosSimulatorArm64(), macosArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "TraceSourceKit"
            isStatic = true
            binaryOption("bundleId", "co.tracesource.sdk.kit")
            products.forEach { export(project(it)) }
            framework.add(this)
        }
    }

    sourceSets {
        all { languageSettings.optIn("co.tracesource.sdk.InternalTraceSourceApi") }
        appleMain.dependencies { products.forEach { api(project(it)) } }
    }
}
