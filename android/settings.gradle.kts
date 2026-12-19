pluginManagement {
    repositories {
        providers.gradleProperty("ieyMirror").orNull?.let { maven(it) }
        mavenCentral()
        google()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        providers.gradleProperty("ieyMirror").orNull?.let { maven(it) }
        mavenCentral()
        google()
    }
}

rootProject.name = "IEY Android"

include(":app")
