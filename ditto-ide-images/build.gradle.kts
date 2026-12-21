plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("com.isycat.native")
}

// dittoCODE's image viewer (IDE-146): an editor module that opens pictures (PNG, JPEG, GIF, WebP, BMP, ICO) in a view
// alone, no text editor. Only dittoCODE's program has it (its own list of modules), so a host embedding the code editors
// keeps its own way of opening pictures. Common code builds for the JVM and natively, as ditto-ide's does.
kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser { testTask { enabled = false } } }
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
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.atomicfu)
        }
        jvmMain.dependencies {
            api(libs.toolkit.ui)
            implementation(libs.compose.foundation)
        }
        jvmTest.dependencies {
            implementation(project(":ditto-ide-testing"))
            implementation(kotlin("test"))
            implementation(libs.compose.ui.test)
            implementation(libs.kotlinx.serialization.json)
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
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
    // Where tests write what they drew, to look at: none unless asked (-Pditto.ide.captures=<directory>).
    providers.gradleProperty("ditto.ide.captures").orNull?.let { systemProperty("ditto.ide.captures", it) }
    useJUnitPlatform()
}

// compose-native publishes each native desktop's library alone: the code shared by Linux and Windows (composeNativeMain)
// compiles into each system's library, never as metadata of its own (as ditto-ide's).
tasks.matching { it.name == "compileComposeNativeMainKotlinMetadata" }.configureEach { enabled = false }
