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
    wasmJs { browser() }
    linuxX64()
    mingwX64()
    macosArm64()

    // The browser has no Oniguruma, which the grammars' expressions run on: its tests run on the desktop's targets.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("desktop") {
                withJvm()
                group("native") { withNative() }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":ditto-ide-oniguruma"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.atomicfu)
        }
        jvmMain.dependencies {
            implementation(libs.joni)
        }
        getByName("desktopTest").dependencies { implementation(kotlin("test")) }
    }
}
