import ditto.gradle.opensWindows

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("com.isycat.native")
}

// HTML's language module (IDE-145): its colours through VS Code's grammar, its folds, its analysis from
// vscode-html-language-server and its preview by the system's own web engine (toolkit-webview), on the code editors
// (ditto-ide) as any language module is.
kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }
    linuxX64()
    mingwX64()
    macosArm64()

    // Linux and Windows draw through compose-native (composeNativeMain), macOS through Compose's own macOS build.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("native") {
                group("composeNative") {
                    withLinuxX64()
                    withMingwX64()
                }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":ditto-ide"))
            api(libs.editor.module.api.ui)
            implementation(libs.toolkit.webview)
            implementation(libs.kotlinx.serialization.json)
        }
        jvmMain.dependencies {
            api(libs.toolkit.ui)
            implementation(libs.compose.foundation)
        }
        jvmTest.dependencies {
            implementation(project(":ditto-ide-testing"))
            implementation(kotlin("test"))
            implementation(libs.compose.ui.test)
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
            runtimeOnly(libs.skiko.macos.x64)
            runtimeOnly(libs.skiko.macos.arm64)
            // The page's CSS and JavaScript are coloured by their modules' grammars, as in a program that has them.
            implementation(project(":ditto-ide-css"))
            implementation(project(":ditto-ide-typescript"))
        }
    }
}

tasks.withType<Test>().configureEach {
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices nor changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    systemProperty("ditto.ide.vscode.read", "false")
    // Nothing a test opens shows on the screen of whoever uses the machine.
    systemProperty("toolkit.offScreen", "true")
    // As the editor runs: AWT without Java2D's Direct3D pipeline.
    systemProperty("sun.java2d.d3d", "false")
    // What the tests drew (-Pditto.ide.captures=<directory>), where asked: the web engine draws a page, and on Linux needs a display to.
    providers.gradleProperty("ditto.ide.captures").orNull?.let {
        systemProperty("ditto.ide.captures", it)
        opensWindows()
    }
    useJUnitPlatform()
}

// compose-native publishes each native desktop's library alone: the code shared by Linux and Windows (composeNativeMain)
// compiles into each system's library, never as metadata of its own (as ditto-ide's).
tasks.matching { it.name == "compileComposeNativeMainKotlinMetadata" }.configureEach { enabled = false }
