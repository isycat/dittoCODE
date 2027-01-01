import ditto.gradle.opensWindows

plugins {
    base
    // The host's build logic on the root's class path: the display integration tests open windows on (HeadlessDisplay)
    // and file names in every character (Utf8Locale).
    id("com.isycat.native") apply false
    // Uploads all modules' packages together, and fails a release that lacks a target the last one had.
    id("com.isycat.enhanced-maven-publish")
}

val HOST_VERSION: String = libs.versions.editor.module.host.get()

// On Windows the host keeps a program's temporary files in its product's home, not among AppData. A test's home must then
// lie outside this repository: what a test writes there would else be found to belong to this build. It is emptied as a
// test task starts.
if (System.getProperty("os.name").startsWith("Windows")) subprojects {
    val homes = File(System.getProperty("user.home"), ".dittocode/tests/$name")
    // After each module's own settings of its tests, which these replace.
    afterEvaluate {
        tasks.withType<Test>().configureEach {
            val home = homes.resolve(name)
            doFirst { home.deleteRecursively() }
            systemProperty("dittocode.preferences.home", home.absolutePath)
        }
        tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
            val home = homes.resolve(name)
            doFirst {
                home.deleteRecursively()
                home.mkdirs()
            }
            for (variable in listOf("HOME", "USERPROFILE")) environment(variable, home.absolutePath)
        }
    }
}

