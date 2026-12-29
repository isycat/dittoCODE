// dittoCODE's native IDE library: Rust read as rust-analyzer reads it, with its own parser and folding, and TOML formatted
// by Taplo (the crate in src/native), built with the Rust its rust-toolchain.toml pins. On the JVM a shared library in the
// jar, called through JNI, with QuickJS (ditto-ide-quickjs's C sources, compiled by the crate's build.rs) in it too; on each
// native target a static one, called through C and linked into the program; for a page a WebAssembly module beside it.
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.konan.target.GccConfigurables
import org.jetbrains.kotlin.konan.target.HostManager
import org.jetbrains.kotlin.konan.target.KonanTarget
import org.jetbrains.kotlin.konan.target.MingwConfigurables
import org.jetbrains.kotlin.konan.target.PlatformManager
import java.nio.file.Files
import javax.inject.Inject

plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

/** Cargo through rustup, which honours the crate's pinned toolchain, as the host's CargoLibrary finds it: `CARGO`, else rustup's own, else the path's. */
fun cargo(): String {
    val home = System.getenv("CARGO_HOME") ?: "${System.getProperty("user.home")}/.cargo"
    return System.getenv("CARGO") ?: File(home, "bin/cargo" + if (HostManager.hostIsMingw) ".exe" else "").takeIf { it.isFile }?.path ?: "cargo"
}

/**
 * Runs `cargo --version` once per build when a Rust task actually executes (never when all Rust tasks hit cache),
 * so parallel Cargo builds do not race to install the toolchain in `rust-toolchain.toml`.
 */
abstract class PinnedRust : BuildService<PinnedRust.Params> {
    interface Params : BuildServiceParameters {
        val cargo: Property<String>
        val crate: DirectoryProperty
    }

    private var installed = false

    @Synchronized
    fun ensure(exec: ExecOperations) {
        if (installed) return
        exec.exec {
            workingDir = parameters.crate.get().asFile
            environment.remove("RUSTUP_TOOLCHAIN")
            commandLine(parameters.cargo.get(), "--version")
        }
        installed = true
    }
}

val pinnedRustService = gradle.sharedServices.registerIfAbsent("dittoIdePinnedRust", PinnedRust::class) {
    parameters.cargo.set(cargo())
    parameters.crate.set(layout.projectDirectory.dir("src/native"))
}

/** Kotlin/Native's distribution, whose LLVM archives for Rust's MinGW target and links for Linux, as the Kotlin Gradle plugin provisions it. */
val konanDistribution: Provider<String> = providers.provider {
    val host = when {
        HostManager.hostIsMingw -> "windows-x86_64"
        HostManager.hostIsMac -> if (HostManager.host == KonanTarget.MACOS_ARM64) "macos-aarch64" else "macos-x86_64"
        else -> "linux-x86_64"
    }
    providers.gradleProperty("kotlin.native.home").orNull
        ?: "${providers.environmentVariable("KONAN_DATA_DIR").orNull ?: "${System.getProperty("user.home")}/.konan"}/kotlin-native-prebuilt-$host-${libs.versions.kotlin.get()}"
}

/** The crate, not what Cargo builds of it where it is run there by hand (target/); and QuickJS, which build.rs compiles into the JVM's library. */
val librarySources = files(fileTree("src/native") { exclude("target/**") }, rootProject.fileTree("ditto-ide-quickjs/src/nativeInterop/quickjs"))

/**
 * The crate for this machine's JVM. Its crates are compiled once for it and for the static library of the same system, which
 * goes first, as the native program's compiles wait for it.
 */
val nativeLibrary by tasks.registering(RustSharedLibrary::class) {
    description = "Builds dittoCODE's native IDE library (Rust, rust-analyzer's parser and folding; Taplo's TOML formatter) for this platform's JVM."
    from(HostManager.host)
    sources.from(librarySources)
    outputDir.set(layout.buildDirectory.dir("native"))
}
nativeLibrary.configure {
    // A package made for another system (-Dditto.package.os) carries none of this one's libraries (Packaging.otherPlatformNatives).
    val across = ditto.gradle.Packaging.TARGET_OS != System.getProperty("os.name")
    onlyIf("a package for another system carries no library of this one's") { !across }
}

