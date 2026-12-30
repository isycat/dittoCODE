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
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }
    linuxX64()
    mingwX64()
    macosArm64()

    // Linux and Windows draw through compose-native, on the host's native frame (composeNativeMain); macOS through
    // Compose's own macOS build.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("desktop") {
                withJvm()
                group("native") {
                    group("composeNative") {
                        withLinuxX64()
                        withMingwX64()
                    }
                    withMacosArm64()
                }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.toolkit.files)
            // The keys and keymap every program on the host shares: the code editors' keys are declared and run through them.
            api(libs.toolkit.app.shell)
            // The widgets and theme the code views draw with, and with them the ditto design standard's parts
            // (com.isycat.compose:compose-lib-ditto), which what stands inside a document is made of (DittoParts).
            // Compose comes with them too: isycat's build of it on Linux and Windows natively, JetBrains' everywhere else.
            api(libs.toolkit.widgets)
            // Named for the parts' fixes since the host's own version.
            api(libs.compose.lib.ditto)
            // The TextMate engine (ditto-ide-textmate), with Oniguruma for the expressions joni cannot read.
            api(project(":ditto-ide-textmate"))
            // VS Code's grammars and themes, read as VS Code reads them (JSON among them).
            implementation(libs.kotlinx.serialization.json)
            // Rust read as rust-analyzer reads it (its parser and folding, MIT or Apache 2.0) and TOML formatted by Taplo (MIT).
            implementation(project(":ditto-ide-native"))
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
        getByName("desktopMain").dependencies {
            // The system's file dialogs, on desktop targets (a theme imported from a file).
            implementation(libs.toolkit.dialogs)
            // The breadcrumbs a crash report shows (OpenTrail).
            implementation(libs.toolkit.crash)
        }
        nativeMain.dependencies {
            // Kotlin's analysis in the JVM the program starts inside itself (KotlinAnalyses), which it may give (configureEditorRuntime).
            api(libs.editor.module.bridge)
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
            // Kotlin's own compiler plugins that code is resolved or checked with, at the analysis' version, in place of a
            // build's own, which fits its compiler (ditto.ide.code.kotlin.CompilerPlugins). Any other is loaded as built.
            implementation(libs.kotlin.serialization.compiler)
            implementation(libs.kotlin.compose.compiler)
            implementation(libs.kotlin.allopen.compiler)
            implementation(libs.kotlin.noarg.compiler)
            implementation(libs.kotlin.lombok.compiler)
            implementation(libs.kotlin.parcelize.compiler)
            // Kotlin formatted by ktlint (MIT), the Kotlin standard formatter: Reformat Code, and on save where chosen.
            implementation(libs.ktlint.rule.engine)
            implementation(libs.ktlint.ruleset.standard)
            runtimeOnly(libs.slf4j.nop)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            // Language modules for the editor's tests of spelling, typing, folding and colours.
            implementation(project(":ditto-ide-kotlin"))
            implementation(project(":ditto-ide-rust"))
            implementation(project(":ditto-ide-json"))
            implementation(project(":ditto-ide-yaml"))
            implementation(project(":ditto-ide-toml"))
            implementation(project(":ditto-ide-csv"))
            implementation(project(":ditto-ide-markdown"))
            implementation(project(":ditto-ide-slang"))
        }
        jvmTest.dependencies {
            // The off-screen scene code views are tested in, which the IDE module and the program test with too.
            implementation(project(":ditto-ide-testing"))
            // The bridge's JVM end, which the native tests' JVM runs Kotlin's analysis behind.
            implementation(libs.editor.module.bridge)
            implementation(libs.compose.ui.test)
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
            runtimeOnly(libs.skiko.macos.x64)
            runtimeOnly(libs.skiko.macos.arm64)
        }
    }
}

// Skia's wasm runtime beside the browser tests' bundle, which Compose's code imports there.
ditto.gradle.WasmSkiko.add(project, libs.versions.skiko.get())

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
val rustAnalyzerProgram = if (ditto.gradle.Packaging.TARGET_OS.startsWith("Windows")) "rust-analyzer.exe" else "rust-analyzer"