allprojects {
    // Snapshots (kotl) are looked for anew in CI, which keeps Gradle's caches from run to run: there one stood for a day after
    // the next was published, so a run tested against a library that no longer was.
    if (System.getenv("CI") != null) configurations.configureEach { resolutionStrategy.cacheChangingModulesFor(0, "seconds") }

    group = "com.isycat"
    version = providers.gradleProperty("version").get()
    tasks.configureEach { if (this is org.gradle.process.ProcessForkOptions) ditto.gradle.Utf8Locale.apply(this) }
    // Skia's Linux library (skiko) carries its native code as archives inside its own, which the Kotlin/Native compiler's
    // cache of it leaves out: a debug program or test linked from the cache misses every org_jetbrains_skia_* function.
    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        // A module's compile takes the others' classes where they offer them apart from their jar (ditto-ide-native's waits for Rust).
        configurations.matching { it.name == "jvmCompileClasspath" }.configureEach {
            attributes { attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES)) }
        }
        val targets = the<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension>().targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>()
        // Debug test binaries link without whole-program LTO, so parallel LLVM codegen uses all cores (IDE-130).
        // On Windows, konan.properties omits clangDebugFlags.mingw_x64 (falling back to -O1) and runs clang -cc1
        // single-threaded; handing bitcode to ld.lld runs -O0 codegen in parallel, as ditto-ide-program-library does at -O3.
        targets.configureEach {
            binaries.withType<org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable>().configureEach {
                freeCompilerArgs += "-Xbackend-threads=0"
                if (konanTarget == org.jetbrains.kotlin.konan.target.KonanTarget.MINGW_X64) {
                    freeCompilerArgs += "-Xoverride-clang-options=-cc1,-emit-llvm-bc,-disable-llvm-passes,-x,ir,-femulated-tls,-ffunction-sections,-fdata-sections,-triple,x86_64-pc-windows-gnu,-O0"
                    freeCompilerArgs += "-Xllvm-lto-passes=internalize<preserve-gv=Kotlin_mm_safePointFunctionPrologue>,globaldce,strip"
                    linkerOpts("-Wl,-Xlink=/opt:lldltopartitions=8,-Xlink=/opt:lldlto=0,-Xlink=/opt:lldltocgo=0,-mllvm,-emulated-tls")
                }
            }
        }
        // Windows tests link on Windows, where they run: linked on Linux they only took CI's build minutes (12-11).
        targets.matching { it.konanTarget == org.jetbrains.kotlin.konan.target.KonanTarget.MINGW_X64 }.configureEach {
            binaries.withType<org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable>().configureEach {
                linkTaskProvider.configure { enabled = System.getProperty("os.name").startsWith("Windows") }
            }
        }
        targets
            .matching { it.konanTarget == org.jetbrains.kotlin.konan.target.KonanTarget.LINUX_X64 }
            .configureEach {
                binaries.all {
                    @OptIn(org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeCacheApi::class)
                    disableNativeCache(
                        org.jetbrains.kotlin.gradle.plugin.mpp.DisableCacheInKotlinVersion.`2_4_21`,
                        "skiko's linuxX64 klib embeds Skia's static archives, which its compiler cache does not link",
                    )
                }
            }
    }
    // A CI job checks its own system (build.yml names it with -Pditto.system, as the host's Build does): the JVM and the
    // native target it runs. Linux's `jvm` job also compiles the other targets' main code; their tests and links run in the
    // jobs of their systems. Every target is built and tested where the property is unset.
    providers.gradleProperty("ditto.system").orNull?.let { system ->
        val targets = mapOf("linux" to "linuxX64", "windows" to "mingwX64", "macos" to "macosArm64")
        val own = targets[system] ?: throw GradleException("ditto.system is linux, windows or macos, not $system")
        val others = targets.values - own
        // A system's job in two parts (-Pditto.part): `jvm` leaves out this system's native tests and links; `native`
        // skips the pure-JVM/web programs (:ditto-ide-app, :ditto-ide-kotlin-native, :ditto-ide-kotlin-web) and the
        // JVM's tests (and their test-class compiles, except :ditto-ide, whose test classes :ditto-ide's native bridge
        // tests put on their JVM class path, and :ditto-ide-program:jvmTest, whose pictures :ditto-ide-program:nativePictures
        // compares against).
        val part = providers.gradleProperty("ditto.part").orNull
        val nativeSkipProjects = setOf(":ditto-ide-app", ":ditto-ide-kotlin-native", ":ditto-ide-kotlin-web")
        val jvmTestRunTasks = setOf("test", "jvmTest", "jvmGradleTest", "jvmRustTest", "integrationTest")
        val jvmTestBuildTasks = setOf(
            "compileTestKotlinJvm", "compileJvmTestJava", "jvmTestClasses", "jvmTestProcessResources",
            "compileTestKotlin", "compileTestJava", "testClasses",
            "compileIntegrationTestKotlin", "compileIntegrationTestJava", "integrationTestClasses",
        )
        val nativeKeepJvmTestBuild = setOf(":ditto-ide", ":ditto-ide-program")
        // Windows and macOS `jvm` jobs only test the JVM: their own native target is built and tested by the `native`
        // job on the same system, and cross-target / Wasm / common-metadata compiles run in `linux jvm` and `linux browser`.
        val jvmOnly = part == "jvm" && system != "linux"
        tasks.configureEach {
            // A target's tasks are named for it either way: `mingwX64Test`, `linkDebugTestMingwX64`.
            fun of(target: String) = name.startsWith(target) || name.endsWith(target.replaceFirstChar(Char::uppercase))
            val testOrLink = name.contains("Test") || name.startsWith("link")
            val ofOther = others.any(::of) && (system != "linux" || part == "native" || testOrLink)
            val ofNativeSupport = name == "commonizeNativeDistribution" ||
                name == "commonizeCInterop" ||
                name.startsWith("compileNativeMain") ||
                (name == "downloadKotlinNativeDistribution" && project.path != ":ditto-ide-native")
            val apart = (part == "jvm" && ((of(own) && (jvmOnly || testOrLink)) || (jvmOnly && ofNativeSupport))) ||
                (part == "native" && (
                    project.path in nativeSkipProjects ||
                        name == "rustAnalyzer" ||
                        (name in jvmTestRunTasks && path != ":ditto-ide-program:jvmTest") ||
                        (name in jvmTestBuildTasks && project.path !in nativeKeepJvmTestBuild)
                    ))
            // The browser's tests, and the bundles only they run, have a job of their own (wasmJsBrowserTest): a compiler,
            // Chrome and the JVM's tests at once are more than a machine's 16 GB, as is the page's program linked and
            // optimised beside them (:ditto-ide-program:webApp) and its wasm32 Rust library (:ditto-ide-native:pageLibrary).
            val skipBrowser = part == "native" || jvmOnly
            val ofBrowser = part != null && (
                name == "pageLibrary" ||
                    (name.contains("wasmJs", ignoreCase = true) && (name.contains("Test") || name.contains("Executable") || skipBrowser)) ||
                    (skipBrowser && (name.startsWith("kotlinWasm") || name == "wasmRootPackageJson"))
                )
            if (ofOther || apart || ofBrowser) onlyIf("another job checks this") { false }
        }
    }
}

