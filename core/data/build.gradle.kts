plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "com.jamesellette.trailmaster.core.data"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 26
        // Public base URL of our map host (Cloudflare R2). Not a secret; empty means no Ridgeline Outdoors map.
        val mapBaseUrl = providers.environmentVariable("RIDGELINE_MAP_BASE_URL")
            .orElse(providers.gradleProperty("RIDGELINE_MAP_BASE_URL"))
            .orElse(providers.gradleProperty("R2_PUBLIC_URL"))
            .orNull.orEmpty().trimEnd('/')
        buildConfigField("String", "MAP_BASE_URL", "\"$mapBaseUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:database"))
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    api(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    // Trail files and their manifest (Session 10).
    implementation(libs.kotlinx.serialization.json)
    api(project(":core:interop"))
    // Route planning on the phone (Session 15).
    implementation(project(":brouter"))
    // Map tiles: the shared HTTP client and offline downloads (Session 8).
    api(libs.okhttp)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // Session D03: Guardian's feeds, against a local server.
    testImplementation(libs.okhttp.mockwebserver)
    // Session 23E: backup and sync tested against a real (in-memory) database.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.room.runtime)
}
