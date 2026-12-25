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
            api(project(":ditto-ide-python"))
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
        commonTest.dependencies {
            implementation(libs.editor.module.host)
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(project(":ditto-ide-testing"))
            implementation(libs.compose.ui.test)
            implementation(libs.kotlinx.serialization.json)
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
            runtimeOnly(libs.skiko.macos.x64)
            runtimeOnly(libs.skiko.macos.arm64)
        }
    }
}

// Skia's wasm runtime beside the browser tests' bundle, which Compose's code imports there.
ditto.gradle.WasmSkiko.add(project, libs.versions.skiko.get())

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

// The native tests' preferences and the files kept in the person's own directory: in one of the tests' own.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
    val home = temporaryDir.resolve("home")
    doFirst {
        home.deleteRecursively()
        home.mkdirs()
    }
    for (name in listOf("HOME", "USERPROFILE")) environment(name, home.absolutePath)
}

// Natively the IDE reads its files (ditto/ide) from beside its executable (Bundled), as the program carries them: each
// native test executable gets them beside it too.
interface BesideOperations {
    @get:javax.inject.Inject val files: FileSystemOperations
}
val ideFiles: FileCollection = files(rootProject.subprojects.map { it.file("src/jvmMain/resources/ditto/ide") }.filter { it.isDirectory })
// The ditto design's fonts (ditto-fonts/), beside the program itself.
val dittoFonts: FileCollection = files(project(":ditto-ide").layout.buildDirectory.dir("part-fonts")) { builtBy(":ditto-ide:partFonts") }
kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
    binaries.withType<org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable>().configureEach {
        val executable = this
        linkTaskProvider.configure {
            val directory = executable.outputDirectory
            val files = ideFiles
            val fonts = dittoFonts
            val operations = objects.newInstance<BesideOperations>()
            inputs.files(files)
            inputs.files(fonts)
            doLast {
                operations.files.sync {
                    from(files)
                    into(directory.resolve("ditto/ide"))
                }
                operations.files.copy {
                    from(fonts)
                    into(directory)
                }
            }
        }
    }
}

// compose-native publishes each native desktop's library alone: the code shared by Linux and Windows (composeNativeMain)
// compiles into each system's library, never as metadata of its own (as ditto-ide's).
tasks.matching { it.name == "compileComposeNativeMainKotlinMetadata" }.configureEach { enabled = false }
