pluginManagement {
    repositories {
        // Google's mirror of Maven Central first: Central answers many requests at once with 429.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "kmpdemo"
include(":shared", ":app", ":core", ":lib")