/**
 * The libraries the jar carries: this machine's, or, where the build names a directory of them (`ditto.ide.natives`, as
 * the Publish workflow does with each system's built on that system), every one there, so the published jar loads on
 * Windows, Linux and macOS alike.
 */
val prebuilt = providers.gradleProperty("ditto.ide.natives").orNull

kotlin {
    jvmToolchain(21)
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }
    linked(linuxX64())
    linked(mingwX64())
    linked(macosArm64())

    // A page's library is a file its program gives it, which these tests have not: they run on the desktop's targets.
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
        jvmMain {
            resources.srcDir(if (prebuilt != null) files(prebuilt) else files(nativeLibrary))
            // Where the library loads from.
            dependencies { implementation(libs.toolkit.libraries) }
        }
        getByName("desktopTest").dependencies { implementation(kotlin("test")) }
        wasmJsTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// A module compiled against this one takes its classes, not its jar, which waits for the Rust library (the root build asks for them).
configurations.named("jvmApiElements") {
    outgoing.variants.create("classes") {
        attributes { attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES)) }
        artifact(kotlin.jvm().compilations["main"].compileTaskProvider.flatMap { (it as org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile).destinationDirectory }) {
            type = ArtifactTypeDefinition.JVM_CLASS_DIRECTORY
        }
    }
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
// Its browser tests are served the library (karma.config.d).
tasks.matching { it.name == "wasmJsBrowserTest" }.configureEach { inputs.files(pageLibrary).withPropertyName("library").withPathSensitivity(PathSensitivity.NAME_ONLY) }

/** The crate as the WebAssembly module a page's program ships beside it, build/page/ditto_ide.wasm (ParserLibrary.start). */
val pageLibrary by tasks.registering(RustPageLibrary::class) {
    description = "Builds dittoCODE's native IDE library as WebAssembly, for a page."
    crate.set(layout.projectDirectory.dir("src/native"))
    sources.from(fileTree("src/native") { exclude("target/**") })
    targetDirectory.set(layout.buildDirectory.dir("cargo/page"))
    cargo.set(cargo())
    pinnedRust.set(pinnedRustService)
    usesService(pinnedRustService)
    outputDir.set(layout.buildDirectory.dir("page"))
}

/** The crate of this task, built for [target] by the pinned Rust with Kotlin/Native's LLVM. */
fun RustLibrary.from(target: KonanTarget) {
    konanTarget.set(target.name)
    kotlinVersion.set(libs.versions.kotlin)
    konanHome.set(konanDistribution)
    crate.set(layout.projectDirectory.dir("src/native"))
    // Each target's build in a directory of its own, so two run beside each other.
    targetDirectory.set(layout.buildDirectory.dir("cargo/${target.name}"))
    cargo.set(cargo())
    pinnedRust.set(pinnedRustService)
    usesService(pinnedRustService)
    dependsOn("downloadKotlinNativeDistribution")
}

/** [target] links the crate, built into a static library its interop names. */
fun linked(target: KotlinNativeTarget) {
    val out = layout.buildDirectory.dir("static/${target.konanTarget.name}")
    val compile = tasks.register<RustStaticLibrary>("rustStaticLibrary${target.name.replaceFirstChar(Char::uppercase)}") {
        description = "Builds dittoCODE's native IDE library for Kotlin/Native's ${target.konanTarget.name}."
        from(target.konanTarget)
        // Only where the host builds the target at all (no Apple target off macOS), as the plugin's own tasks.
        val buildable = HostManager().isEnabled(target.konanTarget)
        onlyIf { buildable }
        sources.from(fileTree("src/native") { exclude("target/**") })
        outputDir.set(out)
    }
    if (target.konanTarget == HostManager.host) nativeLibrary.configure { mustRunAfter(compile) }
    target.compilations.getByName("main").cinterops.create("ditto_ide") {
        definitionFile.set(project.file("src/nativeInterop/cinterop/ditto_ide.def"))
        includeDirs(layout.projectDirectory.dir("src/native/src"))
        extraOpts("-libraryPath", out.get().asFile.path)
        tasks.named(interopProcessingTaskName) {
            dependsOn(compile)
            inputs.files(compile).withPropertyName("rustStaticLibrary").withPathSensitivity(PathSensitivity.NAME_ONLY)
        }
    }
    // The interop is each target's own, as QuickJS's is (ditto-ide-quickjs): the native side that calls it is compiled
    // into each target, not into nativeMain.
    kotlin.sourceSets.getByName("${target.name}Main").kotlin.srcDir("src/libraryNative/kotlin")
}

