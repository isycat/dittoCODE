// Oniguruma 6.9.5, the version VS Code's TextMate grammars run on: on the JVM its WebAssembly build (vscode-oniguruma's
// onig.wasm, MIT) compiled to the JVM's classes by Chicory; on each native target its sources (BSD-2-Clause,
// src/nativeInterop/oniguruma) compiled by Kotlin/Native's clang and linked in.
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.konan.target.HostManager
import org.jetbrains.kotlin.konan.target.PlatformManager
import java.util.concurrent.Executors
import javax.inject.Inject

plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

/** Oniguruma's own files the library is made of: its core, Unicode and UTF-8 (the grammars' only encoding). */
val onigurumaSources = listOf(
    "regparse", "regcomp", "regexec", "regenc", "regerror", "regext", "regsyntax", "regtrav", "regversion", "st",
    "unicode", "unicode_unfold_key", "unicode_fold1_key", "unicode_fold2_key", "unicode_fold3_key", "ascii", "utf8", "onig_init",
)
val onigurumaDir = layout.projectDirectory.dir("src/nativeInterop/oniguruma")

/** Kotlin/Native's distribution (its run_konan runs its clang and llvm-ar for each target), as the Kotlin Gradle plugin provisions it. */
val konanDistribution: Provider<String> = providers.provider {
    val host = when {
        HostManager.hostIsMingw -> "windows-x86_64"
        HostManager.hostIsMac -> "macos-aarch64"
        else -> "linux-x86_64"
    }
    providers.gradleProperty("kotlin.native.home").orNull
        ?: "${providers.environmentVariable("KONAN_DATA_DIR").orNull ?: "${System.getProperty("user.home")}/.konan"}/kotlin-native-prebuilt-$host-${libs.versions.kotlin.get()}"
}

kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }
    listOf(linuxX64(), mingwX64(), macosArm64()).forEach { target -> oniguruma(target) }

    // The browser has no Oniguruma: its tests run on the desktop's targets.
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
        jvmMain.dependencies { implementation(libs.chicory.runtime) }
        getByName("desktopTest").dependencies { implementation(kotlin("test")) }
    }
}

/*
 * onig.wasm compiled to the JVM's classes by Chicory's compiler as dittoCODE is built (ditto.ide.textmate.OnigurumaMachine),
 * in this module's jar: compiled as the IDE started, it cost a second of processor time and its compilers' C2 work beside
 * the window opening, and 200 classes the class cache could not hold. The compiler runs from WasmClasses (src/wasm, Java:
 * a build step's, outside the module's Kotlin).
 */
val wasmCompiler: Configuration by configurations.creating
dependencies { wasmCompiler(libs.chicory.compiler) }
val wasmClassesCompile by tasks.registering(JavaCompile::class) {
    source(layout.projectDirectory.dir("src/wasm/java"))
    classpath = wasmCompiler
    destinationDirectory.set(layout.buildDirectory.dir("wasm-classes"))
    javaCompiler.set(javaToolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(21)) })
}
val onigurumaMachine by tasks.registering(CompileOnigurumaMachine::class) {
    description = "Compiles Oniguruma's WebAssembly to the JVM's classes."
    wasmModule.set(layout.projectDirectory.file("src/jvmMain/resources/ditto/ide/textmate/onig.wasm"))
    targetClassName.set("ditto.ide.textmate.OnigurumaMachine")
    compilerClasspath.from(wasmClassesCompile, wasmCompiler)
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    outputDir.set(layout.buildDirectory.dir("oniguruma-machine"))
}
kotlin.jvm().compilations.getByName("main").compileDependencyFiles += files(onigurumaMachine)
tasks.named<Jar>("jvmJar") { from(onigurumaMachine) }
tasks.named<Test>("jvmTest") { classpath += files(onigurumaMachine) }

