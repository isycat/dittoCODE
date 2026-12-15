import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("com.isycat.native")
}

// The code editors: what the IDE as an editor module (ditto-ide-module) and dittoCODE (ditto-ide-app) are built on.
// Common code builds for the JVM and natively (Linux, Windows, macOS), so dittoCODE can run as a native program
// (IDE-NATIVE-START); the JVM-only parts (the Kotlin analysis, the Gradle model, ktlint, the language servers' processes)
// stay in jvmMain, which a native program reaches through the module bridge.
kotlin {
    jvmToolchain(21)
    jvm()
    linuxX64()
    mingwX64()
    macosArm64()

    // Linux and Windows draw through compose-native, on the host's native frame (composeNativeMain); macOS through
    // Compose's own macOS build.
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
            api("org.jetbrains.compose.foundation:foundation:${libs.versions.compose.get()}")
            api(libs.toolkit.files)
            // The keys and keymap every program on the host shares: the code editors' keys are declared and run through them.
            api(libs.toolkit.app.shell)
            // The widgets and theme the code views draw with.
            api(libs.toolkit.widgets)
            // The system's file dialogs, on every target (a theme imported from a file).
            implementation(libs.toolkit.dialogs)
            // The TextMate engine (ditto-ide-textmate), with Oniguruma for the expressions joni cannot read.
            api(project(":ditto-ide-textmate"))
            // VS Code's grammars and themes, read as VS Code reads them (JSON among them).
            implementation(libs.kotlinx.serialization.json)
            // Markdown parsed as commonmark-java parses it, ported to common Kotlin (ditto-commonmark).
            implementation(project(":ditto-commonmark"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.atomicfu)
            // The services whose part runs in another runtime (KotlinAnalyses): their calls as messages.
            implementation(libs.editor.module.api)
            // Views of a document and their Source / Split / Preview choice, the host's for every program (IDE-137).
            api(libs.editor.module.api.ui)
            // The language servers and tools it starts and talks to (ChildProcess); what a native program opens for the
            // person outside itself (a document's links).
            implementation(libs.toolkit.shell)
        }
        nativeMain.dependencies {
            // Kotlin's analysis in the JVM the program starts inside itself (KotlinAnalyses).
            implementation(libs.editor.module.bridge)
        }
        jvmMain.dependencies {
            // The services a host in another runtime calls (KotlinChecks), implemented here (JvmKotlinChecks).
            implementation(project(":ditto-ide-services"))
            api(libs.toolkit.ui)
            implementation(libs.compose.foundation)
            implementation(libs.kotlinx.coroutines.swing)
            // Kotlin resolved by the Kotlin compiler's K2 frontend, for IntelliJ's semantic colours.
            implementation(libs.kotlin.compiler)
            // Particle effects are Kotlin scripts, which the frontend reads through its scripting plugin.
            implementation(libs.kotlin.scripting.compiler)
            // Gradle builds read as IntelliJ reads them, through Gradle's Tooling API (ditto.ide.gradle), and their Kotlin
            // scripts analysed as Gradle compiles them: with the SAM-with-receiver and assignment plugins its Kotlin DSL turns on.
            implementation(libs.gradle.tooling.api)
            implementation(libs.kotlin.sam.with.receiver.compiler)
            implementation(libs.kotlin.assignment.compiler)
            // Rust read as rust-analyzer reads it (its parser and folding, MIT or Apache 2.0), in dittoCODE's native IDE library.
            runtimeOnly(project(":ditto-ide-native"))
            // Where it loads from.
            implementation(libs.toolkit.libraries)
            // Kotlin formatted by ktlint (MIT), the Kotlin standard formatter: Reformat Code, and on save where chosen.
            implementation(libs.ktlint.rule.engine)
            implementation(libs.ktlint.ruleset.standard)
            runtimeOnly(libs.slf4j.nop)
        }
        jvmTest.dependencies {
            // The off-screen scene code views are tested in, which the IDE module and the program test with too.
            implementation(project(":ditto-ide-testing"))
            // Markdown's module, for the editor's tests of what every language gets (spelling, typing, colours).
            implementation(project(":ditto-ide-markdown"))
            // The bridge's JVM end, which the native tests' JVM runs Kotlin's analysis behind.
            implementation(libs.editor.module.bridge)
            implementation(kotlin("test"))
            implementation(libs.compose.ui.test)
            // The test session hook that gives the editor its languages (LanguagesForTests).
            implementation("org.junit.platform:junit-platform-launcher")
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
            runtimeOnly(libs.skiko.macos.x64)
            runtimeOnly(libs.skiko.macos.arm64)
        }
    }
}

