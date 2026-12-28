plugins { `kotlin-dsl` }

// Every plugin version comes from gradle/libs.versions.toml, once.
dependencies {
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.kotlin.serialization.plugin)
    implementation(libs.kotlin.compose.plugin)
    implementation(libs.android.gradle.plugin)
}
