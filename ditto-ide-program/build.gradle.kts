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
        // LLVM optimises the whole program once, in its link-time pipeline (lto<O3>), not also before it: Kotlin/Native's
        // default runs default<O3> over the same whole-program module first, which took 2 of the release link's 6.5
        // minutes on a Windows PC (12-11) for no measured difference in the program (start, CPU time drawing a large file).
        freeCompilerArgs += "-Xllvm-module-passes=globaldce"
        // No console window beside it on Windows.
        ditto.gradle.WindowedProgram.apply(this)
        // The Windows program links on Windows, where it is packaged and run: linked on Linux it took CI's build five
        // minutes more (12-11), for a link every Windows build of it makes anyway.
        if (target.konanTarget == org.jetbrains.kotlin.konan.target.KonanTarget.MINGW_X64) {
            linkTaskProvider.configure { enabled = System.getProperty("os.name").startsWith("Windows") }
        }
    }

    // Linux and Windows on compose-native's window, macOS on Compose's own: the pictures' test runs the thread of each.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("native") {
                group("composeNative") {
                    withLinuxX64()
                    withMingwX64()
                }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":ditto-ide-module"))
            // Its image viewer, which a host embedding the code editors does not get.
            api(project(":ditto-ide-images"))
            api(libs.editor.module.host)
            api(libs.toolkit.app.shell)
        }
        nativeMain.dependencies {
            implementation(libs.editor.module.bridge)
            implementation(libs.editor.module.frame)
            implementation(libs.toolkit.shell)
        }
        jvmMain.dependencies {
            implementation(libs.compose.foundation)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.core)
        }
        jvmTest.dependencies {
            implementation(libs.kotlinx.coroutines.swing)
            for (skiko in listOf(libs.skiko.windows, libs.skiko.linux, libs.skiko.macos.x64, libs.skiko.macos.arm64)) runtimeOnly(skiko)
        }
    }
}

// What the native program reads from beside itself: Toolkit Symbols (fonts/toolkit-symbols.ttf, from the host's widgets),
// the spell checking's word lists (toolkit/ui/spell, from the same jar),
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
// The editor's files beside the program (ditto/ide: grammars, themes, notices), its own and each language module's.
val ideFiles = rootProject.subprojects.map { it.file("src/jvmMain/resources/ditto/ide") }.filter { it.isDirectory }
kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
    // The program, and its tests, which draw its views (ViewPicturesTest).
    binaries.matching { it is org.jetbrains.kotlin.gradle.plugin.mpp.AbstractExecutable }.configureEach {
        val executable = this
        linkTaskProvider.configure {
            val directory = executable.outputDirectory
            val font = symbolsFont.elements.map { jars -> jars.map { it.asFile } }
            val files = ideFiles
            val operations = objects.newInstance<BesideOperations>()
            inputs.files(symbolsFont)
            inputs.files(files)
            doLast {
                operations.files.sync {
                    from(files)
                    into(directory.resolve("ditto/ide"))
                }
                operations.files.copy {
                    font.get().forEach {
                        from(operations.archives.zipTree(it)) {
                            include("fonts/toolkit-symbols.ttf", "toolkit/ui/spell/**")
                            exclude("toolkit/ui/spell/**/*.class")
                        }
                    }
                    into(directory)
                }
            }
        }
    }
}

// ViewPicturesTest draws the program's views on each target into the build's pictures; nativePictures checks that the
// native program's are the JVM's pixel for pixel, on the system the build runs on, as the host does its window's.
val pictures = layout.buildDirectory.dir("pictures").get().asFile

tasks.withType<Test>().configureEach {
    val drawn = if (name == "lettersDrawnBefore") pictures.resolve("before") else pictures
    environment("DITTO_IDE_PICTURES", drawn.path)
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    systemProperty("ditto.ide.gradle.read", "false")
    systemProperty("toolkit.offScreen", "true")
    outputs.dir(drawn.resolve("jvm"))
}
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
    environment("DITTO_IDE_PICTURES", pictures.path)
    // The native tests' preferences and the files kept in the person's own directory: in one of the tests' own.
    val home = temporaryDir.resolve("home")
    doFirst {
        home.deleteRecursively()
        home.mkdirs()
    }
    for (name in listOf("HOME", "USERPROFILE")) environment(name, home.absolutePath)
    outputs.dir(pictures.resolve("native"))
}
// Windows (DirectWrite) draws a few hinted letters, as "$" in Consolas at 12 px, an antialiasing step otherwise for the first
// program on a machine that draws them at that size, and alike for every program after it (GitHub's runner, 12-23). So there
// the JVM draws every view once before the pictures that are compared, whose letters are then nobody's first.
val lettersDrawnBefore by tasks.registering(Test::class) {
    description = "Draws the views once, so that no program compared is the first to draw their letters on this Windows."
    val test = kotlin.jvm().compilations["test"]
    testClassesDirs = test.output.classesDirs
    classpath = files(test.output.allOutputs, test.runtimeDependencyFiles)
    filter { includeTestsMatching("ditto.ide.app.ViewPicturesTest") }
    val part = providers.gradleProperty("ditto.part").orNull
    onlyIf("Windows' letters are compared") { System.getProperty("os.name").startsWith("Windows") && part != "jvm" }
    // Kept on the machine, not in the build: another machine's run is no help.
    outputs.cacheIf("it is about this machine") { false }
}
tasks.matching { it.name == "jvmTest" }.configureEach { dependsOn(lettersDrawnBefore) }
val nativePictures by tasks.registering {
    description = "Checks that the native program draws each of its views as the JVM's does, pixel for pixel."
    group = "verification"
    val os = System.getProperty("os.name")
    dependsOn("jvmTest", if (os.startsWith("Mac")) "macosArm64Test" else if (os.startsWith("Windows")) "mingwX64Test" else "linuxX64Test")
    // The job of a system's JVM part alone (the root's ditto.part) draws no native ones.
    val part = providers.gradleProperty("ditto.part").orNull
    onlyIf("both programs' views are drawn") { part != "jvm" }
    val jvm = pictures.resolve("jvm")
    val native = pictures.resolve("native")
    doLast {
        val names = (jvm.list().orEmpty().toSet() + native.list().orEmpty()).filter { it.endsWith(".png") }.sorted()
        check(names.isNotEmpty()) { "no pictures in $jvm" }
        val differing = names.mapNotNull { name ->
            val (a, b) = listOf(jvm, native).map { it.resolve(name).takeIf(File::isFile)?.let(javax.imageio.ImageIO::read) }
            when {
                a == null || b == null -> "$name: drawn by one alone"
                a.width != b.width || a.height != b.height -> "$name: ${a.width}x${a.height} and ${b.width}x${b.height}"
                else -> {
                    val (pa, pb) = listOf(a, b).map { it.getRGB(0, 0, it.width, it.height, null, 0, it.width) }
                    val others = pa.indices.filter { pa[it] != pb[it] }
                    val first = others.take(8).joinToString { "(${it % a.width}, ${it / a.width}) %08x and %08x".format(pa[it], pb[it]) }
                    if (others.isEmpty()) null else "$name: ${others.size} of ${pa.size} pixels, the JVM's and the native ones: $first"
                }
            }
        }
        if (differing.isNotEmpty()) throw GradleException("The native program's views differ from the JVM's (build/pictures):\n" + differing.joinToString("\n"))
        logger.lifecycle("The native program draws ${names.size} views as the JVM's, pixel for pixel")
    }
}
tasks.named("check") { dependsOn(nativePictures) }
