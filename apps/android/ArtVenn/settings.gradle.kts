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

rootProject.name = "ArtVenn"
include(":macrobenchmark", ":baselineprofile")
include(":app")
include(":design-system", ":core-model", ":core-network", ":core-reading")
