plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "com.jamesellette.trailmaster.core.integration"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 26
        // Session 19B: Strava. The client ID is public (it's in every sign-in link); the secret never comes
        // near the app: the sign-in service holds it (tools/auth-worker). No client ID, no Strava in the build.
        val stravaClientId = providers.environmentVariable("RIDGELINE_STRAVA_CLIENT_ID")
            .orElse(providers.gradleProperty("RIDGELINE_STRAVA_CLIENT_ID"))
            .orNull.orEmpty().filter { it.isDigit() }
        buildConfigField("String", "STRAVA_CLIENT_ID", "\"$stravaClientId\"")
        val authBaseUrl = providers.environmentVariable("RIDGELINE_AUTH_BASE_URL")
            .orElse(providers.gradleProperty("RIDGELINE_AUTH_BASE_URL"))
            .orElse("https://auth.ridgelinegps.com")
            .get().trimEnd('/')
        buildConfigField("String", "AUTH_BASE_URL", "\"$authBaseUrl\"")
        // Strava's API; overridable only to point a debug build at a local fake for testing.
        val stravaApiBase = providers.gradleProperty("RIDGELINE_STRAVA_API_BASE").orElse("https://www.strava.com/api/v3").get().trimEnd('/')
                require(stravaApiBase.startsWith("https://")) { "RIDGELINE_STRAVA_API_BASE must use https://" }
        buildConfigField("String", "STRAVA_API_BASE", "\"$stravaApiBase\"")
        // Session 22: the Live Locator backend (Supabase). The URL and publishable key are public by design;
        // row-level security on the server decides what each signed-in user can reach. No URL, no trip plans.
        fun publicSetting(name: String) = providers.environmentVariable(name).orElse(providers.gradleProperty(name)).orNull.orEmpty().trim()
        val supabaseUrl = publicSetting("RIDGELINE_SUPABASE_URL").trimEnd('/')
        require(supabaseUrl.isEmpty() || supabaseUrl.matches(Regex("https://[a-z0-9.-]+"))) { "RIDGELINE_SUPABASE_URL must be an https origin" }
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${publicSetting("RIDGELINE_SUPABASE_KEY").filter { it.isLetterOrDigit() || it in "_-." }}\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    api(project(":core:data"))
    implementation(project(":core:database"))
    // Session 24: the watch app, over Google's Wearable Data Layer.
    implementation(project(":core:watch"))
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.okhttp)
    // Session 19A: Health Connect (Samsung Health, Fitbit, Garmin Connect and others sync through it).
    api(libs.androidx.health.connect)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.room.runtime)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.okhttp.mockwebserver)
}
