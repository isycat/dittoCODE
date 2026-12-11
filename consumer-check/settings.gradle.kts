// A program that takes dittoCODE's published modules as any other program does (com.isycat:ditto-ide, ditto-ide-module,
// ditto-ide-native, its test fixtures, its sources and JDK parameter names), resolved from the stage a publish has built
// (-Pstage=<directory>) and compiled against, before anything is uploaded (scripts/publication-check.py, docs/HANDOVER.md).
rootProject.name = "consumer-check"

val catalog = file("../gradle/libs.versions.toml").readText()
fun versionOf(name: String) = Regex("""(?m)^$name\s*=\s*"([^"]+)"""").find(catalog)?.groupValues?.get(1)
    ?: throw GradleException("gradle/libs.versions.toml names no $name version")
val stage = providers.gradleProperty("stage").orNull ?: throw GradleException("-Pstage=<the publish's stage directory> is needed")

pluginManagement {
    val catalogText = file("../gradle/libs.versions.toml").readText()
    val kotlin = Regex("""(?m)^kotlin\s*=\s*"([^"]+)"""").find(catalogText)!!.groupValues[1]
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        kotlin("jvm") version kotlin
        kotlin("plugin.compose") version kotlin
    }
}

dependencyResolutionManagement {
    repositories {
        // The modules this publish is about: from the stage alone, so a resolution never falls back on an earlier release.
        exclusiveContent {
            forRepository { maven(uri(stage)) }
            filter { includeModuleByRegex("com\\.isycat", "ditto-(ide|commonmark).*") }
        }
        // The host and toolkit they stand on, as published.
        exclusiveContent {
            forRepository { maven("https://repo.isycat.com") }
            // Not the modules above: two exclusive repositories claiming one module leave it in neither.
            filter {
                includeGroupByRegex("""com\.isycat\..*""")
                includeModuleByRegex("com\\.isycat", "(?!ditto-(ide|commonmark)).*")
            }
        }
        exclusiveContent {
            forRepository { google() }
            filter { includeGroupByRegex("""androidx\..*""") }
        }
        exclusiveContent {
            forRepository { maven("https://repo.gradle.org/gradle/libs-releases") }
            filter { includeGroup("org.gradle") }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

gradle.extra["ditto.version"] = providers.gradleProperty("version").orNull ?: throw GradleException("-Pversion=<the publish's version> is needed")
