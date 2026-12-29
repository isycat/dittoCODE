plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("com.isycat.native")
}

// Markdown's language module (IDE-137): its colours, typing, keys, live view and preview, on the code editors (ditto-ide)
// as any language module is. Common code builds for the JVM and natively, as ditto-ide's does.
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
            // Markdown parsed as commonmark-java parses it, ported to common Kotlin (ditto-commonmark).
            implementation(project(":ditto-commonmark"))
            // Markdown parsed as IntelliJ IDEA parses it (intellij-markdown, Apache 2.0), for its colours under JetBrains schemes.
            implementation(libs.intellij.markdown)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.atomicfu)
            implementation(libs.toolkit.shell)
        }
        jvmMain.dependencies {
            api(libs.toolkit.ui)
            implementation(libs.compose.foundation)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            // A language whose blocks draw pictures.
            implementation(project(":ditto-ide-python"))
            implementation(project(":ditto-ide-testing"))
            // kotl's blocks run, as a program with both modules runs them.
            implementation(project(":ditto-ide-kotlin"))
            implementation(project(":ditto-ide-kotl"))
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

tasks.withType<Test>().configureEach {
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices nor changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    systemProperty("ditto.ide.gradle.read", "false")
    systemProperty("ditto.ide.vscode.read", "false")
    // Nothing a test opens shows on the screen of whoever uses the machine.
    systemProperty("toolkit.offScreen", "true")
    // The editor's test files Markdown's tests read too (a theme, the long sample document), kept once (Fixtures).
    val fixtures = rootDir.resolve("ditto-ide/src/jvmTest/resources")
    inputs.dir(fixtures).withPropertyName("fixtures").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("ditto.ide.fixtures", fixtures.absolutePath)
    // As the editor runs: AWT without Java2D's Direct3D pipeline.
    systemProperty("sun.java2d.d3d", "false")
    // What the tests drew (-Pditto.ide.captures=<directory>), the measures (-Pditto.ide.bench=true) and the formatter's
    // conformance run against Markdown All in One (-Pditto.ide.markdown.format), where asked.
    for (name in listOf("ditto.ide.captures", "ditto.ide.bench", "ditto.ide.bench.out", "ditto.ide.markdown.format")) providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
    useJUnitPlatform()
}

// compose-native publishes each native desktop's library alone: the code shared by Linux and Windows (composeNativeMain)
// compiles into each system's library, never as metadata of its own (as ditto-ide's).
tasks.matching { it.name == "compileComposeNativeMainKotlinMetadata" }.configureEach { enabled = false }