/**
 * Builds the crate for one of Kotlin/Native's targets into [outputDir]. Every kind of library of one target takes the same
 * flags and the same directory, so Cargo compiles the crates it is made of once.
 */
abstract class RustLibrary @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val konanTarget: Property<String>
    @get:Input abstract val kotlinVersion: Property<String>
    @get:Internal abstract val konanHome: Property<String>
    @get:Internal abstract val cargo: Property<String>
    @get:Internal abstract val pinnedRust: Property<PinnedRust>
    @get:Internal abstract val crate: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val targetDirectory: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    /** Builds the library [kind] says (Cargo's own arguments) and returns the directory it is in. */
    protected fun build(vararg kind: String): File {
        pinnedRust.get().ensure(exec)
        val target = when (konanTarget.get()) {
            KonanTarget.LINUX_X64.name -> "x86_64-unknown-linux-gnu"
            KonanTarget.MINGW_X64.name -> "x86_64-pc-windows-gnu"
            KonanTarget.MACOS_ARM64.name -> "aarch64-apple-darwin"
            // An Intel Mac's JVM library, which Publish makes there; the native program is not made for one.
            KonanTarget.MACOS_X64.name -> "x86_64-apple-darwin"
            else -> error("no Rust target for ${konanTarget.get()}")
        }
        val command = mutableListOf(cargo.get(), "rustc", "--release", "--locked", "--lib", "--target", target, "--target-dir", targetDirectory.get().asFile.path)
        val environment = HashMap<String, String>()
        // Linux' and Windows' are linked by Kotlin/Native's clang against the system libraries it brings along, as the program is:
        // a library asks for the glibc it was linked with, and made on Ubuntu 26.04 it loaded nowhere older (CODE-30).
        // A Mac's by its own linker, for which Kotlin/Native is not asked.
        if (!target.endsWith("-apple-darwin")) {
            val platform = PlatformManager(konanHome.get()).let { it.platform(it.targetByName(konanTarget.get())) }
            val tools = platform.configurables
            platform.downloadDependencies()
            val bin = "${tools.absoluteLlvmHome}/bin".replace('\\', '/')
            val exe = if (HostManager.hostIsMingw) ".exe" else ""
            val system = listOf("--target=${tools.targetTriple}", "--sysroot=${tools.absoluteTargetSysRoot.replace('\\', '/')}") +
                if (tools is GccConfigurables) listOf("--gcc-toolchain=${tools.absoluteGccToolchain}") else emptyList()
            // Without the time it was linked at, which made each Windows library another file, and all that is made of it anew.
            val flags = (system + if (tools is MingwConfigurables) listOf("-fuse-ld=$bin/ld.lld$exe", "-Wl,--no-insert-timestamp") else emptyList()).map { "-Clink-arg=$it" } +
                // The crates that call Windows make their import libraries with a dlltool, which Kotlin/Native's llvm-ar is by name.
                if (tools is MingwConfigurables) listOf("-Cdlltool=${dlltool(File("$bin/llvm-ar$exe")).invariantSeparatorsPath}") else emptyList()
            command += listOf("--config", "target.$target.linker='$bin/clang$exe'", "--config", "target.$target.rustflags=[${flags.joinToString { "'$it'" }}]")
            // What build.rs compiles QuickJS with.
            val variables = target.replace('-', '_')
            environment["CC_$variables"] = "$bin/clang$exe"
            environment["CFLAGS_$variables"] = system.joinToString(" ")
            environment["AR_$variables"] = "$bin/llvm-ar$exe"
        }
        exec.exec {
            workingDir = crate.get().asFile
            // The crate's rust-toolchain.toml says which Rust, not a toolchain the environment names.
            this.environment.remove("RUSTUP_TOOLCHAIN")
            environment(environment)
            commandLine(command + kind)
        }
        return targetDirectory.get().dir("$target/release").asFile
    }

    /** [archiver] by the name it is a dlltool under, in Cargo's directory: Cargo compiles all anew where a flag's path is another. */
    private fun dlltool(archiver: File): File {
        val tool = targetDirectory.get().file("llvm-dlltool" + if (HostManager.hostIsMingw) ".exe" else "").asFile
        tool.parentFile.mkdirs()
        // A link needs a right Windows gives few; the archiver is one file there.
        if (HostManager.hostIsMingw) archiver.copyTo(tool, overwrite = true)
        else { tool.delete(); Files.createSymbolicLink(tool.toPath(), archiver.toPath()) }
        return tool
    }
}

