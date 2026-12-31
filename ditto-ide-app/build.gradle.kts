import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import ditto.gradle.fileServices
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.net.URI
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import ditto.gradle.linuxFront
import ditto.gradle.packagingToolJars
import ditto.gradle.signReleaseTask
import ditto.gradle.singleFileTask
import ditto.gradle.thirdPartyNotices

// dittoCODE: the code editors (ditto-ide) as an application of their own (runIde), run as `./gradlew :ditto-ide-app:run`.
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    application
    // Its jars for jpackage with their notices (packageJars), its single program, its class cache.
    id("com.isycat.packaging")
}

application {
    mainClass.set("ditto.ide.app.DittoCodeKt")
    applicationName = "ditto-ide"
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":ditto-ide"))
    // The IDE as an editor module (its code documents, file tree, Find in Files), on the editor-module host, which is
    // the standalone IDE's window, tabs, menu, Preferences and keys.
    implementation(project(":ditto-ide-module"))
    // The program itself, the same natively: its start page and its brand.
    implementation(project(":ditto-ide-program"))
    implementation(libs.editor.module.frame)
    // The tabs, the save prompt and the window's title, as every program on the host has them.
    implementation(libs.toolkit.app.shell)
    implementation(libs.compose.foundation)
    implementation(libs.kotlinx.coroutines.swing)
    // The bridge's JVM end, which the native program's JVM takes its calls through (nativeImage puts this program's jars
    // there): Kotlin's analysis (ditto.ide.code.kotlin.KotlinAnalyses).
    runtimeOnly(libs.editor.module.bridge)
    testImplementation(kotlin("test"))
    testImplementation(project(":ditto-ide-testing"))
    testImplementation(libs.kotlin.abi.tools)
    runtimeOnly(libs.skiko.windows)
    runtimeOnly(libs.skiko.linux)
    runtimeOnly(libs.skiko.macos.x64)
    runtimeOnly(libs.skiko.macos.arm64)
}

