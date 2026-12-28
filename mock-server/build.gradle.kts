plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    application
}

// A tool for trying the SDK. It is never published.
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

application {
    mainClass.set("co.tracesource.sdk.mock.MainKt")
    applicationDefaultJvmArgs = listOf("-Djava.awt.headless=true")
}

val openApi = rootProject.layout.projectDirectory.dir("openapi")

tasks.processResources { from(openApi) }

tasks.test { useJUnitPlatform() }

dependencies {
    implementation(project(":tracesight-testing"))
    implementation(libs.serialization.json)
    implementation(libs.snakeyaml)
    testImplementation(project(":scheduling"))
    testImplementation(libs.kotlin.test)
    testImplementation(libs.ktor.client.okhttp)
}