// Kotlin/Native's own libraries of a target (posix, zlib) come to a compile as the disk lists their directory, which no two
// Linux machines do alike, and in another order the build cache has nothing for it: everything native was compiled, linked
// and tested anew. So they come by their names, once Kotlin's plugin has given them.
gradle.projectsEvaluated {
    subprojects {
        val kotlin = extensions.findByType<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension>() ?: return@subprojects
        kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
            compilations.configureEach {
                compileDependencyFiles = files(compileDependencyFiles.elements.map { files ->
                    val platform = files.filter { it.asFile.parentFile.parentFile?.name == "platform" }.toSet()
                    val sorted = platform.sortedBy { it.asFile.name }.iterator()
                    files.map { if (it in platform) sorted.next() else it }
                })
            }
        }
    }
}

// Kotlin's two yarn installs, the build's own (kotlinWasmNpmInstall) and its tools' (kotlinWasmToolingSetup), share yarn's
// one-per-machine lock (--mutex network). Yarn 1.22's install that waits on it can stop, exit 0, without installing, and
// kotlinWasmStoreYarnLock then finds no yarn.lock, as on Windows' runner. So the two never run at once, as in the host's build.
tasks.matching { it.name == "kotlinWasmToolingSetup" }.configureEach { mustRunAfter("kotlinWasmNpmInstall") }

/** The standalone program (its common code and native main, its JVM app, its natively compiled Kotlin analysis), which ships packaged (`:ditto-ide-app:singleIde`) and is never published to Maven. */
val programs = setOf("ditto-ide-program", "ditto-ide-program-library", "ditto-ide-app", "ditto-ide-kotlin-native", "ditto-ide-kotlin-web")

/**
 * Test runs that may be under way at once, of every module and target: each is a process of up to 3 GB (a JVM, a browser,
 * a native program), beside Gradle's and the Kotlin compiler's. One for each processor ran a machine of 16 GB out of memory.
 */
abstract class TestRuns : BuildService<BuildServiceParameters.None>
val testRuns = gradle.sharedServices.registerIfAbsent("testRuns", TestRuns::class) { maxParallelUsages = 2 }

// NativeLinks caps links by Gradle's own heap (maxMemory / 2 GiB -> 1 at -Xmx2560m) for in-process linking. When each
// link runs in its own process (kotlin.native.disableCompilerDaemon=true), two links fit comfortably in 16 GB under
// --max-workers=2 and overlap single-threaded IR lowering and codegen across cores (IDE-130).
if (providers.gradleProperty("kotlin.native.disableCompilerDaemon").orNull == "true") {
    gradle.sharedServices.registerIfAbsent("kotlinNativeLinks", ditto.gradle.NativeLinks::class) {
        maxParallelUsages = 2
    }
}

