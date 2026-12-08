pluginManagement {
    repositories {
        if (providers.gradleProperty("iosOnly").orNull == "true") {
            mavenCentral()
            gradlePluginPortal()
        } else {
            google()
            mavenCentral()
            gradlePluginPortal()
        }
    }
}

val iosOnly = providers.gradleProperty("iosOnly").orNull == "true"
dependencyResolutionManagement {
    repositories {
        if (iosOnly) {
            mavenCentral()
            google()
        } else {
            google()
            mavenCentral()
            maven("https://jitpack.io") // usb-serial-for-android
        }
    }
}

rootProject.name = "meshsurvey"
include(":core", ":ui")
if (iosOnly) {
    rootProject.buildFileName = "build.ios.gradle.kts"
    project(":core").buildFileName = "build.ios.gradle.kts"
    project(":ui").buildFileName = "build.ios.gradle.kts"
} else {
    include(":desktopApp", ":androidApp")
}
