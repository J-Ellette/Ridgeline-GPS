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
    ":feature:map",
    ":feature:trails",
    ":feature:planner",
    ":feature:record",
    ":feature:offline",
    ":feature:safety",
    ":feature:profile",
    ":wear",
)
