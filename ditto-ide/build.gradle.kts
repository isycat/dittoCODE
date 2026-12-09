
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    // The off-screen scene code views are tested in, which the editor's IDE module tests with too.
    `java-test-fixtures`
}

kotlin {
    jvmToolchain(21)
}

/*
 * Oniguruma's onig.wasm compiled to the JVM's classes by Chicory's compiler as the IDE is built
 * (ditto.ide.textmate.OnigurumaMachine), in the IDE's jar: compiled as the IDE started, it cost a second of processor
 * time and its compilers' C2 work beside the window opening, and 200 classes the class cache could not hold.
 */
val wasm: SourceSet by sourceSets.creating
dependencies { "wasmImplementation"(libs.chicory.compiler) }
val onigurumaMachine by tasks.registering(JavaExec::class) {
    description = "Compiles Oniguruma's WebAssembly to the JVM's classes."
    val module = layout.projectDirectory.file("src/main/resources/ditto/ide/textmate/onig.wasm")
    val out = layout.buildDirectory.dir("oniguruma-machine")
    inputs.file(module).withPropertyName("module")
    inputs.files(wasm.runtimeClasspath).withPropertyName("compiler").withNormalizer(ClasspathNormalizer::class.java)
    outputs.dir(out)
    classpath = wasm.runtimeClasspath
    mainClass.set("ditto.ide.textmate.WasmClasses")
    doFirst { out.get().asFile.deleteRecursively() }
    argumentProviders += CommandLineArgumentProvider { listOf(module.asFile.absolutePath, "ditto.ide.textmate.OnigurumaMachine", out.get().asFile.absolutePath) }
}
sourceSets.main { output.dir(mapOf("builtBy" to onigurumaMachine), onigurumaMachine.map { it.outputs.files.singleFile }) }

// The editor's IDE module: code edited in the editor, shaders in Slang first. It knows the editor only through its
// extension API (docs/editor.md, Modules), and the editor knows it not at all; the editor ships it as a bundled module.
// The code editors: what the IDE as an editor module (ditto-ide-module) and dittoCODE (ditto-ide-app) are built on.
dependencies {
    // The services a host in another runtime calls (KotlinChecks), implemented here (JvmKotlinChecks).
    implementation(project(":ditto-ide-services"))
    api(libs.toolkit.ui)
    api(libs.toolkit.files)
    // The keys and keymap every program on the host shares: the code editors' keys are declared and run through them.
    api(libs.toolkit.app.shell)
    implementation(libs.compose.foundation)
    implementation(libs.kotlinx.coroutines.swing)
    // VS Code's grammars and themes, read as VS Code reads them: JSON, and Oniguruma's regular expressions (joni, MIT).
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.joni)
    // Oniguruma itself, as VS Code runs it (vscode-oniguruma's onig.wasm, MIT), for the expressions joni cannot read:
    // run in the JVM by Chicory (Apache 2.0), its bytecode compiled as the IDE is built (onigurumaMachine, below).
    implementation(libs.chicory.runtime)
    compileOnly(files(onigurumaMachine))
    implementation(libs.commonmark)
    implementation(libs.commonmark.gfm.tables)
    implementation(libs.commonmark.gfm.strikethrough)
    implementation(libs.commonmark.task.list.items)
    implementation(libs.commonmark.autolink)
    implementation(libs.commonmark.footnotes)
    // Markdown parsed as IntelliJ IDEA parses it (intellij-markdown, Apache 2.0), for its colours under JetBrains schemes.
    implementation(libs.intellij.markdown)
    // Kotlin resolved by the Kotlin compiler's K2 frontend, for IntelliJ's semantic colours (the editor ships it already).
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
    testFixturesImplementation(libs.compose.foundation)
    testFixturesImplementation(libs.kotlinx.coroutines.swing)
    testFixturesImplementation(kotlin("test"))
    testImplementation(kotlin("test"))
    testImplementation(libs.compose.ui.test)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly(libs.skiko.windows)
    testRuntimeOnly(libs.skiko.linux)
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
    val classpath = sourceSets.main.get().runtimeClasspath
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
    publications.named<MavenPublication>("maven") { artifact(jdkParameterNamesJar) { classifier = "jdk-parameter-names" } }
}

/** The pinned Slang compiler, which shaders are checked with; the IDE's tests read none of the engine's shader modules. */
val slangProperties = ditto.code.gradle.SlangCompilerProperties(gradle.gradleUserHomeDir)

// The Kotlin standard library's sources, which the IDE goes to and inlines library declarations from: fetched into
// Gradle's cache, where the IDE finds a library's sources beside its jar, as IntelliJ attaches them (JarSources).
val stdlibSources: Configuration by configurations.creating { isTransitive = false }
dependencies { stdlibSources("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}:sources") }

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
    for (name in listOf("ditto.ide.bench", "ditto.ide.bench.old", "ditto.ide.bench.out", "ditto.ide.vscode", "ditto.ide.jetbrains", "ditto.ide.jetbrains.report", "ditto.ide.jetbrains.all", "ditto.ide.jetbrains.islands", "ditto.ide.jetbrains.classpath", "ditto.ide.jetbrains.context", "ditto.ide.jetbrains.carets", "ditto.ide.jetbrains.intentions", "ditto.ide.jetbrains.folding", "ditto.ide.vscode.folding", "ditto.ide.slang.format", "ditto.ide.markdown.format", "ditto.ide.bench.histogram", "ditto.ide.bench.corpus", "ditto.ide.bench.giant", "ditto.ide.bench.only", "ditto.ide.bench.parts", "ditto.ide.record", "ditto.ide.conformance.only")) providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
}

// On the JUnit Platform, whose Jupiter engine runs a class marked to run concurrently on threads of its own beside the
// rest (src/test/resources/junit-platform.properties): the conformance corpora and the Gradle reads, which hold no
// window and share nothing with any other test, run beside the tests that draw, which the process otherwise ran on
// one thread at about one core (12-02: 178 s of processor time in 277 s).
tasks.test { useJUnitPlatform() }

/*
 * The timed tests: they measure, so they mean something only alone on the machine, never beside the other tests.
 * `test` leaves them out; `timingBudgets` runs them by themselves.
 */
val TIMED = listOf(
    // The median completion within half a second once warm.
    "ditto.ide.code.KotlinCompletionsTest.completionIsQuickOnceWarm",
    // The IDE's measured targets for Kotlin, warm, on a module of the IDE's own code (IdeBudgetTest).
    "ditto.ide.IdeBudgetTest",
    // How long ktlint takes on a file of the IDE's own code, warm.
    "ditto.ide.code.KotlinFormatTest.timesKtlintOnDittocodesOwnCode",
)
tasks.named<Test>("test") { filter { TIMED.forEach { excludeTestsMatching(it) } } }
val timingBudgets by tasks.registering(Test::class) {
    description = "Runs the timed tests alone: how long completion, analysis, Find Usages and formatting take, warm."
    group = "verification"
    val test = sourceSets.test.get()
    testClassesDirs = test.output.classesDirs
    classpath = test.runtimeClasspath
    filter { TIMED.forEach { includeTestsMatching(it) } }
    useJUnitPlatform()
}