/** Builds the crate as a static library with C's calls, [outputDir]'s libditto_ide.a, which needs no linker of the target's: any system builds it for any. */
@CacheableTask
abstract class RustStaticLibrary @Inject constructor(exec: ExecOperations) : RustLibrary(exec) {
    @TaskAction
    fun build() {
        val built = build("--crate-type", "staticlib", "--no-default-features", "--features", "svg")
        val dir = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        built.resolve("libditto_ide.a").copyTo(dir.resolve("libditto_ide.a"))
    }
}

/** Builds the crate as a shared library with JNI's calls, where the JVM's jar carries it: [outputDir]'s ditto/ide/native. */
@CacheableTask
abstract class RustSharedLibrary @Inject constructor(exec: ExecOperations) : RustLibrary(exec) {
    @TaskAction
    fun build() {
        val built = build("--crate-type", "cdylib")
        val (platform, file, library) = when (konanTarget.get()) {
            KonanTarget.LINUX_X64.name -> Triple("linux-x86_64", "libditto_ide.so", "libditto-ide.so")
            KonanTarget.MINGW_X64.name -> Triple("windows-x86_64", "ditto_ide.dll", "ditto-ide.dll")
            KonanTarget.MACOS_ARM64.name -> Triple("macos-aarch64", "libditto_ide.dylib", "libditto-ide.dylib")
            KonanTarget.MACOS_X64.name -> Triple("macos-x86_64", "libditto_ide.dylib", "libditto-ide.dylib")
            else -> error("no JVM library for ${konanTarget.get()}")
        }
        val dir = outputDir.get().asFile.resolve("ditto/ide/native/$platform").apply { deleteRecursively(); mkdirs() }
        built.resolve(file).copyTo(dir.resolve(library))
    }
}

/** Builds the crate as a WebAssembly module with C's calls, [outputDir]'s ditto_ide.wasm, which Rust's own linker links on any system. */
@CacheableTask
abstract class RustPageLibrary @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Internal abstract val cargo: Property<String>
    @get:Internal abstract val pinnedRust: Property<PinnedRust>
    @get:Internal abstract val crate: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val targetDirectory: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        pinnedRust.get().ensure(exec)
        val target = "wasm32-wasip1"
        exec.exec {
            workingDir = crate.get().asFile
            environment.remove("RUSTUP_TOOLCHAIN")
            commandLine(
                cargo.get(), "rustc", "--release", "--locked", "--lib", "--target", target, "--target-dir", targetDirectory.get().asFile.path,
                "--crate-type", "cdylib", "--no-default-features",
            )
        }
        val dir = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        targetDirectory.get().file("$target/release/ditto_ide.wasm").asFile.copyTo(dir.resolve("ditto_ide.wasm"))
    }
}