val rustAnalyzer by tasks.registering {
    description = "Fetches the rust-analyzer release dittoCODE ships, for this platform, into build/rust-analyzer."
    val os = ditto.gradle.Packaging.TARGET_OS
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

/** Compose's compiler plugin as a build of this repository's Kotlin has it, which is not the analysis' version: what CompilerPluginsTest gives the analysis. */
val composePluginOfBuild by configurations.creating { isTransitive = false }
dependencies { composePluginOfBuild(libs.kotlin.compose.compiler.built) }

/** Kotlin/Wasm's standard library, which Kotlin in a page is analysed over: for the tests of code that has no Java. */
val wasmStdlib by configurations.creating { isTransitive = false }
dependencies { wasmStdlib("org.jetbrains.kotlin:kotlin-stdlib-wasm-js:${libs.versions.embedded.kotlin.get()}@klib") }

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
    if (name == "jvmTest") {
        inputs.files(composePluginOfBuild).withNormalizer(ClasspathNormalizer::class.java)
        val plugin = composePluginOfBuild.elements
        jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dditto.ide.composePlugin=${plugin.get().single().asFile.absolutePath}") }
        inputs.files(wasmStdlib).withNormalizer(ClasspathNormalizer::class.java)
        val stdlib = wasmStdlib.elements
        jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dditto.ide.wasmStdlib=${stdlib.get().single().asFile.absolutePath}") }
    }
    // As the editor runs: AWT without Java2D's Direct3D pipeline.
    systemProperty("sun.java2d.d3d", "false")
    // Where tests write what they drew, to look at: none unless asked (-Pditto.ide.captures=<directory>).
    providers.gradleProperty("ditto.ide.captures").orNull?.let { systemProperty("ditto.ide.captures", it) }
    // A flight recording of the tests, for finding where measures spend their time (-Pditto.ide.jfr=<file>).
    providers.gradleProperty("ditto.ide.jfr").orNull?.let { jvmArgs("-XX:StartFlightRecording=filename=$it,settings=profile") }
    // The editing measures, run when asked (-Pditto.ide.bench=true), with the editor as it was (bench.old) and where to write them.
    for (name in listOf("ditto.ide.bench", "ditto.ide.bench.old", "ditto.ide.bench.out", "ditto.ide.vscode", "ditto.ide.jetbrains", "ditto.ide.jetbrains.report", "ditto.ide.jetbrains.all", "ditto.ide.jetbrains.islands", "ditto.ide.jetbrains.classpath", "ditto.ide.jetbrains.context", "ditto.ide.jetbrains.carets", "ditto.ide.jetbrains.intentions", "ditto.ide.jetbrains.folding", "ditto.ide.vscode.folding", "ditto.ide.markdown.format", "ditto.ide.bench.histogram", "ditto.ide.bench.corpus", "ditto.ide.bench.giant", "ditto.ide.bench.only", "ditto.ide.bench.parts", "ditto.ide.record", "ditto.ide.conformance.only", "ditto.ide.unicode.write")) providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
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
    // The analysis compiled natively (ditto-ide-kotlin-native), where a build has made it.
    providers.gradleProperty("ditto.ide.library").orNull?.let(rootProject::file)?.let { inputs.file(it); environment("DITTO_IDE_TEST_LIBRARY", it.absolutePath) }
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
    // The IDE's measured targets for Kotlin, warm, on a module of placeholder words (IdeBudgetTest).
    "ditto.ide.IdeBudgetTest",
    // How long ktlint takes on a file of the IDE's own code, warm.
    "ditto.ide.code.KotlinFormatTest.timesKtlintOnDittocodesOwnCode",
)

/*
 * The tests that start Gradle, and those that start rust-analyzer or Cargo: about half of the time the tests take. Each
 * kind runs in a process of its own, beside the others. In one with all of them they came last, nothing beside the Gradle
 * ones, and a slow Mac's run was stopped at its limit.
 */
val TOOLS = mapOf(
    "jvmGradleTest" to listOf(
        "ditto.ide.gradle.GradleBuildsTest",
        "ditto.ide.gradle.GradleDaemonsTest",
    ),
    "jvmRustTest" to listOf(
        "ditto.ide.RustDocumentTest",
        "ditto.ide.RustColoursTest",
        "ditto.ide.GoToSymbolTest",
        "ditto.ide.code.rust.BuildCauseTest",
        "ditto.ide.code.rust.CompilerCheckedTest",
        "ditto.ide.code.rust.CompilerTruthTest",
        "ditto.ide.code.rust.ErrorsAsYouTypeTest",
        "ditto.ide.code.rust.RustAnalyzerTest",
        "ditto.ide.code.rust.RustResolutionCheckTest",
    ),
)
tasks.named<Test>("jvmTest") { filter { (TIMED + TOOLS.values.flatten()).forEach { excludeTestsMatching(it) } } }
for ((task, classes) in TOOLS) {
    val tests = tasks.register<Test>(task) {
        description = "Runs the JVM tests that start ${if (task == "jvmGradleTest") "Gradle" else "rust-analyzer or Cargo"}."
        group = "verification"
        val test = kotlin.jvm().compilations.getByName("test")
        testClassesDirs = test.output.classesDirs
        classpath = files(test.output.allOutputs, test.runtimeDependencyFiles)
        filter { classes.forEach { includeTestsMatching(it) } }
        useJUnitPlatform()
    }
    tasks.named("check") { dependsOn(tests) }
}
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

// The fonts the ditto parts write in, from their library's jar as the host brings it, where the JVM reads them:
// `ditto-fonts/` in this directory, which every native program and page carries beside itself, where the host reads them.
val partFontsJar: FileCollection = configurations["jvmRuntimeClasspath"].incoming.artifactView {
    componentFilter { it is org.gradle.api.artifacts.component.ModuleComponentIdentifier && it.module == "compose-lib-ditto-jvm" }
}.files
interface JarFiles {
    @get:javax.inject.Inject val archives: ArchiveOperations
}
val partFonts by tasks.registering(Sync::class) {
    description = "Unpacks the ditto parts' fonts, for the programs that read them as files."
    val archives = objects.newInstance<JarFiles>().archives
    from(partFontsJar.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) { include("ditto-fonts/**") }
    into(layout.buildDirectory.dir("part-fonts"))
}
// The browser's tests are served them too (karma.config.d).
tasks.withType<org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest>().configureEach { inputs.files(partFonts).withPropertyName("partFonts") }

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
            val files = files(bundled)
            val fonts = files(partFonts)
            val operations = objects.newInstance<BesideOperations>()
            inputs.files(files)
            inputs.files(fonts)
            doLast {
                operations.files.sync {
                    from(files)
                    into(directory.resolve("ditto/ide"))
                }
                operations.files.copy {
                    from(fonts)
                    into(directory)
                }
            }
        }
    }
}
