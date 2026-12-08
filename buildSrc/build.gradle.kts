// dittoCODE's own build logic: the pinned Slang compiler its tests check shaders with.
plugins {
    `kotlin-dsl`
}

repositories {
    maven("https://maven-central.storage-download.googleapis.com/maven2/")
    gradlePluginPortal()
}
