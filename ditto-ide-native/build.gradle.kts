// dittoCODE's native IDE library: Rust read as rust-analyzer reads it, with its own parser and folding, and TOML formatted
// by Taplo (the crate in src/native), built with the Rust its rust-toolchain.toml pins. On the JVM a shared library in the
// jar, called through JNI, with QuickJS (ditto-ide-quickjs's C sources, compiled by the crate's build.rs) in it too; on each
// native target a static one, called through C and linked into the program.
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.konan.target.HostManager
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
 * The Rust the crate's rust-toolchain.toml pins, which rustup installs as Cargo first runs there: once, before the
 * builds that run beside each other, as two that installed it at once each removed the other's.
 */
val pinnedRust by tasks.registering(Exec::class) {
    description = "Installs the Rust the native IDE library is built with, where it is not yet."
    workingDir("src/native")
    environment.remove("RUSTUP_TOOLCHAIN")
    commandLine(cargo(), "--version")
}

val nativeLibrary by tasks.registering(ditto.gradle.CargoLibrary::class) {
    description = "Builds dittoCODE's native IDE library (Rust, rust-analyzer's parser and folding; Taplo's TOML formatter) for this platform's JVM."
    crate.set(layout.projectDirectory.dir("src/native"))
    // The crate, not what Cargo builds of it where it is run there by hand (target/).
    sources.from(fileTree("src/native") { exclude("target/**") })
    // QuickJS, which build.rs compiles into it.
    sources.from(rootProject.fileTree("ditto-ide-quickjs/src/nativeInterop/quickjs"))
    crateLibrary.set("ditto_ide")
    library.set("ditto-ide")
    resourcePath.set("ditto/ide/native")
    output.set(layout.buildDirectory.dir("native"))
    targetDirectory.set(layout.buildDirectory.dir("cargo"))
    dependsOn(pinnedRust)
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

/** Kotlin/Native's distribution, whose LLVM archives for Rust's MinGW target, as the Kotlin Gradle plugin provisions it. */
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
    linked(linuxX64(), "x86_64-unknown-linux-gnu")
    linked(mingwX64(), "x86_64-pc-windows-gnu")
    linked(macosArm64(), "aarch64-apple-darwin")

    // The browser has no Rust library: its tests run on the desktop's targets.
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
    }
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }

/** [target] links the crate, built for [rustTarget] into a static library its interop names. */
fun linked(target: KotlinNativeTarget, rustTarget: String) {
    val out = layout.buildDirectory.dir("static/${target.konanTarget.name}")
    val compile = tasks.register<RustStaticLibrary>("rustStaticLibrary${target.name.replaceFirstChar(Char::uppercase)}") {
        description = "Builds dittoCODE's native IDE library for Kotlin/Native's ${target.konanTarget.name}."
        this.rustTarget.set(rustTarget)
        konanTarget.set(target.konanTarget.name)
        konanHome.set(konanDistribution)
        // Only where the host builds the target at all (no Apple target off macOS), as the plugin's own tasks.
        val buildable = HostManager().isEnabled(target.konanTarget)
        onlyIf { buildable }
        crate.set(layout.projectDirectory.dir("src/native"))
        sources.from(fileTree("src/native") { exclude("target/**") })
        targetDirectory.set(layout.buildDirectory.dir("cargo-static"))
        outputDir.set(out)
        this.cargo.set(cargo())
        dependsOn("downloadKotlinNativeDistribution", pinnedRust)
    }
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
 * Builds the crate for [rustTarget] as a static library with C's calls, into [outputDir]'s libditto_ide.a, which needs no
 * linker of the target's: any system builds it for any.
 */
@CacheableTask
abstract class RustStaticLibrary @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val rustTarget: Property<String>
    @get:Input abstract val konanTarget: Property<String>
    @get:Input abstract val konanHome: Property<String>
    @get:Internal abstract val cargo: Property<String>
    @get:Internal abstract val crate: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val targetDirectory: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val target = rustTarget.get()
        val command = mutableListOf(
            cargo.get(), "rustc", "--release", "--locked", "--lib", "--crate-type", "staticlib", "--no-default-features",
            // Each target's build in a directory of its own, so two run beside each other.
            "--target", target, "--target-dir", targetDirectory.get().dir(target).asFile.path,
        )
        // The crates that call Windows make their import libraries with a dlltool, which Kotlin/Native's llvm-ar is by name.
        if (target.endsWith("-windows-gnu")) command += listOf("--config", "target.$target.rustflags=['-Cdlltool=${dlltool().invariantSeparatorsPath}']")
        exec.exec {
            workingDir = crate.get().asFile
            // The crate's rust-toolchain.toml says which Rust, not a toolchain the environment names.
            environment.remove("RUSTUP_TOOLCHAIN")
            commandLine(command)
        }
        val dir = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        targetDirectory.get().file("$target/$target/release/libditto_ide.a").asFile.copyTo(dir.resolve("libditto_ide.a"))
    }

    private fun dlltool(): File {
        val platform = PlatformManager(konanHome.get()).let { it.platform(it.targetByName(konanTarget.get())) }
        platform.downloadDependencies()
        val exe = if (HostManager.hostIsMingw) ".exe" else ""
        val archiver = File(platform.configurables.absoluteLlvmHome, "bin/llvm-ar$exe")
        val tool = temporaryDir.resolve("llvm-dlltool$exe").apply { delete() }
        // A link needs a right Windows gives few; the archiver is one file there.
        if (HostManager.hostIsMingw) archiver.copyTo(tool) else Files.createSymbolicLink(tool.toPath(), archiver.toPath())
        return tool
    }
}
