import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipFile

// The Kotlin analysis (ditto-ide-analysis), as it is, compiled with the Kotlin compiler to WebAssembly (`webImage`), which dittoCODE's page
// asks in a worker of its own as the native program asks its library: the desktop's colours, fixes and refactorings. CODE-68.
plugins {
    kotlin("jvm")
    id("com.isycat.kotlin-compiler-multiplatform")
}

kotlin {
    jvmToolchain(21)
}

/** Kotlin/Wasm's standard library for JavaScript, which a page's Kotlin is analysed over. */
val wasmStdlib by configurations.creating { isTransitive = false }

dependencies {
    // Gradle's Tooling API loads a build's own Gradle as it runs, which only Java can.
    implementation(project(":ditto-ide-analysis")) { exclude("org.gradle") }
    implementation(libs.editor.module.api)
    implementation(libs.kotlinx.coroutines.core)
    compileOnly("org.graalvm.sdk:nativeimage:25.0.4")
    compileOnly("org.graalvm.sdk:webimage-preview:25.0.4")
    compileOnly(libs.kotlin.compiler)
    wasmStdlib("org.jetbrains.kotlin:kotlin-stdlib-wasm-js:${libs.versions.embedded.kotlin.get()}@klib")
}

/** ktlint's jars as the running desktop links them, class by class, to the Kotlin compiler (KtlintLinks): an image loads no class as it runs. */
val linkKtlint by tasks.registering(JavaExec::class) {
    val ktlint: FileCollection = configurations.runtimeClasspath.get().filter { it.name.startsWith("ktlint-") }
    val linked = layout.buildDirectory.file("ktlint/ktlint-linked.jar")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "ditto.ide.web.LinkKtlint"
    outputs.file(linked)
    argumentProviders.add { listOf(linked.get().asFile.path) + ktlint.map { it.path } }
}

/** The names a page's standard library has not and Java's has (JavaNames), a line each. */
val javaNames by tasks.registering(JavaExec::class) {
    val stdlib: FileCollection = configurations.runtimeClasspath.get().filter { it.name.startsWith("kotlin-stdlib-2") }
    val names = layout.buildDirectory.file("java-names.txt")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "ditto.ide.web.JavaNames"
    outputs.file(names)
    argumentProviders.add { listOf(stdlib.singleFile.path, names.get().asFile.path) }
}

tasks.webImage {
    classpath = files(tasks.jar, configurations["imageClasspath"].filter { !it.name.startsWith("ktlint-") }, linkKtlint)
    mainClass = "ditto.ide.web.Page"
    imageName = "kotlin"
    inputs.files(wasmStdlib).withPropertyName("wasmStdlib").withPathSensitivity(PathSensitivity.NONE)
    val klib: FileCollection = wasmStdlib
    inputs.files(javaNames).withPropertyName("javaNames").withPathSensitivity(PathSensitivity.NONE)
    val names: FileCollection = files(javaNames)
    // Page holds the standard library and the names of Java's, read as the image is built.
    arguments.addAll(provider { listOf("-Dstdlib=${klib.singleFile}", "-DjavaNames=${names.singleFile}", "--initialize-at-build-time=ditto.ide.web.Page") })
}

/**
 * The Kotlin libraries beside the page (libraries.txt, which scripts/page-libraries.py writes), each in one file of its
 * declarations, which is all an analysis reads: files by their paths, as the editor's messages write them (PageLibraries).
 */
abstract class Libraries : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val list: RegularFileProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val klibs: ConfigurableFileCollection
    @get:OutputDirectory abstract val directory: DirectoryProperty

    @TaskAction fun pack() {
        val to = directory.get().asFile
        to.deleteRecursively()
        to.mkdirs()
        // In the list's order: two groups may have an artifact of one name.
        val lines = list.get().asFile.readLines()
        val fetched = klibs.files.toList()
        check(fetched.size == lines.size) { "${lines.size} libraries are listed, ${fetched.size} were fetched" }
        for ((line, klib) in lines.zip(fetched)) {
            val (library, artifact) = line.split(' ')
            check(klib.name == "$artifact-${library.substringAfterLast(':')}.klib") { "$library was fetched as ${klib.name}" }
            ZipFile(klib).use { zip ->
                val held = zip.entries().asSequence().filter { !it.isDirectory && ("/linkdata/" in it.name || it.name.endsWith("/manifest")) }.toList()
                to.resolve(library.replace(':', '_') + ".bin").outputStream().buffered().use { out ->
                    fun int(value: Int) = repeat(4) { out.write(value shr 8 * it) }
                    fun bytes(value: ByteArray) { int(value.size); out.write(value) }
                    int(held.size)
                    for (entry in held) { bytes(entry.name.toByteArray()); bytes(zip.getInputStream(entry).readBytes()) }
                }
            }
        }
        list.get().asFile.copyTo(to.resolve("libraries.txt"))
    }
}

val libraries by tasks.registering(Libraries::class) {
    list = layout.projectDirectory.file("libraries.txt")
    // Each alone: versions of one library stand beside each other.
    klibs.from(
        list.get().asFile.readLines().map { line ->
            val (library, artifact) = line.split(' ')
            val (group, _, version) = library.split(':')
            configurations.detachedConfiguration(project.dependencies.create("$group:$artifact:$version@klib")).apply {
                isTransitive = false
                attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named("kotlin-api"))
            }
        },
    )
    directory = layout.buildDirectory.dir("libraries")
}

/** What the page loads, in build/page: browser.js, which starts worker.js and in it the analysis. */
val page by tasks.registering(Sync::class) {
    from("src/page")
    from(tasks.webImage) { rename { it.replace(".js.wasm", ".wasm") } }
    from(libraries) { into("libraries") }
    from("src/licences") { into("libraries") }
    into(layout.buildDirectory.dir("page"))
    doLast {
        // Served compressed, an answer doesn't say how much of the analysis is to come.
        val worker = destinationDir.resolve("worker.js")
        worker.writeText(worker.readText().replace("KOTLIN_SIZE", destinationDir.resolve("kotlin.wasm").length().toString()))
    }
}

/** Writes build/inputs.txt: a hash of all [page] is made of. The same hash, the same page: page.yml then takes the one made before. */
abstract class Inputs : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val files: ConfigurableFileCollection
    @get:OutputFile abstract val hash: RegularFileProperty

    @TaskAction fun write() {
        val all = MessageDigest.getInstance("SHA-256")
        for (file in files.files.filter(File::isFile).sortedBy { it.name }) {
            all.update(file.name.toByteArray())
            all.update(MessageDigest.getInstance("SHA-256").digest(file.readBytes()))
        }
        hash.get().asFile.writeText(HexFormat.of().formatHex(all.digest()))
    }
}

tasks.register<Inputs>("inputs") {
    files.from(tasks.webImage.map { it.classpath }, wasmStdlib, fileTree("src/page"), fileTree("src/licences"), "libraries.txt", "build.gradle.kts")
    hash = layout.buildDirectory.file("inputs.txt")
}
