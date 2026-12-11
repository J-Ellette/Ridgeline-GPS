plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

// What the phone and the watch say to each other (Session 24): plain Kotlin, shared by both apps, so the
// two sides can't drift apart and the format is unit-tested on the JVM.
dependencies {
    api(project(":core:model"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
