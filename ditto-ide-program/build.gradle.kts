// dittoCODE's program, the same on the JVM, natively and in a browser: its start page and its brand in common code, which
// the JVM program (ditto-ide-app, with its packaging) runs, its native main on the host's native frame
// (IDE-NATIVE-START), linked as `ditto-ide` with the IDE's files beside it, and its page on the host's browser frame
// (`webApp` gathers it in build/web). Never published.
plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("com.isycat.native")
}

/**
 * The build's version as the program says it, on its start page and in its About, and what it knows its releases by: their
 * public key, and the server they are on (GitHub where none is named; -Pditto.ide.releaseServer=<address> to try updating).
 */
val programVersion by tasks.registering {
    val version = project.version.toString()
    val key = providers.gradleProperty("ditto.ide.releaseKey").get()
    val server = providers.gradleProperty("ditto.ide.releaseServer").getOrElse("")
    val directory = layout.buildDirectory.dir("generated/version")
    inputs.property("version", version)
    inputs.property("key", key)
    inputs.property("server", server)
    outputs.dir(directory)
    doLast {
        directory.get().file("ditto/ide/app/DittoCodeVersion.kt").asFile.apply { parentFile.mkdirs() }
            .writeText("package ditto.ide.app\n\ninternal const val DITTO_CODE_VERSION = \"$version\"\ninternal const val RELEASE_KEY = \"$key\"\ninternal const val RELEASE_SERVER = \"$server\"\n")
    }
}

kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("ditto-ide")
        browser()
        binaries.executable()
    }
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
            // The desktops, whose tests draw the program's views and wait for them, which a page's one thread cannot.
            group("desktop") {
                withJvm()
                group("native") {
                    withNative()
                    group("composeNative") {
                        withLinuxX64()
                        withMingwX64()
                    }
                }
            }
        }
    }

    sourceSets {
        commonMain { kotlin.srcDir(programVersion) }
        commonMain.dependencies {
            api(project(":ditto-ide-module"))
            // Its image viewer, which a host embedding the code editors does not get.
            api(project(":ditto-ide-images"))
            // Optional in-process kotl interpreter for notebooks and fallback checks; hosts embedding ditto-ide-module alone can leave it out.
            api(project(":ditto-ide-kotl"))
            api(libs.editor.module.host)
            api(libs.toolkit.app.shell)
            // The start page every program on the host has.
            implementation(libs.editor.module.frame)
        }
        nativeMain.dependencies {
            implementation(libs.editor.module.bridge)
            implementation(libs.toolkit.shell)
        }
        jvmMain.dependencies {
            implementation(libs.compose.foundation)
        }
        wasmJsMain.dependencies {
            implementation(libs.toolkit.widgets)
            implementation(libs.kotlinx.coroutines.core)
            // Rust's folding and TOML's formatter, which the page starts from the module beside it.
            implementation(project(":ditto-ide-native"))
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
val ideFiles: FileCollection = files(rootProject.subprojects.map { it.file("src/jvmMain/resources/ditto/ide") }.filter { it.isDirectory })
// The ditto design's fonts (ditto-fonts/), which the host reads from beside the program for the whole interface.
val dittoFonts: FileCollection = files(project(":ditto-ide").layout.buildDirectory.dir("part-fonts")) { builtBy(":ditto-ide:partFonts") }
kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
    // The program, and its tests, which draw its views (ViewPicturesTest).
    binaries.matching { it is org.jetbrains.kotlin.gradle.plugin.mpp.AbstractExecutable }.configureEach {
        val executable = this
        linkTaskProvider.configure {
            val directory = executable.outputDirectory
            val font = symbolsFont.elements.map { jars -> jars.map { it.asFile } }
            val files = ideFiles
            val fonts = dittoFonts
            val operations = objects.newInstance<BesideOperations>()
            inputs.files(symbolsFont)
            inputs.files(files)
            inputs.files(fonts)
            doLast {
                operations.files.sync {
                    from(files)
                    into(directory.resolve("ditto/ide"))
                }
                operations.files.copy {
                    from(fonts)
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

// ------------------------------------------------------------------------------------------------ the page

// Skia's WebAssembly and its glue, which the program's own imports from beside it.
val webSkiko: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
// The interface's fonts and signs a page fetches from beside it (toolkit-widgets' `page` jar).
val webFonts: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
// The desktop's own Kotlin analysis as WebAssembly, :ditto-ide-kotlin-web:page's: -Pditto.ide.web.analysis=<directory>. A page
// built without it says of Kotlin only what the editor knows itself. The licences of what is in it are the compiler package's
// (isycat/kotlin-compiler-multiplatform).
val webAnalysis = providers.gradleProperty("ditto.ide.web.analysis").map { rootDir.resolve(it) }
val webKotlin: Configuration by configurations.creating { isCanBeConsumed = false }
dependencies {
    webKotlin(libs.kotlin.compiler.browser)
    webSkiko("org.jetbrains.skiko:skiko-wasm-js:${libs.versions.skiko.get()}:skiko-runtime")
    webFonts("com.isycat:toolkit-widgets-wasm-js:${libs.versions.editor.module.host.get()}:page")
}
/** [jars]' files, unpacked, those [select] takes: through the build's archive service, which a configuration-cached build keeps. */
fun unpacked(jars: Configuration, select: PatternFilterable.() -> Unit = {}): FileCollection {
    val archives = objects.newInstance<BesideOperations>().archives
    return files(jars.elements.map { held -> held.map { archives.zipTree(it.asFile).matching(select) } })
}
val webImports = unpacked(webSkiko) { include("*.mjs", "*.wasm") }
// Laid beside the compiled module wherever Kotlin's own browser tasks read it, so they resolve its imports as a browser does.
tasks.withType<org.jetbrains.kotlin.gradle.targets.js.ir.DefaultIncrementalSyncTask>().configureEach {
    if (name.startsWith("wasmJs") && "Executable" in name) from.from(webImports)
}

// The native IDE library as the page runs it, beside the editor's files.
val pageLibrary: FileCollection = files(project(":ditto-ide-native").layout.buildDirectory.dir("page")) { builtBy(":ditto-ide-native:pageLibrary") }

/**
 * What the page reads as it starts, in one file it fetches once: the editor's files (ditto/ide: grammars, themes, fonts,
 * icons, keys), its own and each language module's, as the native program reads them from beside itself; the spell
 * checking's word lists, unpacked; and the program's icons.
 */
val webFiles by tasks.registering(Tar::class) {
    description = "Packs the files the page reads as it starts."
    archiveFileName.set("ditto-ide-files.tar")
    destinationDirectory.set(layout.buildDirectory.dir("web-files"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from(ideFiles) { into("ditto/ide") }
    from(pageLibrary) { into("ditto/ide/library") }
    from(rootProject.file("ditto-ide-app/src/main/resources/ditto/ide/app")) {
        include("dittocode.png", "dittocode-mark.png")
        into("icons")
    }
    // The word lists as the jar holds them, the packed ones unpacked by the page.
    from(unpacked(symbolsFont) { include("toolkit/ui/spell/**"); exclude("**/*.class") }) {
        eachFile { path = "spell/" + path.substringAfter("toolkit/ui/spell/") }
        includeEmptyDirs = false
    }
    // What a first visit opens: a small project of the kinds of file the program edits.
    from(layout.projectDirectory.dir("src/web-sample")) { into("sample") }
}

/** The program as a page, build/web: any static host serves the directory as it is, with .wasm as application/wasm. */
val webApp by tasks.registering(Sync::class) {
    description = "Gathers dittoCODE's page into build/web, ready to serve."
    group = "distribution"
    // The optimised wasm, and the JavaScript beside it from the link itself, which the optimiser copies but does not count.
    val optimised = tasks.named("compileProductionExecutableKotlinWasmJsOptimize")
    val linked = tasks.named("compileProductionExecutableKotlinWasmJs")
    from(optimised.map { it.outputs.files }) { include("ditto-ide.wasm") }
    from(linked.map { it.outputs.files }) {
        include("ditto-ide.*")
        exclude("*.map", "*.wasm")
    }
    from(webImports)
    from(unpacked(webFonts) { exclude("META-INF/**") })
    from(webFiles)
    from(rootProject.file("ditto-ide-app/src/main/resources/ditto/ide/app")) { include("dittocode.png") }
    from(layout.projectDirectory.dir("src/web"))
    webAnalysis.orNull?.let { analysis ->
        from(analysis) { into("kotlin") }
        from(unpacked(webKotlin) { include("licences/**"); exclude("licences/graalvm/**") }) { into("kotlin") }
    }
    into(layout.buildDirectory.dir("web"))
    // What the page fetches before it starts, with each file's size, so its loading note counts what has arrived of all.
    val sizes = listOf("ditto-ide.wasm", "skiko.wasm", "ditto-ide-files.tar")
    val directory = layout.buildDirectory.dir("web")
    doLast {
        val web = directory.get().asFile
        web.resolve("loads.json").writeText(sizes.joinToString(",", "{", "}") { "\"$it\":${web.resolve(it).length()}" })
    }
}