subprojects {
    tasks.withType<AbstractTestTask>().configureEach { usesService(testRuns) }
    // Kotlin keeps no native test's result in the build cache unless told to: every build ran them all again, whatever it
    // changed. A test is its program, what lies beside it, what its module says it reads, and GitHub's machine, whose
    // fonts and tools come with its image.
    tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
        inputs.files(executableProperty.map { programs -> programs.map { it.parentFile } }).withPropertyName("beside").withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.property("machine", providers.environmentVariable("ImageVersion").orElse(""))
        outputs.cacheIf("its inputs are all told") { true }
    }
    // The browser's tests, where a module says nothing of its own (its karma.config.d), wait as long as a busy machine takes.
    val karma = rootDir.resolve("karma.config.d")
    if (!file("karma.config.d").isDirectory) tasks.withType<org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest>().configureEach {
        onTestFrameworkSet { (this as? org.jetbrains.kotlin.gradle.targets.js.testing.karma.KotlinKarma)?.useConfigDirectory(karma) }
    }

    // Every library module publishes to https://repo.isycat.com (or /private) from the publish workflow: a program embeds
    // the IDE by taking com.isycat:ditto-ide-module.
    if (name !in programs) apply(plugin = "maven-publish")
    else plugins.withId("maven-publish") { throw GradleException("$name is a standalone program: it ships packaged, never to Maven") }
    if (name !in programs) extensions.configure<PublishingExtension> {
        repositories {
            maven {
                name = "isycat"
                url = uri(providers.gradleProperty("publishTo").getOrElse("https://repo.isycat.com"))
                credentials(HttpHeaderCredentials::class) {
                    name = "Authorization"
                    value = "Bearer " + System.getenv("ISYCAT_REPO_MASTER_TOKEN")
                }
                authentication { create<HttpHeaderAuthentication>("header") }
            }
        }
        publications.withType<MavenPublication>().configureEach {
            pom {
                url.set("https://github.com/isycat/dittoCODE")
                scm {
                    url.set("https://github.com/isycat/dittoCODE")
                    connection.set("scm:git:https://github.com/isycat/dittoCODE.git")
                }
            }
        }
    }
    if (name !in programs) plugins.withId("java") {
        extensions.configure<JavaPluginExtension> { withSourcesJar() }
        extensions.configure<PublishingExtension> {
            publications.create<MavenPublication>("maven") { from(components["java"]) }
        }
    }
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }

    // The host's test agent (no test window takes the focus; a hung test is stopped with its stacks) and crash tool.
    val testAgent = configurations.create("testAgent") { isTransitive = false }
    val crashTool = configurations.create("crashTool")
    dependencies {
        testAgent("com.isycat:toolkit-test-agent:$HOST_VERSION")
        crashTool("com.isycat:toolkit-crash:$HOST_VERSION")
    }
    val crashes = layout.buildDirectory.dir("crashes")
    tasks.register<JavaExec>("gatherCrashes") {
        description = "Prints the crash reports the module's test processes left, gathered from build/crashes."
        group = "verification"
        classpath = files(crashTool)
        mainClass.set("toolkit.crash.CrashCliKt")
        argumentProviders += CommandLineArgumentProvider { listOf("gather", crashes.get().asFile.absolutePath) }
        onlyIf { crashes.get().asFile.list()?.isNotEmpty() == true }
    }

    // Unit tests in src/test, headless; integration tests in src/integrationTest, in windows (on Linux on a display of
    // their own), seeing everything of the module and its unit tests.
    plugins.withId("org.jetbrains.kotlin.jvm") {
        val sourceSets = the<SourceSetContainer>()
        val main = sourceSets["main"]
        val test = sourceSets["test"]
        val integration = sourceSets.create("integrationTest") {
            compileClasspath += main.output + test.output
            runtimeClasspath += main.output + test.output
        }
        configurations[integration.implementationConfigurationName].extendsFrom(configurations[test.implementationConfigurationName])
        configurations[integration.runtimeOnlyConfigurationName].extendsFrom(configurations[test.runtimeOnlyConfigurationName])
        the<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension>().target.compilations.run { getByName("integrationTest").associateWith(getByName("test")) }
        tasks.register<Test>("integrationTest") {
            description = "Runs the integration tests: in windows, or starting programs."
            group = "verification"
            testClassesDirs = integration.output.classesDirs
            classpath = integration.runtimeClasspath
            shouldRunAfter("test")
            opensWindows()
        }
    }

    tasks.withType<Test>().configureEach {
        testLogging {
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            showCauses = true
            showStackTraces = true
        }
        val agent: FileCollection = files(testAgent)
        inputs.files(agent).withPropertyName("testAgent")
        jvmArgumentProviders += CommandLineArgumentProvider { listOf("-javaagent:${agent.singleFile.absolutePath}") }
        systemProperty("toolkit.test.timeoutMinutes", providers.gradleProperty("toolkit.test.timeoutMinutes").getOrElse("25"))
        // The product the toolkit keeps its directories and properties for (toolkit.files.Product), as dittoCODE names it.
        systemProperty("toolkit.product", "dittocode")
        systemProperty("toolkit.company", "isycat")
        jvmArgs("--enable-native-access=ALL-UNNAMED", "-XX:CICompilerCount=2")
        environment("MALLOC_ARENA_MAX", "2")
        maxHeapSize = "2g"
        val stoppedTests = rootProject.layout.buildDirectory.dir("stopped-tests")
        doFirst { crashes.get().asFile.mkdirs() }
        jvmArgumentProviders += CommandLineArgumentProvider {
            val directory = crashes.get().asFile.absolutePath
            listOf("-Dtoolkit.crash.directory=$directory", "-XX:ErrorFile=$directory${File.separator}hs_err_pid%p.log", "-Dtoolkit.test.stoppedDirectory=${stoppedTests.get().asFile.absolutePath}")
        }
        finalizedBy("gatherCrashes")
    }
}

