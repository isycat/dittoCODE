// dittoCODE's program, the same on the JVM and natively: its start page and its brand in common code, which the JVM
// program (ditto-ide-app, with its packaging) runs, and its native main on the host's native frame (IDE-NATIVE-START),
// linked as `ditto-ide` with the IDE's files beside it. Never published.
plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("com.isycat.native")
}

kotlin {
    jvmToolchain(21)
    jvm()
    // Release alone: the program measured and packaged is the optimised one.
    for (target in listOf(linuxX64(), mingwX64(), macosArm64())) target.binaries.executable(listOf(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE)) {
        entryPoint = "ditto.ide.app.main"
        baseName = "ditto-ide"
        // No console window beside it on Windows.
        ditto.gradle.WindowedProgram.apply(this)
        // The Windows program links on Windows, where it is packaged and run: linked on Linux it took CI's build five
        // minutes more (12-11), for a link every Windows build of it makes anyway.
        if (target.konanTarget == org.jetbrains.kotlin.konan.target.KonanTarget.MINGW_X64) {
            linkTaskProvider.configure { enabled = System.getProperty("os.name").startsWith("Windows") }
        }
    }
    // On Windows the program is also a library, which the single-file launcher runs in its own process (toolkit_program_main).
    mingwX64().binaries.sharedLib(listOf(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE)) {
        baseName = "ditto-ide"
        linkTaskProvider.configure { enabled = System.getProperty("os.name").startsWith("Windows") }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":ditto-ide-module"))
            api(libs.editor.module.host)
            api(libs.toolkit.app.shell)
        }
        nativeMain.dependencies {
            implementation(libs.editor.module.frame)
            implementation(libs.toolkit.shell)
        }
        jvmMain.dependencies {
            implementation(libs.compose.foundation)
        }
    }
}

// What the native program reads from beside itself: Toolkit Symbols (fonts/toolkit-symbols.ttf, from the host's widgets),
// and the IDE's own files (ditto/ide: grammars, themes, icons, fonts, keys), which the JVM program reads from its jars.
val symbolsFont: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    symbolsFont("com.isycat:toolkit-widgets-jvm:${libs.versions.editor.module.host.get()}")
}
/** The file operations a link's last step copies with, kept with the task for the configuration cache. */
interface BesideOperations {
    @get:javax.inject.Inject val files: FileSystemOperations
    @get:javax.inject.Inject val archives: ArchiveOperations
}
val ideFiles = rootProject.file("ditto-ide/src/jvmMain/resources/ditto/ide")
kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
    binaries.matching { it is org.jetbrains.kotlin.gradle.plugin.mpp.Executable || it is org.jetbrains.kotlin.gradle.plugin.mpp.SharedLibrary }.configureEach {
        val executable = this
        linkTaskProvider.configure {
            val directory = executable.outputDirectory
            val font = symbolsFont.elements.map { jars -> jars.map { it.asFile } }
            val files = ideFiles
            val operations = objects.newInstance<BesideOperations>()
            inputs.files(symbolsFont)
            inputs.dir(files)
            doLast {
                operations.files.sync {
                    from(files)
                    into(directory.resolve("ditto/ide"))
                }
                operations.files.copy {
                    font.get().forEach { from(operations.archives.zipTree(it)) { include("fonts/toolkit-symbols.ttf") } }
                    into(directory)
                }
            }
        }
    }
}
