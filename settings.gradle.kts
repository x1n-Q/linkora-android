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

rootProject.name = "LinkoraMobile"
include(":app")
include(":runtime-node")
include(":runtime-php")
include(":runtime-sqlite")
include(":runtime-python")
include(":runtime-nginx")
include(":runtime-postgresql")
include(":runtime-openjdk")
include(":runtime-mariadb")
include(":runtime-connector")
include(":module-contract")
include(":runtime-sdk")
include(":extension-sdk")
include(":runtime-bun-modular")
include(":sample-extension")
include(":pc-control-contract")
include(":pc-control")
