plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

// HTML's language module (IDE-145): its colours through VS Code's grammar, its folds, its analysis from vscode-html-language-server, on the code editors (ditto-ide)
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
            implementation(libs.kotlinx.serialization.json)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            // The page's CSS and JavaScript are coloured by their modules' grammars, as in a program that has them.
            implementation(project(":ditto-ide-css"))
            implementation(project(":ditto-ide-typescript"))
        }
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("ditto.ide.vscode.read", "false")
    useJUnitPlatform()
}
