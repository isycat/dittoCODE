plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("com.isycat.native")
}

// SVG's language module (IDE-146): its files are text, coloured by VS Code's XML grammar, with the picture they are in
// Split and Preview, drawn by resvg (the native IDE library, ditto-ide-native), in a page by the browser.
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
            group("desktop") {
                withJvm()
                group("native") {
                    group("composeNative") {
                        withLinuxX64()
                        withMingwX64()
                    }
                    withMacosArm64()
                }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":ditto-ide"))
            api(libs.editor.module.api.ui)
            implementation(libs.kotlinx.coroutines.core)
        }
        getByName("desktopMain").dependencies {
            implementation(project(":ditto-ide-native"))
        }
        wasmJsMain.dependencies {
            implementation(libs.toolkit.widgets)
        }
        wasmJsTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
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
        }
    }
}

tasks.withType<Test>().configureEach {
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices nor changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    systemProperty("ditto.ide.gradle.read", "false")
    systemProperty("ditto.ide.vscode.read", "false")
    // Nothing a test opens shows on the screen of whoever uses the machine.
    systemProperty("toolkit.offScreen", "true")
    // As the editor runs: AWT without Java2D's Direct3D pipeline.
    systemProperty("sun.java2d.d3d", "false")
    // What the tests drew (-Pditto.ide.captures=<directory>), where asked.
    providers.gradleProperty("ditto.ide.captures").orNull?.let { systemProperty("ditto.ide.captures", it) }
    useJUnitPlatform()
}

// compose-native publishes each native desktop's library alone: the code shared by Linux and Windows (composeNativeMain)
// compiles into each system's library, never as metadata of its own (as ditto-ide's).
tasks.matching { it.name == "compileComposeNativeMainKotlinMetadata" }.configureEach { enabled = false }

// Skiko's WebAssembly, which its browser tests draw with.
ditto.gradle.WasmSkiko.add(project, libs.versions.skiko.get())
