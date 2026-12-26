import java.security.MessageDigest
import java.util.HexFormat

// ditto-ide's Kotlin analysis, as it is, compiled with the Kotlin compiler to WebAssembly (`webImage`), which dittoCODE's page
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
    implementation(project(":ditto-ide")) { exclude("org.gradle") }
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

/** What the page loads, in build/page: browser.js, which starts worker.js and in it the analysis. */
val page by tasks.registering(Sync::class) {
    from("src/page")
    from(tasks.webImage) { rename { it.replace(".js.wasm", ".wasm") } }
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
    files.from(tasks.webImage.map { it.classpath }, wasmStdlib, fileTree("src/page"), "build.gradle.kts")
    hash = layout.buildDirectory.file("inputs.txt")
}
