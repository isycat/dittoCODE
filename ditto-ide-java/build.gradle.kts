plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

// Java's language module (IDE-144): its colours through VS Code's Java grammar, its folds, its analysis from a language
// server over javac (ditto-ide-java-server, run with the project's own Java) and its formatter, on the code editors (ditto-ide)
// as any language module is.
kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser { testTask { enabled = false } } }
    linuxX64()
    mingwX64()
    macosArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":ditto-ide"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        jvmMain.dependencies {
            implementation(project(":ditto-ide-java-server"))
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("ditto.ide.vscode.read", "false")
    useJUnitPlatform()
}
