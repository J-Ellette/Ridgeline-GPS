pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "RidgelineGPS"

include(
    ":app",
    ":core:model",
    ":core:data",
    ":core:database",
    ":core:location",
    ":core:ui",
    ":core:interop",
    ":core:integration",
    ":core:guardian",
    ":core:watch",
    ":brouter",
    ":feature:map",
    ":feature:trails",
    ":feature:planner",
    ":feature:record",
    ":feature:offline",
    ":feature:account",
    ":feature:safety",
    ":feature:profile",
    ":feature:guardian",
    ":feature:firstaid",
    ":feature:historic",
    ":wear",
)

// Vendored third-party code lives under third_party/.
project(":brouter").projectDir = file("third_party/brouter")
