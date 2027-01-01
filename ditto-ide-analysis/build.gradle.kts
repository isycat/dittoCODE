plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

// The Kotlin analysis, the Gradle model and ktlint (jvmMain), and what the editor asks them and is answered (commonMain).
// It knows nothing of the editor and depends on no interface: compiled natively (ditto-ide-kotlin-native) it takes up to 40
// minutes, so it is a module of its own, which a change to the editor leaves as it was (CODE-95). What only the editor
// needs belongs in ditto-ide.
kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }
    linuxX64()
    mingwX64()
    macosArm64()

    sourceSets {
        commonMain.dependencies {
            api(libs.toolkit.files)
            // The analyses' calls as messages.
            api(libs.editor.module.api)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.atomicfu)
        }
        jvmMain.dependencies {
            // The services a host in another runtime calls (KotlinChecks), implemented here (JvmKotlinChecks).
            implementation(project(":ditto-ide-services"))
            // The person's environment, as a terminal has it, which Gradle runs in.
            implementation(libs.toolkit.shell)
            // What the Java analysis is told of a build is JSON (JavaContexts).
            implementation(libs.kotlinx.serialization.json)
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
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            // Compose's own jars, which the code the tests analyse is compiled against.
            implementation(libs.compose.foundation)
        }
    }
}

// The Kotlin standard library's sources, which the IDE goes to and inlines library declarations from: fetched into
// Gradle's cache, where the IDE finds a library's sources beside its jar, as IntelliJ attaches them (JarSources).
val stdlibSources: Configuration by configurations.creating { isTransitive = false }
dependencies { stdlibSources("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}:sources") }

/** Compose's compiler plugin as a build of this repository's Kotlin has it, which is not the analysis' version: what CompilerPluginsTest gives the analysis. */
val composePluginOfBuild by configurations.creating { isTransitive = false }
dependencies { composePluginOfBuild(libs.kotlin.compose.compiler.built) }

/** Kotlin/Wasm's standard library, which Kotlin in a page is analysed over: for the tests of code that has no Java. */
val wasmStdlib by configurations.creating { isTransitive = false }
dependencies { wasmStdlib("org.jetbrains.kotlin:kotlin-stdlib-wasm-js:${libs.versions.embedded.kotlin.get()}@klib") }

tasks.withType<Test>().configureEach {
    // src/jvmTest/resources/junit-platform.properties: a class marked to run concurrently runs on a thread beside the rest.
    useJUnitPlatform()
    // Resolved before the tests run, so they find the sources in the cache rather than download them.
    inputs.files(stdlibSources).withPropertyName("stdlibSources").withNormalizer(ClasspathNormalizer::class.java)
    inputs.files(composePluginOfBuild).withPropertyName("composePlugin").withNormalizer(ClasspathNormalizer::class.java)
    val plugin = composePluginOfBuild.elements
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dditto.ide.composePlugin=${plugin.get().single().asFile.absolutePath}") }
    inputs.files(wasmStdlib).withPropertyName("wasmStdlib").withNormalizer(ClasspathNormalizer::class.java)
    val stdlib = wasmStdlib.elements
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dditto.ide.wasmStdlib=${stdlib.get().single().asFile.absolutePath}") }
    // The Kotlin files the editor's conformance tests read too, and the sources around them.
    inputs.files(rootProject.fileTree("ditto-ide/src/jvmTest/resources/conformance") { include("*.kt", "*.zip") })
        .withPropertyName("corpus").withPathSensitivity(PathSensitivity.RELATIVE)
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices nor
    // changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    // Builds a test opens are never read from Gradle: a test that reads one says so (GradleBuilds.reads).
    systemProperty("ditto.ide.gradle.read", "false")
    // A flight recording of the tests, for finding where measures spend their time (-Pditto.ide.jfr=<file>).
    providers.gradleProperty("ditto.ide.jfr").orNull?.let { jvmArgs("-XX:StartFlightRecording=filename=$it,settings=profile") }
    // The measures, run when asked (-Pditto.ide.bench=true), and the dumps of IntelliJ's to compare with.
    for (name in listOf("ditto.ide.bench", "ditto.ide.jetbrains.carets", "ditto.ide.jetbrains.intentions", "ditto.ide.bench.histogram", "ditto.ide.bench.corpus", "ditto.ide.record", "ditto.ide.conformance.only")) providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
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

// The tests that start Gradle: they run in a process of their own, beside the others. In one with all of them they came
// last, and a slow Mac's run was stopped at its limit.
val GRADLE = listOf("ditto.ide.gradle.GradleBuildsTest", "ditto.ide.gradle.GradleDaemonsTest")

tasks.named<Test>("jvmTest") { filter { (TIMED + GRADLE).forEach { excludeTestsMatching(it) } } }
fun TaskContainer.ofTheJvmTests(name: String, about: String, tests: List<String>) = register<Test>(name) {
    description = about
    group = "verification"
    val test = kotlin.jvm().compilations.getByName("test")
    testClassesDirs = test.output.classesDirs
    classpath = files(test.output.allOutputs, test.runtimeDependencyFiles)
    filter { tests.forEach { includeTestsMatching(it) } }
}
val jvmGradleTest = tasks.ofTheJvmTests("jvmGradleTest", "Runs the JVM tests that start Gradle.", GRADLE)
tasks.named("check") { dependsOn(jvmGradleTest) }
tasks.ofTheJvmTests("timingBudgets", "Runs the timed tests alone: how long completion, analysis, Find Usages and formatting take, warm.", TIMED)
