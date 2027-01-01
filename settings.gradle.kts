rootProject.name = "dittocode"

pluginManagement {
    repositories {
        // The editor module host's build logic (plugin com.isycat.native), beside its modules: from it alone, so no
        // other repository is asked for it.
        exclusiveContent {
            forRepository { maven("https://repo.isycat.com") }
            filter { includeGroupAndSubgroups("com.isycat") }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
        mavenCentral()
    }
    val kotlin = Regex("""(?m)^kotlin\s*=\s*"([^"]+)"""").find(file("gradle/libs.versions.toml").readText())?.groupValues?.get(1)
        ?: throw GradleException("gradle/libs.versions.toml names no kotlin version")
    val host = Regex("""(?m)^editor-module-host\s*=\s*"([^"]+)"""").find(file("gradle/libs.versions.toml").readText())?.groupValues?.get(1)
        ?: throw GradleException("gradle/libs.versions.toml names no editor-module-host version")
    plugins {
        kotlin("jvm") version kotlin
        kotlin("plugin.compose") version kotlin
        id("com.isycat.native") version host
        id("com.isycat.packaging") version host
        id("com.isycat.enhanced-maven-publish") version "1.0.0"
        id("com.isycat.kotlin-compiler-multiplatform") version "0.2.0"
    }
}

plugins {
    kotlin("jvm") apply false
    kotlin("plugin.compose") apply false
}

dependencyResolutionManagement {
    repositories {
        // The editor module host and its toolkit (README of isycat/ditto-editor-module-host), from it alone.
        exclusiveContent {
            forRepository { maven("https://repo.isycat.com") }
            filter { includeGroupAndSubgroups("com.isycat") }
        }
        // Compose's AndroidX libraries are on Google's repository only.
        exclusiveContent {
            forRepository { google() }
            filter { includeGroupByRegex("""androidx\..*""") }
        }
        // The Gradle Tooling API, which the IDE reads Gradle builds with, is on Gradle's own repository only.
        exclusiveContent {
            forRepository { maven("https://repo.gradle.org/gradle/libs-releases") }
            filter { includeGroup("org.gradle") }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

// The code editors (ditto-ide), their native library (ditto-ide-native), the editor module any host program embeds
// (ditto-ide-module), and the standalone dittoCODE (ditto-ide-app).
include(":ditto-commonmark")
include(":ditto-ide")
// The Kotlin analysis and the Gradle model, apart from the editor.
include(":ditto-ide-analysis")
// Markdown's and Slang's language modules, on the code editors (IDE-137).
include(":ditto-ide-markdown")
include(":ditto-ide-slang")
include(":ditto-ide-mermaid")
include(":ditto-ide-svg")
// The JavaScript engine Mermaid runs in, for the JVM and native.
include(":ditto-ide-quickjs")
include(":ditto-ide-makefile")
include(":ditto-ide-kotlin")
include(":ditto-ide-kotl")
include(":ditto-ide-rust")
include(":ditto-ide-json")
include(":ditto-ide-yaml")
include(":ditto-ide-toml")
include(":ditto-ide-csv")
include(":ditto-ide-shell")
// dittoCODE's image viewer, an editor module of the standalone dittoCODE alone (IDE-146).
include(":ditto-ide-images")
// What the code editors' tests share (the off-screen scene a code view is tested in).
include(":ditto-ide-testing")
include(":ditto-ide-native")
// What a host in another runtime calls of ditto-ide: Kotlin checked in the JVM (docs/module-bridge.md in the host).
include(":ditto-ide-services")
// The Kotlin analysis compiled natively, which a native dittoCODE can carry in its Java's place (CODE-51).
include(":ditto-ide-kotlin-native")
// The same analysis as WebAssembly, for dittoCODE's page (CODE-68).
include(":ditto-ide-kotlin-web")
// Oniguruma built for the native targets: the TextMate grammars' expressions in a native dittoCODE.
include(":ditto-ide-oniguruma")
// The TextMate engine, for the JVM and native.
include(":ditto-ide-textmate")
include(":ditto-ide-module")
// dittoCODE's program in common code (its start page, its brand) and its native main on the host's native frame.
include(":ditto-ide-program")
include(":ditto-ide-program-library")
include(":ditto-ide-app")
include(":ditto-ide-go")
include(":ditto-ide-python")
include(":ditto-ide-java")
include(":ditto-ide-java-server")
include(":ditto-ide-c")
include(":ditto-ide-cpp")
include(":ditto-ide-typescript")
include(":ditto-ide-html")
include(":ditto-ide-css")
