plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

// Optional in-process kotl interpreter support (CODE-25, CODE-43): runs kotl code blocks in Markdown notebooks and
// provides fallback completion, signatures and .kotl diagnostics where Kotlin's compiler does not run. Programs that
// embed ditto-ide-module without needing kotl leave this module out and do not link the interpreter.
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
            api(project(":ditto-ide-kotlin"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotl.interpreter)
            implementation(libs.kotl.stdlib)
            implementation(libs.atomicfu)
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
    useJUnitPlatform()
}
