import io.sentry.android.gradle.extensions.InstrumentationFeature
import io.sentry.android.gradle.instrumentation.logcat.LogcatLevel

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.sentry.android)
}

/**
 * Secrets never live in the repository. CI passes them as environment variables (from GitHub
 * Secrets); local builds can set the same names in ~/.gradle/gradle.properties.
 */
fun secret(name: String): String? =
    providers.environmentVariable(name).orElse(providers.gradleProperty(name)).orNull?.takeIf { it.isNotBlank() }

val releaseKeystore = secret("RIDGELINE_KEYSTORE_FILE")
val sentryAuthToken = secret("SENTRY_AUTH_TOKEN")

android {
    namespace = "com.jamesellette.trailmaster"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.jamesellette.trailmaster"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Empty when not configured: crash reporting then stays off.
        buildConfigField("String", "SENTRY_DSN", "\"${secret("SENTRY_DSN").orEmpty()}\"")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = secret("RIDGELINE_KEYSTORE_PASSWORD")
                keyAlias = secret("RIDGELINE_KEY_ALIAS")
                keyPassword = secret("RIDGELINE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without a keystore (e.g. a contributor's machine) the release build is left unsigned.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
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

sentry {
    org = "ridgeline-gps"
    projectName = "ridgeline-gps-android"
    authToken = sentryAuthToken

    // R8 mappings make release stack traces readable. Uploading needs SENTRY_AUTH_TOKEN (CI only).
    includeProguardMapping = true
    autoUploadProguardMapping = sentryAuthToken != null
    includeSourceContext = sentryAuthToken != null
    // No native code of our own; MapLibre's native frames come with its own symbols.
    uploadNativeSymbols = false
    // Don't send build telemetry about this project to Sentry.
    telemetry = false

    tracingInstrumentation {
        enabled = true
        features = setOf(InstrumentationFeature.DATABASE, InstrumentationFeature.COMPOSE)
        logcat {
            enabled = true
            minLevel = LogcatLevel.WARNING
        }
    }

    // Versions come from the catalog's BOM below instead.
    autoInstallation {
        enabled = false
    }
}

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:database"))
    implementation(project(":core:integration"))
    // Session D03: Guardian, alerts for where you are.
    implementation(project(":core:guardian"))
    implementation(project(":core:location"))
    implementation(project(":core:model"))
    implementation(project(":core:ui"))
    implementation(project(":feature:map"))
    implementation(project(":feature:trails"))
    implementation(project(":feature:planner"))
    implementation(project(":feature:record"))
    implementation(project(":feature:offline"))
    implementation(project(":feature:account"))
    implementation(project(":feature:safety"))
    implementation(project(":feature:profile"))
    implementation(project(":feature:firstaid"))
    implementation(project(":feature:historic"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    implementation(platform(libs.sentry.bom))
    implementation(libs.sentry.android)
    implementation(libs.sentry.compose.android)
    debugImplementation(libs.androidx.compose.ui.tooling)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
