// Oniguruma 6.9.5 (the version VS Code's TextMate grammars run on, BSD-2-Clause, src/nativeInterop/oniguruma), built
// into each native target as dittoCODE is built: the TextMate grammars' expressions in a native dittoCODE. The JVM
// runs the same Oniguruma as WebAssembly (ditto-ide's textmate.Oniguruma).
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.konan.target.HostManager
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

/** Kotlin/Native's own tool runner (its clang and llvm-ar for each target), as the Kotlin Gradle plugin provisions it. */
val runKonan: Provider<String> = providers.provider {
    val host = when {
        HostManager.hostIsMingw -> "windows-x86_64"
        HostManager.hostIsMac -> "macos-aarch64"
        else -> "linux-x86_64"
    }
    val home = providers.gradleProperty("kotlin.native.home").orNull
        ?: "${System.getProperty("user.home")}/.konan/kotlin-native-prebuilt-$host-${libs.versions.kotlin.get()}"
    "$home/bin/run_konan" + if (HostManager.hostIsMingw) ".bat" else ""
}

kotlin {
    listOf(linuxX64(), mingwX64(), macosArm64()).forEach { target -> oniguruma(target) }
    sourceSets {
        nativeTest.dependencies { implementation(kotlin("test")) }
    }
}

/** [target] links Oniguruma, compiled for it by Kotlin/Native's clang into a static library its interop names. */
fun oniguruma(target: KotlinNativeTarget) {
    val konanTarget = target.konanTarget.name
    val out = layout.buildDirectory.dir("oniguruma/$konanTarget")
    val compile = tasks.register<CompileOniguruma>("compileOniguruma${target.name.replaceFirstChar(Char::uppercase)}") {
        description = "Compiles Oniguruma for $konanTarget."
        this.konanTarget.set(konanTarget)
        tool.set(runKonan)
        sourceDir.set(onigurumaDir)
        sources.set(onigurumaSources)
        outputDir.set(out)
    }
    target.compilations.getByName("main").cinterops.create("oniguruma") {
        definitionFile.set(project.file("src/nativeInterop/cinterop/oniguruma.def"))
        includeDirs(onigurumaDir)
        extraOpts("-libraryPath", out.get().asFile.path)
        tasks.named(interopProcessingTaskName) { dependsOn(compile) }
    }
}

/** Compiles Oniguruma's [sources] for [konanTarget] with Kotlin/Native's clang, into [outputDir]'s libonig.a. */
abstract class CompileOniguruma @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val konanTarget: Property<String>
    @get:Input abstract val tool: Property<String>
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sourceDir: DirectoryProperty
    @get:Input abstract val sources: ListProperty<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun compile() {
        val dir = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val names = sources.get()
        exec.exec {
            workingDir = dir
            commandLine(listOf(tool.get(), "clang", "clang", konanTarget.get(), "-O2", "-fPIC", "-I", sourceDir.get().asFile.path, "-c") + names.map { sourceDir.get().file("$it.c").asFile.path })
        }
        exec.exec {
            workingDir = dir
            commandLine(listOf(tool.get(), "llvm", "llvm-ar", "rcs", "libonig.a") + names.map { "$it.o" })
        }
    }
}