/** [target] links Oniguruma, compiled for it by Kotlin/Native's clang into a static library its interop names. */
fun oniguruma(target: KotlinNativeTarget) {
    val konanTarget = target.konanTarget.name
    val out = layout.buildDirectory.dir("oniguruma/$konanTarget")
    val compile = tasks.register<CompileOniguruma>("compileOniguruma${target.name.replaceFirstChar(Char::uppercase)}") {
        description = "Compiles Oniguruma for $konanTarget."
        this.konanTarget.set(konanTarget)
        kotlinVersion.set(libs.versions.kotlin)
        konanHome.set(konanDistribution)
        // Only where the host builds the target at all (no Apple target off macOS), as the plugin's own tasks.
        val buildable = HostManager().isEnabled(target.konanTarget)
        onlyIf { buildable }
        sourceDir.set(onigurumaDir)
        sources.set(onigurumaSources)
        outputDir.set(out)
        // Kotlin/Native (its clang among it) provisioned first, as the plugin does for its own native tasks.
        dependsOn("downloadKotlinNativeDistribution")
    }
    target.compilations.getByName("main").cinterops.create("oniguruma") {
        definitionFile.set(project.file("src/nativeInterop/cinterop/oniguruma.def"))
        includeDirs(onigurumaDir)
        extraOpts("-libraryPath", out.get().asFile.path)
        tasks.named(interopProcessingTaskName) {
            dependsOn(compile)
            inputs.files(compile).withPropertyName("onigurumaStaticLibrary").withPathSensitivity(PathSensitivity.NAME_ONLY)
        }
    }
    // The interop is each target's own (a target's cinterop runs only on a system that can build it, so no shared
    // nativeMain one): the native side that calls it is compiled into each target, not into nativeMain.
    kotlin.sourceSets.getByName("${target.name}Main").kotlin.srcDir("src/onigurumaNative/kotlin")
}

/** Compiles Oniguruma's WebAssembly module to JVM classes with Chicory, cacheable across machines and worktrees. */
@CacheableTask
abstract class CompileOnigurumaMachine @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val wasmModule: RegularFileProperty
    @get:Input abstract val targetClassName: Property<String>
    @get:Classpath abstract val compilerClasspath: ConfigurableFileCollection
    @get:Nested abstract val javaLauncher: Property<JavaLauncher>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun compile() {
        val out = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        exec.javaexec {
            executable = javaLauncher.get().executablePath.asFile.absolutePath
            classpath = compilerClasspath
            mainClass.set("ditto.ide.textmate.WasmClasses")
            args(wasmModule.get().asFile.absolutePath, targetClassName.get(), out.absolutePath)
        }
    }
}

/** Compiles Oniguruma's [sources] for [konanTarget] with Kotlin/Native's clang, into [outputDir]'s libonig.a. */
@CacheableTask
abstract class CompileOniguruma @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val konanTarget: Property<String>
    @get:Input abstract val kotlinVersion: Property<String>
    @get:Internal abstract val konanHome: Property<String>
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sourceDir: DirectoryProperty
    @get:Input abstract val sources: ListProperty<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun compile() {
        val dir = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val names = sources.get()
        // The target's toolchain (a cross target's sysroot) fetched as Kotlin/Native fetches it for its own compiles.
        val platform = PlatformManager(konanHome.get()).let { it.platform(it.targetByName(konanTarget.get())) }
        platform.downloadDependencies()
        val tool = konanHome.get() + "/bin/run_konan" + if (HostManager.hostIsMingw) ".bat" else ""
        val srcDir = sourceDir.get()
        val workers = minOf(names.size, Runtime.getRuntime().availableProcessors().coerceIn(1, 8))
        val buckets = List(workers) { ArrayList<String>() }
        val weights = LongArray(workers)
        for (name in names.sortedByDescending { srcDir.file("$it.c").asFile.length() }) {
            val slot = weights.indices.minBy { weights[it] }
            buckets[slot] += name
            weights[slot] += srcDir.file("$name.c").asFile.length()
        }
        val active = buckets.filter { it.isNotEmpty() }
        val pool = Executors.newFixedThreadPool(active.size)
        try {
            val runs = active.map { bucket ->
                pool.submit<String?> {
                    val command = listOf(tool, "clang", "clang", konanTarget.get(), "-O2", "-fPIC", "-I", srcDir.asFile.path, "-c") +
                        bucket.map { srcDir.file("$it.c").asFile.path }
                    val process = ProcessBuilder(command).directory(dir).redirectErrorStream(true).start()
                    val output = process.inputStream.bufferedReader().readText()
                    val code = process.waitFor()
                    if (code != 0) "clang failed ($code) for ${bucket.joinToString()}:\n$output" else null
                }
            }
            val failures = runs.mapNotNull { it.get() }
            if (failures.isNotEmpty()) error(failures.joinToString("\n"))
        } finally {
            pool.shutdownNow()
        }
        exec.exec {
            workingDir = dir
            commandLine(listOf(tool, "llvm", "llvm-ar", "rcsD", "libonig.a") + names.map { "$it.o" })
        }
        for (name in names) dir.resolve("$name.o").delete()
    }
}
