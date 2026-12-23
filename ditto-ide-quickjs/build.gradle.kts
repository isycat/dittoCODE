// QuickJS 0.18.0 (quickjs-ng, MIT, src/nativeInterop/quickjs): the small JavaScript engine dittoCODE runs Mermaid in. On each
// native target its sources are compiled by Kotlin/Native's clang and linked in; on the JVM the same sources are part of
// the native IDE library (ditto-ide-native, whose build.rs compiles them).
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.konan.target.HostManager
import org.jetbrains.kotlin.konan.target.PlatformManager
import javax.inject.Inject

plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

/** QuickJS's own files the library is made of, and dittoCODE's few calls over it. */
val quickjsSources = listOf("quickjs", "libregexp", "libunicode", "dtoa", "ditto_script")
val quickjsDir = layout.projectDirectory.dir("src/nativeInterop/quickjs")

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
    listOf(linuxX64(), mingwX64(), macosArm64()).forEach { target -> quickjs(target) }

    // The browser has no engine of the module's own: its tests run on the desktop's targets.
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
        jvmMain.dependencies {
            implementation(project(":ditto-ide-native"))
            implementation(libs.toolkit.libraries)
        }
        getByName("desktopTest").dependencies { implementation(kotlin("test")) }
    }
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }

/** [target] links QuickJS, compiled for it by Kotlin/Native's clang into a static library its interop names. */
fun quickjs(target: KotlinNativeTarget) {
    val konanTarget = target.konanTarget.name
    val out = layout.buildDirectory.dir("quickjs/$konanTarget")
    val compile = tasks.register<CompileQuickJs>("compileQuickJs${target.name.replaceFirstChar(Char::uppercase)}") {
        description = "Compiles QuickJS for $konanTarget."
        this.konanTarget.set(konanTarget)
        konanHome.set(konanDistribution)
        // Only where the host builds the target at all (no Apple target off macOS), as the plugin's own tasks.
        val buildable = HostManager().isEnabled(target.konanTarget)
        onlyIf { buildable }
        sourceDir.set(quickjsDir)
        sources.set(quickjsSources)
        outputDir.set(out)
        // Kotlin/Native (its clang among it) provisioned first, as the plugin does for its own native tasks.
        dependsOn("downloadKotlinNativeDistribution")
    }
    target.compilations.getByName("main").cinterops.create("quickjs") {
        definitionFile.set(project.file("src/nativeInterop/cinterop/quickjs.def"))
        includeDirs(quickjsDir)
        extraOpts("-libraryPath", out.get().asFile.path)
        tasks.named(interopProcessingTaskName) { dependsOn(compile) }
    }
    // The interop is each target's own, as Oniguruma's is (ditto-ide-oniguruma): the native side that calls it is compiled
    // into each target, not into nativeMain.
    kotlin.sourceSets.getByName("${target.name}Main").kotlin.srcDir("src/scriptNative/kotlin")
}

/** Compiles QuickJS's [sources] for [konanTarget] with Kotlin/Native's clang, into [outputDir]'s libquickjs.a. */
abstract class CompileQuickJs @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val konanTarget: Property<String>
    @get:Input abstract val konanHome: Property<String>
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
        exec.exec {
            workingDir = dir
            commandLine(listOf(tool, "clang", "clang", konanTarget.get(), "-O2", "-fPIC", "-D_GNU_SOURCE", "-DWIN32_LEAN_AND_MEAN", "-w", "-I", sourceDir.get().asFile.path, "-c") + names.map { sourceDir.get().file("$it.c").asFile.path })
        }
        exec.exec {
            workingDir = dir
            commandLine(listOf(tool, "llvm", "llvm-ar", "rcs", "libquickjs.a") + names.map { "$it.o" })
        }
    }
}