/** Gradle's service for running programs, for a task that runs one only where what it makes is not kept already. */
interface JdkNamesExec {
    @get:Inject
    val operations: ExecOperations
}

/**
 * The JDK's parameter names a packaged IDE carries (ditto.ide.code.kotlin.JdkParameterNames), whose runtime image
 * has no sources to read them from: an index made from the sources of the JDK the IDE and the editor are packaged on
 * (21), in a jar of its own that their packaging adds. It is made once per JDK, and kept in Gradle's user home by the
 * JDK's version and the index's format (JdkParameterNames.HEADER's), so packaging pays for it once, not per build. A
 * JDK without sources makes no index (the IDE then shows a JDK method's parameters as its class files name them).
 */
val jdkParameterNamesIndex by tasks.registering {
    description = "Makes the index of the JDK's parameter names the packaged IDE carries."
    val launcher = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
    val main = kotlin.jvm().compilations.getByName("main")
    val classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    val kept = gradle.gradleUserHomeDir.resolve("caches/dittocode/jdk-parameter-names/1")
    val out = layout.buildDirectory.dir("jdk-parameter-names")
    val execs = objects.newInstance<JdkNamesExec>().operations
    // What the index is of: the JDK and the index's format; the code that writes it is not (its format names a change).
    inputs.property("jdk", launcher.map { it.metadata.javaRuntimeVersion })
    inputs.property("format", 1)
    outputs.dir(out)
    dependsOn(classpath)
    doLast {
        val jdk = launcher.get().metadata
        val home = jdk.installationPath.asFile
        val target = out.get().asFile.apply { deleteRecursively() }.resolve("ditto/ide/code/kotlin/jdk-parameter-names.gz")
        val index = kept.resolve("${jdk.javaRuntimeVersion}.gz")
        if (!index.isFile) {
            val sources = listOf(home.resolve("lib/src.zip"), home.resolve("src.zip")).firstOrNull { it.isFile }
            if (sources == null) {
                logger.warn("The JDK at $home has no sources (lib/src.zip): the packaged IDE carries no JDK parameter names.")
                return@doLast
            }
            execs.javaexec {
                this.classpath = classpath
                mainClass.set("ditto.ide.code.kotlin.JdkParameterNamesIndex")
                args(sources.absolutePath, jdk.javaRuntimeVersion, index.absolutePath)
            }
        }
        index.copyTo(target)
    }
}

