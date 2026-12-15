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

rootProject.name = "EarBudsGlobal"
include(":app")

include(":protocol", ":integration", ":hyperears-runtime")
project(":protocol").projectDir = file("hyperears/protocol")
project(":integration").projectDir = file("hyperears/integration")
project(":hyperears-runtime").projectDir = file("hyperears/runtime")
