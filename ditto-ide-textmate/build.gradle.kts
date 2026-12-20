// dittoCODE's TextMate engine, for every runtime it runs on: VS Code's grammars and themes read and run as
// vscode-textmate runs them. Expressions go to Oniguruma (ditto-ide-oniguruma); on the JVM joni, its Java port, takes
// those it reads first, as it searches them faster there.
plugins {
    kotlin("multiplatform")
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

    sourceSets {
        commonMain.dependencies {
            api(project(":ditto-ide-oniguruma"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.atomicfu)
        }
        jvmMain.dependencies {
            implementation(libs.joni)
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
