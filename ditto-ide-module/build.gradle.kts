// The IDE as an editor module (docs/ide-separation.md): what any host on the editor-module API (the standalone IDE,
// dittoCAD, a game engine's editor) puts on its class path to embed the IDE. Engine-free: the IDE and the editor-module
// API alone. Common code builds for the JVM and natively (Linux, Windows, macOS), as ditto-ide's does, so dittoCODE runs
// as a native program on the host's native frame (IDE-NATIVE-START).
plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("com.isycat.native")
}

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
            // Language modules shipped with the IDE (IDE-137).
            api(project(":ditto-ide-kotlin"))
            api(project(":ditto-ide-rust"))
            api(project(":ditto-ide-json"))
            api(project(":ditto-ide-yaml"))
            api(project(":ditto-ide-toml"))
            api(project(":ditto-ide-csv"))
            api(project(":ditto-ide-markdown"))
            api(project(":ditto-ide-slang"))
            api(project(":ditto-ide-makefile"))
            api(project(":ditto-ide-shell"))
            api(project(":ditto-ide-go"))
            api(project(":ditto-ide-java"))
            api(project(":ditto-ide-c"))
            api(project(":ditto-ide-cpp"))
            api(project(":ditto-ide-typescript"))
            api(project(":ditto-ide-html"))
            api(project(":ditto-ide-css"))
            api(project(":ditto-ide-mermaid"))
            api(project(":ditto-ide-svg"))
            api(libs.editor.module.api.ui)
            implementation(libs.kotlinx.coroutines.core)
        }
        nativeMain.dependencies {
            // The person's documents directory, as the host finds it natively.
            implementation(libs.toolkit.shell)
        }
        jvmMain.dependencies {
            implementation(libs.compose.foundation)
            implementation(libs.kotlinx.coroutines.swing)
        }
        jvmTest.dependencies {
            implementation(libs.editor.module.host)
            implementation(project(":ditto-ide-testing"))
            implementation(kotlin("test"))
            implementation(libs.compose.ui.test)
            implementation(libs.kotlinx.serialization.json)
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
            runtimeOnly(libs.skiko.macos.x64)
            runtimeOnly(libs.skiko.macos.arm64)
        }
    }
}

// A real editor jar outside the test class path, installed by a plugin in EditorPluginsTest.
val testEditor by configurations.creating { isTransitive = false }
dependencies {
    testEditor(project(mapOf("path" to ":ditto-ide-images", "configuration" to "jvmRuntimeElements")))
}

tasks.withType<Test>().configureEach {
    val editor = testEditor.elements.map { it.single().asFile }
    inputs.file(editor)
    doFirst { systemProperty("ditto.test.editor", editor.get().absolutePath) }
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices nor changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    // Builds a test opens are never read from Gradle.
    systemProperty("ditto.ide.gradle.read", "false")
    systemProperty("ditto.ide.vscode.read", "false")
    // Nothing a test opens shows on the screen of whoever uses the machine.
    systemProperty("toolkit.offScreen", "true")
    // Writes the key presets anew from their sources (KeyPresetsTest): -Pditto.ide.keys.write=<directory>.
    providers.gradleProperty("ditto.ide.keys.write").orNull?.let { systemProperty("ditto.ide.keys.write", it) }
    useJUnitPlatform()
}

// compose-native publishes each native desktop's library alone: the code shared by Linux and Windows (composeNativeMain)
// compiles into each system's library, never as metadata of its own (as ditto-ide's).
tasks.matching { it.name == "compileComposeNativeMainKotlinMetadata" }.configureEach { enabled = false }
