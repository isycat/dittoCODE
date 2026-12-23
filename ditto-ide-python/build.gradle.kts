plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

// Python's language module (IDE-163): its colours through VS Code's Python grammar, its folds, its functions and classes in
// File Structure, and what runs its code blocks in Markdown, on the code editors (ditto-ide) as any language module is.
kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }
    linuxX64()
    mingwX64()
    macosArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":ditto-ide"))
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// Skia's wasm runtime beside the browser tests' bundle, which Compose's code imports there.
ditto.gradle.WasmSkiko.add(project, libs.versions.skiko.get())

tasks.withType<Test>().configureEach {
    systemProperty("ditto.ide.vscode.read", "false")
    // An environment with the Python language server to test (-Pditto.ide.python.venv=<directory>); else the machine's.
    providers.gradleProperty("ditto.ide.python.venv").orNull?.let { systemProperty("ditto.ide.python.venv", it) }
    useJUnitPlatform()
}
