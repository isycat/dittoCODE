// Browser live demo for kotl powered by dittoCODE's real CodeView/CodeEditor on Kotlin/Wasm.
import org.gradle.api.file.ArchiveOperations
import org.jetbrains.kotlin.gradle.targets.js.ir.DefaultIncrementalSyncTask
import javax.inject.Inject

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
}

kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            testTask { enabled = false }
            commonWebpackConfig {
                outputFileName = "kotl-demo.js"
            }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotl.interpreter)
            implementation(libs.kotl.stdlib)
            implementation("org.jetbrains.compose.runtime:runtime:${libs.versions.compose.get()}")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        wasmJsMain.dependencies {
            implementation(project(":ditto-ide"))
            implementation(project(":ditto-ide-kotlin"))
            implementation(libs.toolkit.widgets)
            implementation(libs.kotlinx.coroutines.core)
            implementation("org.jetbrains.compose.foundation:foundation:${libs.versions.compose.get()}")
            implementation("org.jetbrains.compose.ui:ui:${libs.versions.compose.get()}")
        }
    }
}

abstract class DemoArchives @Inject constructor(val operations: ArchiveOperations)

// Unpack Skiko's wasm runtime + Toolkit Symbols font via a static helper so configuration cache does not capture the script.
object DemoBundles {
    fun configure(project: Project, skikoVersion: String, hostVersion: String, ideResourcesDir: java.io.File) = with(project) {
        val wasmSkiko = configurations.create("wasmSkiko") {
            isCanBeConsumed = false
            isTransitive = false
        }
        dependencies.add(wasmSkiko.name, "org.jetbrains.skiko:skiko-wasm-js:$skikoVersion:skiko-runtime")

        val symbolsFont = configurations.create("symbolsFont") {
            isCanBeConsumed = false
            isTransitive = false
        }
        dependencies.add(symbolsFont.name, "com.isycat:toolkit-widgets-jvm:$hostVersion")

        val archives = objects.newInstance(DemoArchives::class.java).operations
        val skikoFiles = files(wasmSkiko.elements.map { jars -> jars.map { archives.zipTree(it.asFile).matching { include("*.mjs", "*.wasm") } } })
        tasks.withType(DefaultIncrementalSyncTask::class.java).configureEach {
            if (name.startsWith("wasmJs") && "Executable" in name) from.from(skikoFiles)
        }

        val symbolsFontTree = files(symbolsFont.elements.map { jars -> jars.map { archives.zipTree(it.asFile).matching { include("fonts/toolkit-symbols.ttf") } } })
        tasks.named<ProcessResources>("wasmJsProcessResources") {
            from(ideResourcesDir.resolve("fonts")) {
                include("SourceCodePro-Regular.ttf", "SourceCodePro-Bold.ttf", "SourceCodePro-It.ttf", "SourceCodePro-BoldIt.ttf")
                into("fonts")
            }
            from(ideResourcesDir.resolve("themes")) {
                include("isycat.icls")
                into("themes")
            }
            from(ideResourcesDir.resolve("schemes")) {
                include(
                    "Darcula.xml",
                    "Darcula_Kotlin.xml",
                    "IntelliJComposeColorSchemeDarcula.xml",
                    "YAMLDarcula.xml",
                    "MarkdownDarcula.xml",
                    "MarkdownDefault.xml",
                    "RustDarcula.xml",
                )
                into("schemes")
            }
            from(symbolsFontTree)
        }
    }
}

DemoBundles.configure(
    project,
    skikoVersion = libs.versions.skiko.get(),
    hostVersion = libs.versions.editor.module.host.get(),
    ideResourcesDir = project(":ditto-ide").file("src/jvmMain/resources/ditto/ide"),
)
