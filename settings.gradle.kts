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
        maven("https://jitpack.io")
    }
}

rootProject.name = "MultiSpace"
include(":common-protocol")
include(":repackager-core")
include(":container-engine")
include(":sandbox-shell")
include(":target-test-app")
include(":app")