/** Fails on any file here that names another product (product-free.txt): dittoCODE holds no product's code. */
val productFree by tasks.registering(ditto.gradle.ProductFree::class) {
    description = "Checks that no file of this repository names another product."
    group = "verification"
    names.set(layout.projectDirectory.file("product-free.txt"))
    root.set(layout.projectDirectory)
    files.from(fileTree(layout.projectDirectory) {
        exclude("product-free.txt", "docs/backlog.md", ".git/**", ".gradle/**", ".kotlin/**", "kotlin-js-store/**", "**/build/**", ".dittocode/**", "**/target/**", "**/.idea/**")
    })
    passed.set(layout.buildDirectory.file("product-free/passed.txt"))
}

/**
 * Every source file that calls one system's own APIs has a counterpart for the others, as `platform-code.txt` records,
 * and the known gaps there only shrink (the host's ditto.gradle.PlatformCodeCheck). Part of `check`.
 */
val platformCode by tasks.registering(ditto.gradle.PlatformCodeCheck::class) {
    description = "Checks that platform code has a counterpart for Windows, Linux and macOS (platform-code.txt)."
    group = "verification"
    root.set(layout.projectDirectory)
    manifest.set(layout.projectDirectory.file("platform-code.txt"))
    sources.from(
        fileTree(layout.projectDirectory) {
            include("**/src/main/**", "**/src/*Main/**", "**/src/native/**", "**/*.gradle.kts")
            exclude("**/build/**", "**/.gradle/**", "**/.kotlin/**", "**/target/**", "third-party/**")
        },
    )
    report.set(layout.buildDirectory.file("reports/platform-code.txt"))
    found.set(layout.buildDirectory.file("platform-code/found.txt"))
}
val languageModules by tasks.registering {
    group = "verification"
    description = "Checks that concrete languages live outside the code editor."
    val editor = fileTree("ditto-ide/src") { include("*Main/**/*.kt") }
    val modules = fileTree(".") { include("ditto-ide-*/src/commonMain/**/*Module.kt", "ditto-ide-*/src/commonMain/**/*Language.kt") }
    inputs.files(editor, modules)
    doLast {
        val declaration = Regex("""\bobject\s+(\w+)\s*:\s*(?:Language|LanguageModule)\s*\(""")
        val names = modules.flatMap { file ->
            val source = file.readText()
            val pkg = source.lineSequence().firstOrNull { it.startsWith("package ") }?.removePrefix("package ")
            declaration.findAll(source).map { "$pkg.${it.groupValues[1]}" }.toList()
        }.toSet()
        check(names.isNotEmpty()) { "No language modules found" }
        val reference = Regex("""\b(?:${names.joinToString("|") { Regex.escape(it) }})\b""")
        for (file in editor) {
            val source = file.readText()
            check(!declaration.containsMatchIn(source)) { "$file declares a language inside the editor" }
            val match = reference.find(source) ?: continue
            error("$file names ${match.value} directly. Use the language module API.")
        }
    }
}
tasks.named("check") { dependsOn(productFree, platformCode, languageModules) }
