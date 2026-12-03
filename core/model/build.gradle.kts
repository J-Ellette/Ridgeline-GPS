plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // StateFlow for the layer registry's user-added maps (Session 14B).
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}
