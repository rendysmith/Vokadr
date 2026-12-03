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

rootProject.name = "Vokadr"
include(":core")
// `-PcoreOnly` lets you run the pure-Kotlin tests on a machine without the Android SDK.
if (!providers.gradleProperty("coreOnly").isPresent) {
    include(":app")
}
