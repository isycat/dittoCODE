// commonmark-java 0.32.0's parser and the extensions dittoCODE's Markdown view takes, ported line for line to common
// Kotlin (BSD-2-Clause; org.nibor.autolink 0.12.0, MIT): the same trees on every runtime dittoCODE runs on.
plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser { testTask { enabled = false } } }
    macosArm64()
    linuxX64()
    mingwX64()

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        // The judge of the port: commonmark-java's own trees of the same examples (JavaTreesTest).
        jvmTest.dependencies {
            implementation(libs.commonmark)
            implementation(libs.commonmark.gfm.tables)
            implementation(libs.commonmark.gfm.strikethrough)
            implementation(libs.commonmark.task.list.items)
            implementation(libs.commonmark.autolink)
            implementation(libs.commonmark.footnotes)
        }
    }
}

tasks.named<Test>("jvmTest") {
    providers.gradleProperty("ditto.commonmark.writeDumps").orNull?.let { systemProperty("ditto.commonmark.writeDumps", it) }
}
