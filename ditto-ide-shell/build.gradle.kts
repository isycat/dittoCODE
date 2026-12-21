plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

// Shell scripts' language module (IDE-139): their colours through VS Code's shell script grammar, folds by indentation, and their
// functions in File Structure, on the code editors (ditto-ide) as any language module is.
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