val jdkParameterNamesJar by tasks.registering(Jar::class) {
    description = "The jar the packaged IDE carries the JDK's parameter names in."
    from(jdkParameterNamesIndex)
    archiveFileName.set("ditto-ide-jdk-parameter-names.jar")
    destinationDirectory.set(layout.buildDirectory.dir("jdk-parameter-names-jar"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// Published beside the jar, for a host program that packages the IDE module from repo.isycat.com with its own Java runtime.
extensions.configure<PublishingExtension> {
    // On the jar of each coordinate a program names it by: com.isycat:ditto-ide (the root, which a classifier is looked up
    // beside: variantOf(libs.ditto.ide) { classifier("jdk-parameter-names") }, as 0.6.0 had it) and its JVM module.
    for (publication in listOf("kotlinMultiplatform", "jvm")) {
        publications.named<MavenPublication>(publication) { artifact(jdkParameterNamesJar) { classifier = "jdk-parameter-names" } }
    }
}

/**
 * The pinned Slang compiler, downloaded once per machine into the Gradle user home and verified by SHA-256.
 *
 * Bumping Slang means changing [VERSION] and every digest together; the old version's directory is removed on
 * first use of a new one, so the cache never holds more than one Slang.
 */
object SlangToolchain {
    const val VERSION = "2026.19"

    private class Release(val asset: String, val sha256: String)

    private val releases = mapOf(
        "windows-x86_64" to Release("slang-$VERSION-windows-x86_64.zip", "fc922f214b5d115f663932e59e80e0f6b6cc6fae140979cf307da6459b6f8f33"),
        "linux-x86_64" to Release("slang-$VERSION-linux-x86_64-glibc-2.28.zip", "7104ec8c2804a59a8efda4f2e0676a3ff37fe1dc2163c59c51d2681c78557655"),
        "macos-aarch64" to Release("slang-$VERSION-macos-aarch64.zip", "f77d89b91ec63698a7a8e5aa4316ce08b70d3211a236640ee4551f55be85d9ed"),
        "macos-x86_64" to Release("slang-$VERSION-macos-x86_64.zip", "c5e18233c0b90cc651c792ec4c4e4a467a9a101ffb6301643aab89c016b48e42"),
    )


    /**
     * Returns the `slangc` executable, installing it under [gradleUserHome] if needed. Safe across concurrent tasks and
     * builds: tasks in this class loader install one at a time, and every install unpacks into a directory of its own that
     * is moved into place whole, so a second install (another build, or this plugin loaded twice) finds it there and
     * stops. No file lock: a JVM may hold only one lock on a file, so two tasks locking it at once fail.
     */
    @Synchronized
    fun slangc(gradleUserHome: File): File {
        val platform = platform()
        val release = releases[platform] ?: error("no pinned Slang release for $platform")
        val root = File(gradleUserHome, "caches/dittocode/slang")
        val home = File(root, "$VERSION/$platform")
        val exe = File(home, if (platform.startsWith("windows")) "bin/slangc.exe" else "bin/slangc")
        if (exe.isFile) return exe
        root.listFiles { f -> f.isDirectory && f.name != VERSION }?.forEach { it.deleteRecursively() }
        install(release, home, exe.relativeTo(home).path, executable = !platform.startsWith("windows"))
        check(exe.isFile) { "Slang $VERSION installed without ${exe.name}" }
        return exe
    }

    private fun install(release: Release, home: File, exe: String, executable: Boolean) {
        val url = "https://github.com/shader-slang/slang/releases/download/v$VERSION/${release.asset}"
        home.parentFile.mkdirs()
        val zip = File.createTempFile("slang-", ".zip")
        val staging = Files.createTempDirectory(home.parentFile.toPath(), "${home.name}.partial-").toFile()
        try {
            URI(url).toURL().openStream().use { input -> Files.copy(input, zip.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            val digest = MessageDigest.getInstance("SHA-256").digest(zip.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest == release.sha256) { "Slang download $url has SHA-256 $digest, expected ${release.sha256}" }
            ZipFile(zip).use { archive ->
                for (entry in archive.entries()) {
                    val target = File(staging, entry.name).canonicalFile
                    check(target.toPath().startsWith(staging.canonicalFile.toPath())) { "Slang archive entry escapes: ${entry.name}" }
                    if (entry.isDirectory) target.mkdirs() else {
                        target.parentFile.mkdirs()
                        archive.getInputStream(entry).use { Files.copy(it, target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
                    }
                }
            }
            if (executable) File(staging, exe).setExecutable(true)
            try {
                Files.move(staging.toPath(), home.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: IOException) {
                // Another install moved its copy in first: that one is used.
                if (!File(home, exe).isFile) throw e
            }
        } finally {
            zip.delete()
            staging.deleteRecursively()
        }
    }

    private fun platform(): String {
        val os = System.getProperty("os.name").lowercase()
        val arch = when (val a = System.getProperty("os.arch").lowercase()) {
            "amd64", "x86_64" -> "x86_64"
            "aarch64", "arm64" -> "aarch64"
            else -> a
        }
        val family = when {
            os.startsWith("windows") -> "windows"
            os.startsWith("mac") -> "macos"
            else -> "linux"
        }
        return "$family-$arch"
    }
}

/**
 * The pinned Slang compiler, as the system property a test JVM reads it by (ditto.ide.code.languages.SlangFormat): its
 * tests check shaders with slangc and its tools. Holding files alone, so the configuration cache keeps the task.
 */
class SlangCompilerProperties(private val gradleUserHome: java.io.File) : org.gradle.process.CommandLineArgumentProvider {
    override fun asArguments(): List<String> = listOf(
        "-Dditto.ide.slangc=${SlangToolchain.slangc(gradleUserHome).absolutePath}",
        "-Dditto.ide.slang.version=${SlangToolchain.VERSION}",
    )
}

/** The pinned Slang compiler, which shaders are checked with; the IDE's tests read none of the engine's shader modules. */
val slangProperties = SlangCompilerProperties(gradle.gradleUserHomeDir)

// The Kotlin standard library's sources, which the IDE goes to and inlines library declarations from: fetched into
// Gradle's cache, where the IDE finds a library's sources beside its jar, as IntelliJ attaches them (JarSources).
val stdlibSources: Configuration by configurations.creating { isTransitive = false }
dependencies { stdlibSources("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}:sources") }

/**
 * rust-analyzer as dittoCODE ships it, for a Rust project whose toolchain has none of its own (rustup leaves it out of
 * its default profile), as VS Code's rust-analyzer extension ships it: one release, pinned with each platform's
 * SHA-256, into build/rust-analyzer for this platform. jpackage takes it in with the jars, into the app directory; the
 * tests analyse Rust with it, as the person's dittoCODE does.
 */
val rustAnalyzerRelease = "2026-12-07"
val rustAnalyzerAssets = mapOf(
    "x86_64-unknown-linux-gnu.gz" to "d31e5f520870877b137d24ea24bc6764d4bc901758b95d84bbd2c5292da8bb9f",
    "aarch64-unknown-linux-gnu.gz" to "11f90183ce911c8f9485dd9edfefe56e8cba51fd5e92fef58b06f7c0ddaac174",
    "x86_64-pc-windows-msvc.zip" to "d64c934956b50792f121edc8286c1995c8d54ab127de6c061b6e5ded99a18fe5",
    "aarch64-pc-windows-msvc.zip" to "ed287da3d07b72e8ae608b7f9998e2628ff3ac0beadbc8cc6aa6184ee9129f11",
    "x86_64-apple-darwin.gz" to "18a5a622ff6f14b01660d82636b5ea8fd65347099c0dddd10cf6876589c043da",
    "aarch64-apple-darwin.gz" to "47d30cff7d3437433e55f182fa60f44a5a71ae7133c177617140a59202adf2ae",
)
val rustAnalyzerProgram = if (System.getProperty("os.name").startsWith("Windows")) "rust-analyzer.exe" else "rust-analyzer"

val rustAnalyzer by tasks.registering {
    description = "Fetches the rust-analyzer release dittoCODE ships, for this platform, into build/rust-analyzer."
    val os = System.getProperty("os.name")
    val arch = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "aarch64" else "x86_64"
    val asset = arch + when {
        os.startsWith("Windows") -> "-pc-windows-msvc.zip"
        os.startsWith("Mac") -> "-apple-darwin.gz"
        else -> "-unknown-linux-gnu.gz"
    }
    val sha256 = rustAnalyzerAssets.getValue(asset)
    val url = "https://github.com/rust-lang/rust-analyzer/releases/download/$rustAnalyzerRelease/rust-analyzer-$asset"
    val program = rustAnalyzerProgram
    val release = rustAnalyzerRelease
    inputs.property("url", url)
    inputs.property("sha256", sha256)
    val dir = layout.buildDirectory.dir("rust-analyzer")
    outputs.dir(dir)
    doLast {
        val bytes = URI(url).toURL().openStream().use { it.readAllBytes() }
        val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(got == sha256) { "rust-analyzer $release ($asset) has SHA-256 $got, not the pinned $sha256" }
        val target = dir.get().asFile.apply { deleteRecursively(); mkdirs() }.resolve(program)
        if (asset.endsWith(".zip")) {
            ZipInputStream(bytes.inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.first { it.name == program }
                target.outputStream().use { zip.copyTo(it) }
            }
        } else {
            GZIPInputStream(bytes.inputStream()).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        target.setExecutable(true, false)
    }
}

tasks.withType<Test>().configureEach {
    // Resolved before the tests run, so they find the sources in the cache rather than download them.
    inputs.files(stdlibSources).withPropertyName("stdlibSources").withNormalizer(ClasspathNormalizer::class.java)
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices (their
    // format on save, their code theme) nor changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    // Builds a test opens are never read from Gradle: a test that reads one says so (GradleBuilds.reads).
    systemProperty("ditto.ide.gradle.read", "false")
    // Nor the machine's VS Code: its grammars and themes would colour over the IDE's own, so a test's colours would
    // depend on whether VS Code is installed (12-09, JetBrainsConformanceTest: Rust 29 characters off with VS Code 1.150).
    systemProperty("ditto.ide.vscode.read", "false")
    // Rust analysed by the rust-analyzer dittoCODE ships, as the person's dittoCODE analyses it.
    inputs.files(rustAnalyzer).withPropertyName("rustAnalyzer")
    systemProperty("ditto.ide.rustAnalyzer", layout.buildDirectory.file("rust-analyzer/$rustAnalyzerProgram").get().asFile.absolutePath)
    // The editor's tips and previews open off the screen: a test never shows anything on the screen of whoever uses the machine.
    systemProperty("toolkit.offScreen", "true")
    jvmArgumentProviders += slangProperties
    // As the editor runs: AWT without Java2D's Direct3D pipeline.
    systemProperty("sun.java2d.d3d", "false")
    // Where tests write what they drew, to look at: none unless asked (-Pditto.ide.captures=<directory>).
    providers.gradleProperty("ditto.ide.captures").orNull?.let { systemProperty("ditto.ide.captures", it) }
    // A flight recording of the tests, for finding where measures spend their time (-Pditto.ide.jfr=<file>).
    providers.gradleProperty("ditto.ide.jfr").orNull?.let { jvmArgs("-XX:StartFlightRecording=filename=$it,settings=profile") }
    // The editing measures, run when asked (-Pditto.ide.bench=true), with the editor as it was (bench.old) and where to write them.
    for (name in listOf("ditto.ide.bench", "ditto.ide.bench.old", "ditto.ide.bench.out", "ditto.ide.vscode", "ditto.ide.jetbrains", "ditto.ide.jetbrains.report", "ditto.ide.jetbrains.all", "ditto.ide.jetbrains.islands", "ditto.ide.jetbrains.classpath", "ditto.ide.jetbrains.context", "ditto.ide.jetbrains.carets", "ditto.ide.jetbrains.intentions", "ditto.ide.jetbrains.folding", "ditto.ide.vscode.folding", "ditto.ide.slang.format", "ditto.ide.markdown.format", "ditto.ide.bench.histogram", "ditto.ide.bench.corpus", "ditto.ide.bench.giant", "ditto.ide.bench.only", "ditto.ide.bench.parts", "ditto.ide.record", "ditto.ide.conformance.only", "ditto.ide.unicode.write")) providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
}

// The native tests start a JVM inside themselves, as the native program does, with the JVM program's classes and the
// bridge's JVM end on its class path (KotlinAnalysesBridgeTest), and preferences of their own, as the JVM tests have.
val nativeTestJvm = kotlin.jvm().compilations.getByName("test").runtimeDependencyFiles!! +
    files(kotlin.jvm().compilations.getByName("main").output.allOutputs)
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
    dependsOn("jvmMainClasses")
    val part: FileCollection = nativeTestJvm
    inputs.files(part).withPropertyName("nativeTestJvm").withNormalizer(ClasspathNormalizer::class.java)
    val preferences = temporaryDir.resolve("preferences")
    // One entry a line: a Windows path has a colon of its own.
    doFirst {
        preferences.deleteRecursively()
        environment("DITTO_IDE_TEST_JVM_CLASS_PATH", part.files.joinToString("\n"))
    }
    environment("DITTO_IDE_TEST_PREFERENCES", preferences.absolutePath)
    environment("JAVA_HOME", project.extensions.getByType<JavaToolchainService>().launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }.get().metadata.installationPath.asFile.path)
}

// On the JUnit Platform, whose Jupiter engine runs a class marked to run concurrently on threads of its own beside the
// rest (src/jvmTest/resources/junit-platform.properties): the conformance corpora and the Gradle reads, which hold no
// window and share nothing with any other test, run beside the tests that draw, which the process otherwise ran on
// one thread at about one core (12-02: 178 s of processor time in 277 s).
tasks.named<Test>("jvmTest") {
    useJUnitPlatform()
    // UnicodeTablesTest reads Java's canonical combining classes, which java.base keeps to itself.
    jvmArgs("--add-exports=java.base/jdk.internal.icu.lang=ALL-UNNAMED")
}

/*
 * The timed tests: they measure, so they mean something only alone on the machine, never beside the other tests.
 * `jvmTest` leaves them out; `timingBudgets` runs them by themselves.
 */
val TIMED = listOf(
    // The median completion within half a second once warm.
    "ditto.ide.code.KotlinCompletionsTest.completionIsQuickOnceWarm",
    // The IDE's measured targets for Kotlin, warm, on a module of the IDE's own code (IdeBudgetTest).
    "ditto.ide.IdeBudgetTest",
    // How long ktlint takes on a file of the IDE's own code, warm.
    "ditto.ide.code.KotlinFormatTest.timesKtlintOnDittocodesOwnCode",
)
tasks.named<Test>("jvmTest") { filter { TIMED.forEach { excludeTestsMatching(it) } } }
val timingBudgets by tasks.registering(Test::class) {
    description = "Runs the timed tests alone: how long completion, analysis, Find Usages and formatting take, warm."
    group = "verification"
    val test = kotlin.jvm().compilations.getByName("test")
    testClassesDirs = test.output.classesDirs
    classpath = files(test.output.allOutputs, test.runtimeDependencyFiles)
    filter { TIMED.forEach { includeTestsMatching(it) } }
    useJUnitPlatform()
}

// compose-native publishes each native desktop's library alone: Compose's common metadata stays JetBrains', which has no
// Linux or Windows window. So the code shared by Linux and Windows on compose-native's window (composeNativeMain)
// compiles into each system's library, as compose-native's own shared code does, never as metadata of its own.
tasks.matching { it.name == "compileComposeNativeMainKotlinMetadata" }.configureEach { enabled = false }

// Natively the IDE reads its files (ditto/ide) from beside its executable (Bundled), as the program carries them: each
// native test executable gets them beside it too.
interface BesideOperations {
    @get:javax.inject.Inject val files: FileSystemOperations
}
val bundled = file("src/jvmMain/resources/ditto/ide")
kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
    binaries.withType<org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable>().configureEach {
        val executable = this
        linkTaskProvider.configure {
            val directory = executable.outputDirectory
            val files = bundled
            val operations = objects.newInstance<BesideOperations>()
            inputs.dir(files)
            doLast {
                operations.files.sync {
                    from(files)
                    into(directory.resolve("ditto/ide"))
                }
            }
        }
    }
}
