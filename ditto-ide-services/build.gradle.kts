// dittoCODE's services whose work runs in a JVM, declared for every runtime a host may be (docs/module-bridge.md in the
// host): what a native host's code editor calls, carried to ditto-ide's Kotlin analysis in the JVM it starts.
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

    // The bridge tests start a local JVM and read the host's environment. Browser K2 runs inside Wasm.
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
            api(libs.editor.module.api)
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
            implementation(libs.editor.module.bridge)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.toolkit.files)
        }
    }
}

// The proof (KotlinChecksTest): the same checks of the same files, called directly in the JVM and, from a native
// program, through a JVM it starts inside itself with ditto-ide's classes.
val ideClasses = configurations.create("ideClasses") {
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.attribute, org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.jvm)
    }
}
dependencies {
    // ditto-ide (with this module's JVM part and the API) and the bridge's JVM side, which takes the native host's calls.
    ideClasses(project(":ditto-ide"))
    ideClasses(libs.editor.module.bridge)
    "jvmTestRuntimeOnly"(project(":ditto-ide"))
}
// What the checked files compile against (this module's own JVM compile class path), and where they are.
val checkedClasses: FileCollection = kotlin.jvm().compilations.getByName("main").compileDependencyFiles
// The JVM tests make the part beside them (ditto-ide on their class path); the native tests start a JVM with ideClasses.
tasks.named<Test>("jvmTest") {
    val checked = checkedClasses
    val root = rootDir.path
    inputs.files(checked).withPropertyName("checked")
    doFirst {
        environment("DITTO_IDE_CLASS_PATH", "")
        environment("DITTO_CHECKED_CLASS_PATH", checked.files.joinToString("\n"))
        environment("DITTO_CHECKED_ROOT", root)
    }
}
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
    val part: FileCollection = ideClasses
    val checked = checkedClasses
    val root = rootDir.path
    inputs.files(part).withPropertyName("part")
    inputs.files(checked).withPropertyName("checked")
    doFirst {
        environment("DITTO_IDE_CLASS_PATH", part.files.joinToString("\n"))
        environment("DITTO_CHECKED_CLASS_PATH", checked.files.joinToString("\n"))
        environment("DITTO_CHECKED_ROOT", root)
    }
    environment("JAVA_HOME", javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }.get().metadata.installationPath.asFile.path)
}
