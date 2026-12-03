plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

// File formats (GPX, KML/KMZ, GeoJSON, FIT, TCX, CSV): plain Kotlin, no Android, so every reader and
// writer is unit-tested on the JVM.
dependencies {
    api(project(":core:model"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
