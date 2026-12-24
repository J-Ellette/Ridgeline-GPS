plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.kotlin.serialization)
}

// Firebase is opt-in per variant. Ordinary builds contain neither the SDK nor its receiver.
val pilotFile = rootProject.file("app/src/debug/google-services.json")
val pilot = pilotFile.isFile || providers.gradleProperty("guardianFcmCompileTest").orNull == "true"
val releaseFile = rootProject.file("app/src/release/google-services.json")
val releasePush = releaseFile.isFile || providers.gradleProperty("guardianFcmReleaseCompileTest").orNull == "true"

// Session D03: Guardian, alerts for where you are. Its own module so the stand-alone Guardian app can reuse it.
android {
    namespace = "com.jamesellette.trailmaster.core.guardian"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 26
    }

    sourceSets["release"].apply {
        kotlin.srcDir(if (releasePush) "src/fcm/java" else "src/disabled/java")
        if (releasePush) manifest.srcFile("src/fcm/AndroidManifest.xml")
    }
    sourceSets["debug"].apply {
        kotlin.srcDir(if (pilot) "src/fcm/java" else "src/disabled/java")
        if (pilot) manifest.srcFile("src/fcm/AndroidManifest.xml")
    }
    buildFeatures { buildConfig = true }
    fun configure(file: java.io.File, variant: String, packageName: String) {
        val config = if (file.isFile) groovy.json.JsonSlurper().parse(file) as Map<*, *> else null
        val info = config?.get("project_info") as? Map<*, *>
        val client = (config?.get("client") as? List<*>)?.map { it as Map<*, *> }?.singleOrNull {
            val ci = it["client_info"] as Map<*, *>
            (ci["android_client_info"] as? Map<*, *>)?.get("package_name") == packageName
        }
        if (config != null) require(client != null) { "Use the Outdoors $variant Firebase registration" }
        val keys = client?.get("api_key") as? List<*>
        val values = mapOf(
            "PROJECT" to info?.get("project_id"),
            "SENDER" to info?.get("project_number"),
            "APP" to (client?.get("client_info") as? Map<*, *>)?.get("mobilesdk_app_id"),
            "KEY" to (keys?.firstOrNull() as? Map<*, *>)?.get("current_key"),
        )
        values.forEach { (name, value) ->
            require(config == null || value is String && value.isNotBlank()) { "Missing Firebase $name" }
            buildTypes.getByName(variant).buildConfigField("String", "FCM_$name", groovy.json.JsonOutput.toJson(value ?: ""))
        }
    }
    if (pilot) configure(pilotFile, "debug", "com.jamesellette.trailmaster.debug")
    if (releasePush) configure(releaseFile, "release", "com.jamesellette.trailmaster")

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
    if (pilot) {
        debugImplementation(platform(libs.firebase.bom))
        debugImplementation(libs.firebase.messaging)
    }
    if (releasePush) {
        releaseImplementation(platform(libs.firebase.bom))
        releaseImplementation(libs.firebase.messaging)
    }
    api(project(":core:data"))
    api(project(":core:model"))
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.okhttp.mockwebserver)
}