tasks.withType<Test>().configureEach {
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices (their
    // format on save, their code theme) nor changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    // Builds a test opens are never read from Gradle: a test that reads one says so (GradleBuilds.reads).
    systemProperty("ditto.ide.gradle.read", "false")
    systemProperty("ditto.ide.vscode.read", "false")
    systemProperty("sun.java2d.d3d", "false")
    providers.gradleProperty("ditto.ide.captures").orNull?.let { systemProperty("ditto.ide.captures", it) }
    // The start measures, run when asked (StartInteractionBenchmark).
    for (name in listOf("ditto.ide.bench", "ditto.ide.bench.project", "ditto.ide.bench.file", "ditto.ide.bench.keys", "ditto.ide.bench.again", "ditto.ide.bench.second", "ditto.ide.bench.delay")) providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
}

tasks.named<Test>("integrationTest") {
    // Its windows off every screen, taking no one's keyboard (IdeWindowKeysTest).
    systemProperty("toolkit.offScreen", "true")
}

// Packaging dittoCODE as it ships: with its own Java runtime (jpackage, on the pinned Java 25), its class cache made by a
// first start, and on Windows and Linux as the single program build/package/ditto-ide(.exe), which unpacks itself once
// into apps beside itself; on macOS as the bundle ditto-ide.app, which shows its card as it starts.

/** The package Java's desktop is in on the packaged system. */
val desktopPackage = ditto.gradle.Packaging.TARGET_OS.let { os ->
    if (os.startsWith("Windows")) "sun.awt.windows" else if (os.startsWith("Mac")) "sun.lwawt.macosx" else "sun.awt.X11"
}

/**
 * The Java options dittoCODE's JVM runs with, the JVM program's and the one the native program starts for its
 * analysis alike: native access for its libraries; a heap of at most 2 GB, given back to the system seconds after
 * the work that filled it (ditto.ide.HeapRest, with G1's periodic collection, JEP 346), not kept at
 * its high mark. It starts at 1 GB, of which only what is written to is taken: from Java's own 1/64 of the memory, a
 * first Kotlin analysis spends seconds collecting and growing it. Object headers take 8 bytes, not 12 (JEP 519): a
 * Kotlin analysis is millions of small objects. The class cache is mapped at the address it was made for: moved to a
 * random one, Java's default, every page of it is written to, about 100 MB of the process's own. That gives up
 * address randomisation for Java's own class data; to have it back, take out `-XX:ArchiveRelocationMode=0` and
 * `-XX:+UnlockDiagnosticVMOptions`. On Linux, what C's allocator holds free is given back too (glibc keeps it,
 * thread by thread; the option does nothing elsewhere). The desktop's own package is open to a plugin's editor,
 * which draws in the native program's window: here, for every start, as the JVM takes its class cache only with the
 * module options the cache was made with.
 */
val ideJavaOptions = listOf(
    "--enable-native-access=ALL-UNNAMED", "--add-exports=java.desktop/$desktopPackage=ALL-UNNAMED", "-Xmx2g",
    "-XX:InitialHeapSize=1g", "-XX:MinHeapSize=64m",
    "-XX:+UseG1GC", "-XX:G1PeriodicGCInterval=5000", "-XX:MinHeapFreeRatio=5", "-XX:MaxHeapFreeRatio=10",
    "-XX:+UseCompactObjectHeaders", "-XX:+UnlockDiagnosticVMOptions", "-XX:ArchiveRelocationMode=0",
) + if (ditto.gradle.Packaging.TARGET_OS.startsWith("Linux")) listOf("-XX:+UnlockExperimentalVMOptions", "-XX:TrimNativeHeapInterval=5000") else emptyList()

/** The modules of Java dittoCODE runs on: the desktop, and what the Kotlin compiler it analyses with reaches into. */
val javaModules = listOf("java.se", "jdk.unsupported", "jdk.accessibility", "jdk.zipfs", "jdk.management", "jdk.crypto.ec")

/**
 * slangd, Slang's language server, as dittoCODE ships it for Slang's problems (ditto.ide.slang.Slangd), as VS Code's
 * Slang extension ships it: one Slang release, pinned with each platform's SHA-256, of which
 * slangd, the compiler library it links and the GLSL module it loads (without which it writes that module's cache
 * beside itself), into build/slangd/slang for this platform, in the release's own layout (slangd finds its libraries
 * by it). jpackage takes the directory in with the jars, into the app directory.
 */
val slangRelease = "2026.19"
val slangAssets = mapOf(
    "windows-x86_64.zip" to "fc922f214b5d115f663932e59e80e0f6b6cc6fae140979cf307da6459b6f8f33",
    "windows-aarch64.zip" to "6ddc5a56d22690d2077f91edea884f88f8ea35cba4d2f717fc84bf1c2ded766f",
    "linux-x86_64-glibc-2.28.zip" to "7104ec8c2804a59a8efda4f2e0676a3ff37fe1dc2163c59c51d2681c78557655",
    "linux-aarch64-glibc-2.28.zip" to "52b1e6b2aad2d9a119308fe8f99d1699d1854e4ac2d7b579cf0f8f25349bcd17",
    "macos-x86_64.zip" to "c5e18233c0b90cc651c792ec4c4e4a467a9a101ffb6301643aab89c016b48e42",
    "macos-aarch64.zip" to "f77d89b91ec63698a7a8e5aa4316ce08b70d3211a236640ee4551f55be85d9ed",
)
val slangdProgram = if (ditto.gradle.Packaging.TARGET_OS.startsWith("Windows")) "slang/bin/slangd.exe" else "slang/bin/slangd"

val slangd by tasks.registering {
    description = "Fetches the slangd dittoCODE ships, for this platform, into build/slangd."
    val os = ditto.gradle.Packaging.TARGET_OS
    val arch = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "aarch64" else "x86_64"
    val asset = when {
        os.startsWith("Windows") -> "windows-$arch.zip"
        os.startsWith("Mac") -> "macos-$arch.zip"
        else -> "linux-$arch-glibc-2.28.zip"
    }
    val sha256 = slangAssets.getValue(asset)
    val release = slangRelease
    val url = "https://github.com/shader-slang/slang/releases/download/v$release/slang-$release-$asset"
    // The files slangd runs with, by their places in the release.
    val shipped = when {
        os.startsWith("Windows") -> listOf("bin/slangd.exe", "bin/slang-compiler.dll", "bin/slang-glsl-module.dll")
        os.startsWith("Mac") -> listOf("bin/slangd", "lib/libslang-compiler.0.$release.dylib", "lib/libslang-glsl-module-$release.dylib")
        else -> listOf("bin/slangd", "lib/libslang-compiler.so.0.$release", "lib/libslang-glsl-module-$release.so")
    }
    inputs.property("url", url)
    inputs.property("sha256", sha256)
    inputs.property("shipped", shipped)
    val dir = layout.buildDirectory.dir("slangd")
    outputs.dir(dir)
    outputs.cacheIf { true }
    doLast {
        val bytes = URI(url).toURL().openStream().use { it.readAllBytes() }
        val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(got == sha256) { "Slang $release ($asset) has SHA-256 $got, not the pinned $sha256" }
        val home = dir.get().asFile.apply { deleteRecursively(); mkdirs() }.resolve("slang")
        ZipInputStream(bytes.inputStream()).use { zip ->
            for (entry in generateSequence { zip.nextEntry }) {
                if (entry.name !in shipped) continue
                val target = home.resolve(entry.name).apply { parentFile.mkdirs() }
                target.outputStream().use { zip.copyTo(it) }
                if (entry.name.startsWith("bin/slangd")) target.setExecutable(true, false)
            }
        }
        val missing = shipped.filterNot { home.resolve(it).isFile }
        check(missing.isEmpty()) { "Slang $release ($asset) has no $missing" }
    }
}

// The tests' and `run`'s Slang problems come from the slangd dittoCODE ships, as the packaged IDE's do.
tasks.withType<Test>().configureEach {
    inputs.files(slangd).withPropertyName("slangd")
    systemProperty("ditto.ide.slangd", layout.buildDirectory.file("slangd/$slangdProgram").get().asFile.absolutePath)
}
tasks.named<JavaExec>("run") {
    inputs.files(slangd).withPropertyName("slangd")
    systemProperty("ditto.ide.slangd", layout.buildDirectory.file("slangd/$slangdProgram").get().asFile.absolutePath)
}

val rustAnalyzerProgram = if (ditto.gradle.Packaging.TARGET_OS.startsWith("Windows")) "rust-analyzer.exe" else "rust-analyzer"

/**
 * The rust-analyzer dittoCODE ships, as packaging takes it (build/package-jars, which jpackage puts in the app
 * directory), run over a Cargo fixture (`analysis-stats`: it loads the workspace with Cargo and the standard library and
 * analyses every function), failing where it does not run on this system. CI runs it on Windows, Linux and macOS.
 */
val smokeRustAnalyzer by tasks.registering(Exec::class) {
    description = "Runs the rust-analyzer dittoCODE ships over a Cargo fixture."
    group = "verification"
    dependsOn("packageJars")
    val program = layout.buildDirectory.file("package-jars/$rustAnalyzerProgram")
    val fixture = temporaryDir.resolve("fixture")
    environment("RUSTUP_AUTO_INSTALL", "0")
    doFirst {
        fixture.deleteRecursively()
        fixture.resolve("src").mkdirs()
        fixture.resolve("Cargo.toml").writeText("[package]\nname = \"fixture\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
        fixture.resolve("src/main.rs").writeText("fn add_one(x: i32) -> i32 {\n    x + 1\n}\n\nfn main() {\n    println!(\"{}\", add_one(1));\n}\n")
        executable = program.get().asFile.absolutePath
        args("analysis-stats", fixture.absolutePath)
    }
}

/** The slangd dittoCODE ships, run on this system (ShippedSlangdTest): CI runs it on Windows, Linux and macOS. */
val smokeSlangd by tasks.registering(Test::class) {
    description = "Runs the slangd dittoCODE ships over a shader."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter { includeTestsMatching("ditto.ide.app.ShippedSlangdTest") }
}

tasks.named<ditto.gradle.ThirdPartyNotices>("thirdPartyNotices") {
    programs.from(project(":ditto-ide").tasks.named("rustAnalyzer"))
    programs.from(slangd.map { task -> fileTree(task.outputs.files.singleFile) })
}

/**
 * The notices of every system's libraries at once, where a package's own (thirdPartyNotices) are its system's: a library
 * with no terms recorded, or a licence text that moved, fails on any system, before a package is made.
 */
val everySystemNotices = thirdPartyNotices(
    "everySystemNotices",
    files(tasks.named<Sync>("installDist").map { it.destinationDir.resolve("lib") }).asFileTree,
)
everySystemNotices.configure {
    description = "Checks that the third-party notices can be written for Windows, Linux and macOS."
    programs.from(project(":ditto-ide").tasks.named("rustAnalyzer"))
    programs.from(slangd.map { task -> fileTree(task.outputs.files.singleFile) })
}

// What a package is made of is made by every check too: a break there otherwise shows only as the next package is built.
tasks.named("check") { dependsOn(everySystemNotices, "packageJars", "dittoCodeIcons", "ideSplash") }

/**
 * Makes the unsigned jars of a package smaller, without what the package has already or never uses:
 *
 * - the editor's files ([FILES] of `ditto/ide/`), which the native program reads from beside itself, are taken out of the
 *   jars into `ditto/ide` beside them, once, where Java reads them too (`ditto.ide.files`, ditto.ide.Bundled);
 * - the native libraries other systems would load from them ([libraryOf]).
 *
 * With [store], every entry is stored uncompressed (`STORED`) as well, letting the single-file launcher's zstd compressor
 * shrink class files and resources directly instead of carrying incompressible deflated zip streams (IDE-169).
 * Lives in a standalone object so Gradle's configuration cache captures no script reference.
 */
object PackedJars {
    /** The directories of `ditto/ide/` read through ditto.ide.Bundled alone: the files moved out of the jars, not a package's classes. */
    private val FILES = Regex("ditto/ide/(fonts|grammars|mermaid|vscode-themes)/.+(?<!\\.class)")

    /** What names the system and processor of a native library in the jars that carry every system's. */
    private val LIBRARIES = listOf(
        Regex("com/sun/jna/([a-z0-9]+-[a-z0-9-]+)/[^/]+"),
        Regex("toolkit/single/native/([a-z]+(?:-[a-z0-9_]+)?)/[^/]+"),
        Regex("org/jetbrains/kotlin/net/jpountz/util/([a-z0-9]+/[a-z0-9]+)/[^/]+"),
        Regex("org/jetbrains/kotlin/org/fusesource/jansi/internal/native/([A-Za-z]+/[a-z0-9_]+)/[^/]+"),
    )

    /** The names those jars have for [platform] (`windows-x86_64`), one for each of [LIBRARIES] that has it. */
    private fun namesOf(platform: String): Set<String> = when (platform) {
        "windows-x86_64" -> setOf("win32-x86-64", platform, "win32/amd64", "Windows/x86_64")
        "linux-x86_64" -> setOf("linux-x86-64", platform, "linux/amd64", "Linux/x86_64")
        "macos-aarch64" -> setOf("darwin-aarch64", platform, "darwin/aarch64", "Mac/arm64")
        else -> error("no native libraries are known for $platform")
    }

    /** The system and processor the library [entry] is for, as its jar names them; null for any other entry. */
    private fun libraryOf(entry: String): String? = LIBRARIES.firstNotNullOfOrNull { it.matchEntire(entry) }?.groupValues?.get(1)

    fun pack(directory: File, platform: String, store: Boolean) {
        val epoch = FileTime.fromMillis(0)
        val jars = directory.listFiles { file -> file.isFile && file.name.endsWith(".jar") }.orEmpty().sorted()
        if (jars.isEmpty()) return
        val workers = minOf(jars.size, Runtime.getRuntime().availableProcessors().coerceIn(1, 8))
        val pool = Executors.newFixedThreadPool(workers)
        try {
            val futures = jars.map { jar ->
                pool.submit(Runnable {
                    rewrite(jar, epoch, directory, namesOf(platform), store)?.let { stored ->
                        Files.move(stored.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                })
            }
            for (future in futures) future.get()
        } finally {
            pool.shutdownNow()
        }
    }

    private fun rewrite(jar: File, epoch: FileTime, directory: File, own: Set<String>, store: Boolean): File? {
        ZipFile(jar).use { zip ->
            val entries = zip.entries().asSequence().toList()
            val signed = entries.any { entry ->
                entry.name.startsWith("META-INF/", ignoreCase = true) &&
                    listOf(".sf", ".rsa", ".dsa", ".ec").any { entry.name.endsWith(it, ignoreCase = true) }
            }
            if (signed) return null
            val moved = entries.filter { !it.isDirectory && FILES.matches(it.name) }
            for (entry in moved) {
                val file = directory.resolve(entry.name).apply { parentFile.mkdirs() }
                check(file.canonicalPath.startsWith(directory.canonicalPath + File.separator)) { "${jar.name} names a file outside: ${entry.name}" }
                zip.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
            }
            val left = moved.toSet() + entries.filter { entry -> libraryOf(entry.name)?.let { it !in own } == true }
            if (left.isEmpty() && (!store || entries.none { it.method != ZipEntry.STORED })) return null
            val ordered = (entries - left).sortedWith(
                compareBy<ZipEntry> {
                    when (it.name) {
                        "META-INF/" -> 0
                        "META-INF/MANIFEST.MF" -> 1
                        else -> 2
                    }
                }.thenBy { it.name },
            )
            val out = jar.resolveSibling("${jar.name}.store.tmp")
            val seen = HashSet<String>(ordered.size)
            val crc = CRC32()
            try {
                ZipOutputStream(out.outputStream().buffered()).use { target ->
                    for (entry in ordered) {
                        if (!seen.add(entry.name)) continue
                        val bytes = if (entry.isDirectory) ByteArray(0) else zip.getInputStream(entry).use { it.readAllBytes() }
                        val copy = ZipEntry(entry.name).apply { lastModifiedTime = epoch }
                        if (store) {
                            crc.reset()
                            crc.update(bytes)
                            copy.method = ZipEntry.STORED
                            copy.size = bytes.size.toLong()
                            copy.compressedSize = bytes.size.toLong()
                            copy.crc = crc.value
                        }
                        target.putNextEntry(copy)
                        if (bytes.isNotEmpty()) target.write(bytes)
                        target.closeEntry()
                    }
                }
            } catch (failure: Throwable) {
                out.delete()
                throw failure
            }
            return out
        }
    }
}

// The JDK's parameter names the IDE shows, which its runtime image has no sources for (ditto-ide's build).
// Windows and Linux ship as zstd-compressed single-file launchers, where storing unsigned jars and the JDK modules
// image uncompressed cuts >60 MB (IDE-169); macOS ships an unpacked .app bundle, so it keeps both deflated.
val storePackageJars = !ditto.gradle.Packaging.TARGET_OS.startsWith("Mac")
val jlinkCompress = if (storePackageJars) "zip-0" else "zip-9"
/** The system and processor packaged for, as the toolkit's jars name them: the three dittoCODE is released for. */
val packagePlatform = ditto.gradle.Packaging.TARGET_OS.let { if (it.startsWith("Windows")) "windows-x86_64" else if (it.startsWith("Mac")) "macos-aarch64" else "linux-x86_64" }
tasks.named<Sync>("packageJars") {
    inputs.property("storePackageJars", storePackageJars)
    from(project(":ditto-ide").tasks.named("jdkParameterNamesJar"))
    from(project(":ditto-ide").tasks.named("rustAnalyzer"))
    from(slangd)
    val jarsDir = destinationDir
    val store = storePackageJars
    val platform = packagePlatform
    inputs.property("platform", platform)
    doLast { PackedJars.pack(jarsDir, platform, store) }
}

/** dittoCODE's mark as its launcher wears it (ditto.ide.app.DittoCodeIcons), into build/icons. */
val dittoCodeIcons by tasks.registering(JavaExec::class) {
    description = "Draws dittoCODE's icons for packaging from its mark."
    val dir = layout.buildDirectory.dir("icons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("ditto.ide.app.DittoCodeIcons")
    args(dir.get().asFile.absolutePath)
    // It draws into images, never onto a screen.
    jvmArgs("-Djava.awt.headless=true")
    outputs.dir(dir)
}

/** Where a package's Java finds the files [PackedJars] took out of its jars: beside them. */
val editorFilesOption = "-Dditto.ide.files=\$APPDIR"

val packageIde by tasks.registering(Exec::class) {
    description = "Packages dittoCODE with its own runtime into build/image/ditto-ide (jpackage)."
    group = "distribution"
    dependsOn("packageJars", dittoCodeIcons)
    val icons = layout.buildDirectory.dir("icons")
    val lib = layout.buildDirectory.dir("package-jars")
    val output = layout.buildDirectory.dir("image")
    val gradleHome = gradle.gradleUserHomeDir
    val windows = System.getProperty("os.name").startsWith("Windows")
    val mac = System.getProperty("os.name").startsWith("Mac")
    // Its first start opens a window: on Linux, on a display of its own where the machine has none.
    val display = ditto.gradle.HeadlessDisplay.own(this)
    usesService(display)
    // The toolkit's desktop program is in the packaging tool's jars: the first start runs on a private desktop of its own on Windows.
    val tool = packagingToolJars()
    inputs.dir(lib).withPropertyName("jars")
    inputs.dir(icons).withPropertyName("icons")
    inputs.property("modules", javaModules)
    inputs.property("jlinkCompress", jlinkCompress)
    val imageName = ditto.gradle.Packaging.image("ditto-ide")
    outputs.dir(output.map { it.dir(imageName) })
    val files = fileServices
    val mainJar = "ditto-ide-app-${project.version}.jar"
    val modules = javaModules
    val compress = jlinkCompress
    val javaOptions = ideJavaOptions
    val analyzer = rustAnalyzerProgram
    val shippedSlangd = slangdProgram
    val filesOption = editorFilesOption
    val version = project.version.toString().removeSuffix("-SNAPSHOT")
    doFirst {
        files.delete(output.get().dir(imageName))
        executable = ditto.gradle.PinnedJava.command(gradleHome, "jpackage").absolutePath
        args(
            "--type", "app-image",
            "--name", "ditto-ide",
            *ditto.gradle.Packaging.macIdentity("com.isycat.dittocode").toTypedArray(),
            // What macOS' menu bar and Dock name it by.
            *(if (mac) arrayOf("--mac-package-name", "dittoCODE") else emptyArray()),
            // What Windows' taskbar and the file's properties name it by (its version information's description).
            "--description", "dittoCODE",
            "--vendor", "isycat",
            "--input", lib.get().asFile.absolutePath,
            "--main-jar", mainJar,
            "--main-class", "ditto.ide.app.DittoCodeKt",
            *javaOptions.flatMap { listOf("--java-options", it) }.toTypedArray(),
            "--java-options", "-Dsun.awt.noerasebackground=true",
            "--java-options", "-Dsun.java2d.d3d=false",
            // The rust-analyzer it ships, for a toolchain without one (ditto.ide.code.rust.RustAnalyzer).
            "--java-options", "-Dditto.ide.rustAnalyzer=\$APPDIR/$analyzer",
            // The slangd it ships, for Slang's problems (ditto.ide.slang.Slangd).
            "--java-options", "-Dditto.ide.slangd=\$APPDIR/$shippedSlangd",
            "--java-options", filesOption,
            *ditto.gradle.Packaging.NATIVE_OPTIONS.flatMap { listOf("--java-options", it) }.toTypedArray(),
            "--add-modules", modules.joinToString(","),
            // jpackage's own jlink options, less the stripping of the commands, as java makes the class cache below.
            "--jlink-options", "--strip-debug --no-man-pages --no-header-files --compress=$compress",
            "--icon", ditto.gradle.Packaging.icon(icons.get().asFile, "dittocode").absolutePath,
            "--dest", output.get().asFile.absolutePath,
        )
    }
    val trained = rootProject.layout.projectDirectory.file("ditto-ide/src/commonMain/kotlin/ditto/ide/code/CodeView.kt")
    val repository = rootProject.layout.projectDirectory
    val opens = layout.projectDirectory.file("src/main/resources/ditto/ide/app/opens.tsv")
    inputs.file(opens).withPropertyName("opens")
    doLast {
        val image = output.get().dir(imageName)
        if (windows) files.delete(files.tree(image.dir("runtime"), ditto.gradle.Packaging.WINDOWS_UCRT))
        ditto.gradle.Packaging.unpackJna(image.dir(ditto.gradle.Packaging.APP_DIRECTORY).asFile)
        // None of Java's command-line tools but java, which makes the class cache below.
        val bin = image.dir(if (windows) "runtime/bin" else if (mac) "Contents/runtime/Contents/Home/bin" else "lib/runtime/bin")
        files.fs.delete { delete(files.objects.fileTree().from(bin).matching { include(if (windows) "*.exe" else "*"); exclude(if (windows) "java.exe" else "java") }) }
        // Its class cache (Java 25's AOT cache), from a first start off the screen opening this repository's directory
        // (its README's preview drawn, as a directory opens) and then the editor's CodeView.kt, which ends once the
        // file's first analysis is drawn too: a large file of a large module, so the cache holds the profiles of most of
        // the Kotlin compiler, which a small one leaves cold.
        ditto.gradle.ClassArchive.train(image.asFile, "ditto-ide", temporaryDir.resolve("class-cache"), display.get().display(), ditto.gradle.ClassArchive.desktopProgram(tool.files, temporaryDir.resolve("desktop"))) {
            listOf("--off-screen", "--timed", repository.asFile.absolutePath, trained.asFile.absolutePath)
        }
        // A bundle says which version it is, which the program's updates read it by. jpackage takes none that begins with 0.
        if (mac) {
            val plist = image.asFile.resolve("Contents/Info.plist")
            val said = plist.readText()
            val numbered = Regex("(<key>CFBundle(?:ShortVersionString|Version)</key>\\s*<string>)[^<]*").replace(said) { it.groupValues[1] + version }
            check(numbered != said) { "the bundle's Info.plist names no version" }
            plist.writeText(numbered)
        }
        // On macOS, the files it edits declared in its Info.plist, under Open With alone (IdeFiles reads the same table),
        // with the light folded-page document icon wired into CFBundleTypeIconFile, then the bundle sealed again.
        ditto.gradle.Packaging.declareOpens(image.asFile, opens.asFile.readText())
        if (mac) {
            val docIcns = icons.get().file("dittocode-doc.icns").asFile
            if (docIcns.isFile) {
                docIcns.copyTo(image.asFile.resolve("Contents/Resources/${docIcns.name}"), overwrite = true)
                val plist = image.asFile.resolve("Contents/Info.plist")
                val patched = plist.readText().replace(
                    "<key>LSHandlerRank</key>\n<string>Alternate</string>",
                    "<key>LSHandlerRank</key>\n<string>Alternate</string>\n<key>CFBundleTypeIconFile</key>\n<string>dittocode-doc</string>",
                ).replace(
                    "<key>LSHandlerRank</key>\n            <string>Alternate</string>",
                    "<key>LSHandlerRank</key>\n            <string>Alternate</string>\n            <key>CFBundleTypeIconFile</key>\n            <string>dittocode-doc</string>",
                )
                plist.writeText(patched)
            }
        }
        ditto.gradle.Packaging.resign(image.asFile)
    }
    // On Linux, the toolkit's front launcher in place of jpackage's, so dittoCODE names files in every character whatever the locale.
    linuxFront(output.map { it.dir("ditto-ide") }, "ditto-ide")
}

/**
 * The card the single program shows the moment it starts, before Java is up, drawn as dittoCODE's own opening card first
 * shows (`ditto-ide --write-splash`, OpeningCard.writeSplash), into build/splash.
 */
val ideSplash by tasks.registering(JavaExec::class) {
    description = "Draws dittoCODE's opening card for its single program to show as it starts."
    group = "distribution"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("ditto.ide.app.DittoCodeKt")
    systemProperty("java.awt.headless", "true")
    val directory = layout.buildDirectory.dir("splash")
    outputs.dir(directory)
    argumentProviders += CommandLineArgumentProvider { listOf("--write-splash", directory.get().asFile.absolutePath) }
    val files = fileServices
    doFirst { files.delete(directory) }
}

/** dittoCODE as one program, build/package/ditto-ide (.exe on Windows; ditto-ide.app on macOS). This is what ships. */
val singleIde = singleFileTask(
    "singleIde",
    packageIde.map { layout.buildDirectory.dir("image/${ditto.gradle.Packaging.image("ditto-ide")}").get() },
    ditto.gradle.Packaging.launcher("ditto-ide"),
    layout.buildDirectory.dir(providers.gradleProperty("ditto.ide.packageDir").orElse("package")).map { it.file(ditto.gradle.Packaging.program("ditto-ide")) },
    "dittocode",
    ideSplash.map { layout.buildDirectory.dir("splash").get() },
)

/**
 * The packaged JVM dittoCODE's smoke test (`ditto-ide --smoke`): it opens a scratch project with Kotlin and Rust
 * sources, draws the window off the screen into build/ide-smoke/smoke-jvm.png, analyses the Kotlin file and reads both
 * Kotlin and Rust folds, failing the build where any of it fails. On Windows it runs the single program as it ships.
 */
val smokeIde by tasks.registering {
    description = "Runs the packaged JVM dittoCODE's smoke test."
    group = "verification"
    val windows = System.getProperty("os.name").startsWith("Windows")
    dependsOn(if (windows) singleIde else packageIde)
    val packageDir = layout.buildDirectory.dir(providers.gradleProperty("ditto.ide.packageDir").orElse("package"))
    val packaged = layout.buildDirectory.dir("image/${ditto.gradle.Packaging.image("ditto-ide")}")
    val single = packageDir.map { it.file("ditto-ide.exe") }
    val picture = layout.buildDirectory.file("ide-smoke/smoke-jvm.png")
    val scratch = temporaryDir
    val display = ditto.gradle.HeadlessDisplay.own(this)
    usesService(display)
    if (windows) inputs.file(single).withPropertyName("program") else inputs.dir(packaged).withPropertyName("package")
    outputs.file(picture)
    val execs = objects.newInstance<SmokeExec>().operations
    doLast {
        val projectDir = Files.createTempDirectory("ditto-ide-smoke").toFile()
        val home = scratch.resolve("home").apply { deleteRecursively(); mkdirs() }
        try {
            projectDir.resolve("src/Main.kt").apply {
                parentFile.mkdirs()
                writeText("class Greeter(private val target: String) {\n    fun greet(): String {\n        return \"Hello, \$target\"\n    }\n}\n\nfun main() {\n    println(Greeter(\"world\").greet())\n}\n")
            }
            projectDir.resolve("src/main.rs").apply {
                parentFile.mkdirs()
                writeText("fn add_one(x: i32) -> i32 {\n    x + 1\n}\n\nfn main() {\n    println!(\"{}\", add_one(41));\n}\n")
            }
            val outPicture = picture.get().asFile.apply { parentFile.mkdirs(); delete() }
            val exe = if (windows) single.get().asFile.absolutePath else packaged.get().file(ditto.gradle.Packaging.launcher("ditto-ide")).asFile.absolutePath
            val said = ByteArrayOutputStream()
            val started = System.nanoTime()
            val ended = execs.exec {
                commandLine(exe, "--smoke", projectDir.absolutePath, outPicture.absolutePath)
                environment("HOME", home.absolutePath)
                environment("USERPROFILE", home.absolutePath)
                environment("JAVA_TOOL_OPTIONS", "-Dditto.ide.gradle.read=false")
                display.get().display()?.let { environment("DISPLAY", it) }
                standardOutput = said
                errorOutput = said
                isIgnoreExitValue = true
            }
            val log = said.toString().trim()
            println("smokeIde: ended with ${ended.exitValue} after ${(System.nanoTime() - started) / 1_000_000_000} s\n$log")
            check(ended.exitValue == 0) { "packaged JVM smoke test ended with ${ended.exitValue}:\n$log" }
            check(outPicture.isFile && outPicture.length() > 0) { "smokeIde wrote no picture at $outPicture" }
            val decoded = checkNotNull(javax.imageio.ImageIO.read(outPicture)) { "smokeIde picture is not a valid PNG: $outPicture" }
            check(decoded.width > 0 && decoded.height > 0) { "smokeIde picture has zero size: ${decoded.width}x${decoded.height}" }
            println("smokeIde picture: ${outPicture.absolutePath} (${decoded.width}x${decoded.height}, ${outPicture.length()} bytes)")
        } finally {
            projectDir.deleteRecursively()
        }
    }
}

/**
 * The native dittoCODE's app directory (IDE-NATIVE-START), build/native-image: on Windows the program as its library
 * (ditto-ide.dll), which the single-file launcher runs in its own process, on Linux its executable (ditto-ide); each with
 * Skia's library where the system needs it, the IDE's files (ditto/ide) and Toolkit Symbols beside it (ditto-ide-program).
 */
/** Toolkit Symbols, from the host's widgets, which the native program reads from beside itself. */
val nativeSymbolsFont: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
/** Opens the font's jar, kept with the task for the configuration cache. */
interface NativeArchives {
    @get:javax.inject.Inject val archives: ArchiveOperations
}
/** The host's toolkit-keeper, which ends the native program's processes once it has ended (toolkit.shell.OwnProcesses). */
val nativeKeeper: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
/** The host's toolkit-web, which draws a web page with the system's own engine for the native program (toolkit.web.WebView). */
val nativeWeb: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    nativeWeb("com.isycat:toolkit-webview-native:${libs.versions.editor.module.host.get()}")
    nativeSymbolsFont("com.isycat:toolkit-widgets-jvm:${libs.versions.editor.module.host.get()}")
    nativeKeeper("com.isycat:toolkit-single-native:${libs.versions.editor.module.host.get()}")
}

/**
 * The Windows app directory and Java runtime made on any system, for the native program's package built across systems
 * (-Dditto.package.os=Windows, from `packageJars` for Windows): the runtime by jlink from this system's pinned Java against
 * the pinned Windows Java's modules (jmods), the app directory as jpackage lays it out on Windows (the jars, their natives, the
 * launcher's .cfg, which the native program's JVM reads). No jpackage and no launcher: the native program is the launcher.
 * The class cache is made on Windows, where it starts. Nothing on Windows itself, where packageIde does this.
 */
val windowsImage by tasks.registering {
    description = "Makes the Windows app directory and runtime, with jlink, on any system (build/image-windows)."
    group = "distribution"
    onlyIf("a package for Windows made on another system") { ditto.gradle.Packaging.TARGET_OS.startsWith("Windows") && !System.getProperty("os.name").startsWith("Windows") }
    dependsOn("packageJars")
    val lib = layout.buildDirectory.dir("package-jars")
    val output = layout.buildDirectory.dir("image-windows")
    val gradleHome = gradle.gradleUserHomeDir
    val modules = javaModules
    val compress = jlinkCompress
    val javaOptions = ideJavaOptions
    val mainJar = "ditto-ide-app-${project.version}.jar"
    val analyzer = rustAnalyzerProgram
    val shippedSlangd = slangdProgram
    val filesOption = editorFilesOption
    inputs.dir(lib).withPropertyName("jars")
    inputs.property("modules", modules)
    inputs.property("jlinkCompress", compress)
    inputs.property("options", javaOptions)
    outputs.dir(output)
    val files = fileServices
    doLast {
        val image = output.get().asFile
        files.delete(output)
        val app = image.resolve(ditto.gradle.Packaging.APP_DIRECTORY).apply { mkdirs() }
        lib.get().asFile.copyRecursively(app)
        ditto.gradle.Packaging.unpackJna(app)
        // Each jar with the time it was packaged at, so the image made again takes the class cache made from the first.
        for (jar in app.listFiles { file -> file.name.endsWith(".jar") }!!) {
            Files.setLastModifiedTime(jar.toPath(), Files.getLastModifiedTime(lib.get().file(jar.name).asFile.toPath()))
        }
        // The runtime: this system's jlink over the Windows Java's modules.
        val modulesDirectory = ditto.gradle.PinnedJava.jmodsHome(gradleHome, "windows-x86_64")
        val jlink = ditto.gradle.PinnedJava.command(gradleHome, "jlink")
        val process = ProcessBuilder(
            jlink.absolutePath, "--module-path", modulesDirectory.absolutePath, "--add-modules", modules.joinToString(","),
            "--strip-debug", "--no-man-pages", "--no-header-files", "--compress=$compress", "--output", image.resolve("runtime").absolutePath,
        ).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "jlink could not make the Windows runtime:\n$said" }
        check(image.resolve("runtime/bin/java.exe").isFile) { "jlink made a runtime without bin/java.exe: not a Windows runtime" }
        // As packageIde has it: no Windows 7 and 8 runtime files, no Java command but java.
        files.delete(files.tree(output.get().dir("runtime"), ditto.gradle.Packaging.WINDOWS_UCRT))
        files.fs.delete { delete(files.objects.fileTree().from(image.resolve("runtime/bin")).matching { include("*.exe"); exclude("java.exe") }) }
        // The launcher's options file, as jpackage writes it: the jars (the main one first), the main class and the Java options.
        val jars = app.listFiles { file -> file.name.endsWith(".jar") }!!.map { it.name }.sorted()
        val classpath = listOf(mainJar) + jars.filter { it != mainJar }
        val options = javaOptions + listOf(
            "-Djpackage.app-version=1.0",
            "-Dsun.awt.noerasebackground=true",
            "-Dsun.java2d.d3d=false",
            "-Dditto.ide.rustAnalyzer=\$APPDIR/$analyzer",
            "-Dditto.ide.slangd=\$APPDIR/$shippedSlangd",
            filesOption,
        ) + ditto.gradle.Packaging.NATIVE_OPTIONS
        app.resolve("ditto-ide.cfg").writeText(
            "[Application]\n" + classpath.joinToString("") { "app.classpath=\$APPDIR\\$it\n" } + "app.mainclass=ditto.ide.app.DittoCodeKt\n\n" +
                "[JavaOptions]\n" + options.joinToString("") { "java-options=$it\n" },
        )
    }
}

val nativeImage by tasks.registering(Sync::class) {
    description = "Gathers the native dittoCODE's app directory (on macOS its bundle, ditto-ide.app)."
    group = "distribution"
    // Kotlin's analysis, the Gradle model and the tools on the JVM run in a JVM the program starts inside itself (the
    // module bridge): the JVM program's app directory and Java runtime as jpackage laid them out, whose launcher's .cfg
    // names the jars and the Java options (ditto.ide.jvmPart, the host's JvmBeside); the single-file packaging adds the app's own options there.
    // Made across systems (a Windows package on Linux, -Dditto.package.os=Windows), its image is windowsImage's, not jpackage's.
    val across = ditto.gradle.Packaging.TARGET_OS != System.getProperty("os.name")
    val filesOption = editorFilesOption
    val image = if (across) windowsImage.map { layout.buildDirectory.dir("image-windows").get() } else packageIde.map { layout.buildDirectory.dir("image/${ditto.gradle.Packaging.image("ditto-ide")}").get() }
    val appDirectory = ditto.gradle.Packaging.APP_DIRECTORY
    val os = ditto.gradle.Packaging.TARGET_OS
    val windows = os.startsWith("Windows")
    val mac = os.startsWith("Mac")
    // On macOS the program is the JVM program's bundle (its Info.plist, icon and identifier) with the native executable
    // as its launcher, Contents/MacOS/ditto-ide: what Finder and the Dock show and start.
    val bundle = if (mac) "${ditto.gradle.Packaging.image("ditto-ide")}/" else ""
    val runtimeDirectory = if (windows) "runtime" else if (mac) "Contents/runtime" else "lib/runtime"
    // The editor's files are beside the program, for itself and for its Java, which is told so below.
    from(image.map { it.dir(appDirectory) }) { into("$bundle$appDirectory"); exclude("ditto/**") }
    from(image.map { it.dir(runtimeDirectory) }) { into("$bundle$runtimeDirectory") }
    val archives = objects.newInstance<NativeArchives>().archives
    // toolkit-web beside the program, and on Windows what it finds the system's engine with.
    val web = "toolkit/web/native/${if (windows) "windows-x86_64" else if (mac) "macos-aarch64" else "linux-x86_64"}"
    from(nativeWeb.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) {
        include("$web/*")
        eachFile { path = (if (mac) "${bundle}Contents/MacOS/" else "") + name }
        includeEmptyDirs = false
        filePermissions { unix("rwxr-xr-x") }
    }
    if (windows) {
        // The program as a library (ditto-ide.dll), which the launcher runs in its own process, with the files
        // it reads from beside itself: the IDE's own (ditto/ide) and Toolkit Symbols.
        val library = project(":ditto-ide-program-library")
        dependsOn(":ditto-ide-program-library:linkReleaseSharedMingwX64")
        from(library.layout.buildDirectory.dir("bin/mingwX64/releaseShared")) {
            // The library's C header and import files are for programs that link it, not for the app.
            exclude("*.h", "*.def", "*.a", "*.lib")
            // Kotlin/Native writes a library's hyphens as underscores (ditto_ide_native.dll); the launcher's name is
            // its app's name, the program's own.
            rename("ditto_ide_native\\.dll", "ditto-ide.dll")
        }
        // The editor's files, its own and each language module's, as the program's link puts them beside it.
        from(rootProject.subprojects.map { it.file("src/jvmMain/resources/ditto/ide") }.filter { it.isDirectory }) { into("ditto/ide") }
        // The ditto design's fonts (ditto-fonts/), beside the program.
        from(files(project(":ditto-ide").layout.buildDirectory.dir("part-fonts")) { builtBy(":ditto-ide:partFonts") })
        // Its mark, which the window wears (the host's iconBeside), the borderless title-bar mark, and the document icon beside it.
        from(dittoCodeIcons) { include("dittocode.png", "dittocode-mark.png", "dittocode-doc.ico") }
        from(nativeSymbolsFont.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) {
            include("fonts/toolkit-symbols.ttf", "toolkit/ui/spell/**")
            exclude("toolkit/ui/spell/**/*.class")
        }
    } else {
        // The executable, with its files beside it (ditto-ide-program's link): the launcher's name is its app's
        // name, the program's own. In a bundle beside it is Contents/MacOS.
        val target = if (mac) "macosArm64" else "linuxX64"
        val beside = if (mac) "${bundle}Contents/MacOS" else ""
        dependsOn(":ditto-ide-program:linkReleaseExecutable${target.replaceFirstChar(Char::uppercase)}")
        from(project(":ditto-ide-program").layout.buildDirectory.dir("bin/$target/releaseExecutable")) {
            // Its debug information, which nothing of dittoCODE reads: a crash report names functions from the program itself.
            exclude("*.dSYM/**")
            rename("ditto-ide\\.kexe", "ditto-ide")
            if (mac) into(beside)
        }
        from(dittoCodeIcons) {
            include("dittocode.png", "dittocode-mark.png", "dittocode-doc.png")
            if (mac) into(beside)
        }
        // toolkit-keeper beside the program: what it starts ends once it has ended, however it ended.
        val keeper = "toolkit/single/native/${if (mac) "macos-aarch64" else "linux-x86_64"}/toolkit-keeper"
        from(nativeKeeper.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) {
            include(keeper)
            eachFile { path = "$beside/toolkit-keeper".removePrefix("/") }
            includeEmptyDirs = false
            filePermissions { unix("rwxr-xr-x") }
        }
        if (mac) {
            // The bundle's own files, less jpackage's launcher, which the executable takes the place of.
            from(image.map { it.dir("Contents") }) {
                into("${bundle}Contents")
                exclude("app/**", "runtime/**", "MacOS/ditto-ide", "_CodeSignature/**")
            }
        }
    }
    // Made across systems, the class cache comes from Windows, made there from this image's own jars and runtime, as another's
    // is refused: -Pditto.classCache=<ditto-ide.aot>.
    val classCache = if (across) providers.gradleProperty("ditto.classCache").orNull?.let { rootProject.file(it) } else null
    if (classCache != null) from(classCache) { into(appDirectory); rename { "ditto-ide.aot" } }
    // Kotlin's analysis compiled natively (ditto-ide-kotlin-native), which then answers in Java's place, where a build is
    // given it: -Pditto.ide.library=<file>. Without, Java answers.
    providers.gradleProperty("ditto.ide.library").orNull?.let(rootProject::file)?.let { analysis ->
        inputs.file(analysis).withPropertyName("analysisLibrary")
        val named = if (windows) "ditto-analysis.dll" else if (mac) "libditto-analysis.dylib" else "libditto-analysis.so"
        check(analysis.name == named) { "$analysis is not this system's $named" }
        from(analysis) { into("$bundle$appDirectory") }
    }
    into(layout.buildDirectory.dir("native-image"))
    // The JVM's class cache (ditto-ide.aot, ClassArchive) is refused where a jar's modified time differs from the one it
    // was made with, and a copy is written with the time it was copied at: the image's times are kept, to the nanosecond.
    doLast {
        val from = image.get().asFile
        for (directory in listOf(appDirectory, runtimeDirectory)) {
            // The editor's files, which are beside the program instead, are left out.
            from.resolve(directory).walkTopDown().onEnter { it != from.resolve("$appDirectory/ditto") }.filter { it.isFile }.forEach { source ->
                val copy = destinationDir.resolve(bundle + source.relativeTo(from).path).toPath()
                Files.setLastModifiedTime(copy, Files.getLastModifiedTime(source.toPath()))
            }
        }
        val besideJars = destinationDir.resolve("$bundle$appDirectory").toPath()
        val program = destinationDir.resolve(if (mac) "${bundle}Contents/MacOS" else "").toPath()
        val options = besideJars.resolve("ditto-ide.cfg").toFile()
        val placed = "-Dditto.ide.files=\$APPDIR/${besideJars.relativize(program).toString().replace('\\', '/')}"
        val said = options.readText()
        check(filesOption in said) { "$options does not say where the editor's files are" }
        options.writeText(said.replace(filesOption, placed))
        for (file in from.resolve("$appDirectory/ditto").walkTopDown().filter { it.isFile }) {
            val beside = program.resolve(file.relativeTo(from.resolve(appDirectory)).path)
            check(Files.isRegularFile(beside) && Files.mismatch(beside, file.toPath()) == -1L) { "the program has no $beside as its Java's jars had it" }
        }
        if (classCache != null) {
            check(classCache.length() > 0) { "no class cache: $classCache" }
            destinationDir.resolve("$appDirectory/ditto-ide.cfg").appendText("java-options=-XX:AOTCache=\$APPDIR/ditto-ide.aot\n")
        }
        // Without its word lists the program marks every technical word as misspelled, and says nothing of it.
        val beside = if (mac) "${bundle}Contents/MacOS/" else ""
        for (list in listOf("technical-words.txt", "vendor/cspell-words.txt.gz", "vendor/typos.txt.gz")) {
            check(destinationDir.resolve("${beside}toolkit/ui/spell/$list").isFile) { "the native program has no word list $list" }
        }
        // Without them its window wears no icon and it shows no logo.
        for (icon in listOf("dittocode.png", "dittocode-mark.png")) {
            check(destinationDir.resolve("$beside$icon").isFile) { "the native program has no picture $icon" }
        }
        // A bundle changed after jpackage signed it is signed again, ad hoc, or macOS will not start it.
        if (mac) {
            val signed = ProcessBuilder("codesign", "--force", "--deep", "--sign", "-", destinationDir.resolve(bundle).absolutePath)
                .redirectErrorStream(true).start()
            val log = signed.inputStream.bufferedReader().readText()
            check(signed.waitFor() == 0) { "the native bundle could not be signed:\n$log" }
        }
    }
}

/**
 * dittoCODE, the native program, as one program, build/package-native/ditto-ide(.exe): what is installed and what
 * the person starts. With the JVM program's opening card and, on Windows, its icon. On macOS the bundle nativeImage
 * makes is one program already, build/package-native/ditto-ide.app.
 */
val singleIdeNative = if (System.getProperty("os.name").startsWith("Mac")) {
    tasks.register("singleIdeNative") {
        description = "Writes the native dittoCODE's bundle as the program that ships."
        group = "distribution"
        val image = nativeImage.map { it.destinationDir }
        val shipped = layout.buildDirectory.dir("package-native").map { it.asFile }
        inputs.files(nativeImage)
        outputs.dir(shipped)
        doLast {
            fun run(vararg command: String) {
                val process = ProcessBuilder(*command).redirectErrorStream(true).start()
                val log = process.inputStream.bufferedReader().readText()
                check(process.waitFor() == 0) { "${command.joinToString(" ")} failed:\n$log" }
            }
            // By Apple's own tool, not Gradle's copy: the signatures of what is no program in Contents/MacOS (fonts, pictures,
            // word lists) are in the files' attributes, which Gradle leaves behind. It keeps the files' times too, over
            // which the class cache is refused (nativeImage).
            val to = shipped.get()
            check(to.deleteRecursively()) { "$to could not be emptied" }
            run("/usr/bin/ditto", image.get().path, to.path)
            // As a dittoCODE checks its next version before it takes it (toolkit.updates): one that fails here would never be updated to.
            for (bundle in to.listFiles { file -> file.extension == "app" }.orEmpty()) run("/usr/bin/codesign", "--verify", "--deep", "--strict", "--verbose=4", bundle.path)
        }
    }
} else {
    singleFileTask(
        "singleIdeNative",
        nativeImage.map { layout.buildDirectory.dir("native-image").get() },
        if (ditto.gradle.Packaging.TARGET_OS.startsWith("Windows")) "ditto-ide.dll" else "ditto-ide",
        layout.buildDirectory.dir("package-native").map { it.file(ditto.gradle.Packaging.program("ditto-ide")) },
        "dittocode",
        ideSplash.map { layout.buildDirectory.dir("splash").get() },
        icon = dittoCodeIcons.map { layout.buildDirectory.file("icons/dittocode.ico").get() },
    )
}

/**
 * Signs a release's programs, one in each of the directories windows-x64, linux-x64 and macos-arm64 of
 * -Prelease.dir=<directory>, and writes update.json beside them, which the program knows its new version by (release.yml).
 * The key is in the environment's RELEASE_KEY alone.
 */
signReleaseTask(
    "signRelease", program = "ide", version = providers.gradleProperty("version"),
    files = rootProject.layout.projectDirectory.dir(providers.gradleProperty("release.dir")),
)

/**
 * The plugin the smoke test installs (src/smokePlugin): an editor of its own, never part of the program. It is compiled
 * against the oldest plugin API dittoCODE runs, so the program that ships must run a plugin that was never rebuilt.
 */
val smokePlugin: SourceSet by sourceSets.creating
dependencies { "smokePluginCompileOnly"(libs.plugin.api.oldest) }

// What PluginApiTest compares: the plugin API as that oldest plugin was compiled against it, and as this program has it.
tasks.named<Test>("test") {
    val oldest: FileCollection = smokePlugin.compileClasspath
    val current: FileCollection = sourceSets.main.get().runtimeClasspath
    inputs.files(oldest).withPropertyName("oldestPluginApi").withNormalizer(ClasspathNormalizer::class)
    // In files: as arguments the two class paths are longer than a command line may be on Windows.
    val oldestList = temporaryDir.resolve("plugin-api-oldest.txt")
    val currentList = temporaryDir.resolve("plugin-api-current.txt")
    doFirst {
        oldestList.writeText(oldest.joinToString("\n"))
        currentList.writeText(current.joinToString("\n"))
    }
    jvmArgumentProviders += CommandLineArgumentProvider {
        listOf("-Dditto.plugin.api.oldest=$oldestList", "-Dditto.plugin.api.current=$currentList")
    }
}

val smokePluginJar by tasks.registering(Jar::class) {
    description = "Packs the plugin the shipped program's smoke test installs."
    from(smokePlugin.output)
    from(resources.text.fromString("ditto.ide.smoke.SmokePlugin\n")) {
        into("META-INF/services")
        rename { "com.isycat.editormodule.extension.EditorExtension" }
    }
    archiveBaseName = "smoke-plugin"
    destinationDirectory = layout.buildDirectory.dir("smoke-plugin")
}

/** Runs the program the smoke test starts, kept with the task for the configuration cache. */
interface SmokeExec {
    @get:javax.inject.Inject val operations: ExecOperations
}

/**
 * The shipped program's smoke test: build/package-native's one file, as the person starts it, opens a Kotlin and a
 * Markdown file of a scratch project, with a home of its own, off the screen, and a file only a plugin installed in that
 * home opens ([smokePlugin]). It must draw, find its icon and logo, open each file and end by itself, leave no crash
 * report, its analysis must read the Kotlin (the marks it keeps in the project), and the plugin's editor must draw.
 */
val smokeIdeNative by tasks.registering {
    description = "Runs the program that ships: it opens a Kotlin file, a Markdown file and a plugin's, off the screen."
    group = "verification"
    dependsOn(singleIdeNative, smokePluginJar)
    val os = System.getProperty("os.name")
    onlyIf("a package for another system does not run here") { ditto.gradle.Packaging.TARGET_OS == os }
    val windows = os.startsWith("Windows")
    val mac = os.startsWith("Mac")
    val program = layout.buildDirectory.file("package-native/" + if (mac) "ditto-ide.app/Contents/MacOS/ditto-ide" else ditto.gradle.Packaging.program("ditto-ide"))
    val picture = layout.buildDirectory.file("ide-smoke/smoke-native.png")
    val scratch = temporaryDir
    val display = ditto.gradle.HeadlessDisplay.own(this)
    usesService(display)
    val tool = files(configurations.named("packagingTool"))
    val plugin = files(smokePluginJar)
    val execs = objects.newInstance<SmokeExec>().operations
    outputs.file(picture)
    doLast {
        val desktop = ditto.gradle.ClassArchive.desktopProgram(tool.files, scratch.resolve("desktop"))
        for ((name, text) in listOf("Main.kt" to "fun twice(x: Int) = x * 2\n\nfun main() = println(twice(21))\n", "Notes.md" to "# Notes\n\nSome **bold** text.\n", "Plugin.smoke" to "")) {
            val root = scratch.resolve(name.substringBefore('.')).apply { deleteRecursively(); mkdirs() }
            val home = root.resolve("home").apply { mkdirs() }
            val file = root.resolve("project/src/$name").apply { parentFile.mkdirs(); writeText(text) }
            // A project of its own, not this repository's build, which its marks are kept beside. Its JVM asks Gradle for
            // nothing (GradleBuilds.reads), which would leave a Gradle process and its downloads behind.
            root.resolve("project/settings.gradle.kts").writeText("rootProject.name = \"smoke\"\n")
            if (name.endsWith(".smoke")) {
                val directory = home.resolve(".dittocode/plugins/smoke").apply { mkdirs() }
                plugin.singleFile.copyTo(directory.resolve("smoke.jar"))
                directory.resolve("package.json").writeText("""{"name":"smoke","dittocode":{"editorExtensions":["smoke"],"editorJars":["smoke.jar"]}}""")
            }
            val said = ByteArrayOutputStream()
            val started = System.nanoTime()
            val ended = execs.exec {
                commandLine(listOfNotNull(desktop?.absolutePath, program.get().asFile.absolutePath, "--timed", "--quit-after", if (name.endsWith(".md")) "10" else "45", file.absolutePath))
                environment("HOME", home.absolutePath)
                environment("USERPROFILE", home.absolutePath)
                environment("JAVA_TOOL_OPTIONS", "-Dditto.ide.gradle.read=false")
                display.get().display()?.let { environment("DISPLAY", it) }
                standardOutput = said
                errorOutput = said
                isIgnoreExitValue = true
            }
            val log = said.toString().trim()
            println("$name: ended with ${ended.exitValue} after ${(System.nanoTime() - started) / 1_000_000_000} s\n$log")
            val kept = home.walkTopDown().filter { it.isFile }.toList()
            check(ended.exitValue == 0) { "the program ended with ${ended.exitValue}" }
            check("AOT cache" !in log) { "its JVM refused the class cache it ships with" }
            check("first frame composed" in log) { "the program drew no frame" }
            check("its icon and its mark are beside it" in log) { "the program found no picture for its window or its title bar" }
            check(kept.any { it.name.startsWith("recent-files") && name in it.readText() }) { "$name did not open; it kept ${kept.map { it.relativeTo(home) }}" }
            val crashes = root.walkTopDown().filter { it.isFile && (it.extension == "dmp" || it.name.startsWith("hs_err") || "crash" in it.parentFile.name) }.toList()
            check(crashes.isEmpty()) { "it left crash reports: $crashes" }
            if (name.endsWith(".kt")) check(root.resolve("project").walkTopDown().any { it.isFile && "kotlin-marks" in it.path }) { "its JVM part did not analyse $name; the project holds ${root.resolve("project").walkTopDown().filter { it.isFile }.toList()}" }
            if (name.endsWith(".smoke")) check(File("$file.drawn").isFile) { "the plugin's editor did not draw $name" }
        }
        // Also capture the native program's rendered smoke picture and verify Rust folds via the linked native library.
        val picRoot = scratch.resolve("picture-project").apply { deleteRecursively(); mkdirs() }
        val picHome = scratch.resolve("picture-home").apply { deleteRecursively(); mkdirs() }
        picRoot.resolve("src/Main.kt").apply {
            parentFile.mkdirs()
            writeText("class Greeter(private val target: String) {\n    fun greet(): String {\n        return \"Hello, \$target\"\n    }\n}\n\nfun main() {\n    println(Greeter(\"world\").greet())\n}\n")
        }
        picRoot.resolve("src/main.rs").apply {
            parentFile.mkdirs()
            writeText("fn add_one(x: i32) -> i32 {\n    x + 1\n}\n\nfn main() {\n    println!(\"{}\", add_one(41));\n}\n")
        }
        val outPicture = picture.get().asFile.apply { parentFile.mkdirs(); delete() }
        val picSaid = ByteArrayOutputStream()
        val picStarted = System.nanoTime()
        val picEnded = execs.exec {
            commandLine(program.get().asFile.absolutePath, "--smoke", picRoot.absolutePath, outPicture.absolutePath)
            environment("HOME", picHome.absolutePath)
            environment("USERPROFILE", picHome.absolutePath)
            display.get().display()?.let { environment("DISPLAY", it) }
            standardOutput = picSaid
            errorOutput = picSaid
            isIgnoreExitValue = true
        }
        val picLog = picSaid.toString().trim()
        println("smokeIdeNative picture run: ended with ${picEnded.exitValue} after ${(System.nanoTime() - picStarted) / 1_000_000_000} s\n$picLog")
        check(picEnded.exitValue == 0) { "native smoke picture ended with ${picEnded.exitValue}:\n$picLog" }
        check(outPicture.isFile && outPicture.length() > 0) { "smokeIdeNative wrote no picture at $outPicture" }
        val decoded = checkNotNull(javax.imageio.ImageIO.read(outPicture)) { "smokeIdeNative picture is not a valid PNG: $outPicture" }
        check(decoded.width > 0 && decoded.height > 0) { "smokeIdeNative picture has zero size: ${decoded.width}x${decoded.height}" }
        println("smokeIdeNative picture: ${outPicture.absolutePath} (${decoded.width}x${decoded.height}, ${outPicture.length()} bytes)")
    }
}
