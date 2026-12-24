// A trial (CODE-51): ditto-ide's Kotlin analysis, as it is, compiled with the Kotlin compiler to native code by GraalVM
// (image.py), and compared with itself on Java (compare.py). Nothing of it is in the program.
plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":ditto-ide"))
    implementation(libs.editor.module.api)
    implementation(libs.toolkit.files)
    implementation(libs.kotlinx.coroutines.core)
}

/** Writes the class path of the analysis and all it runs with into build/image/classpath, an entry a line, for image.py. */
abstract class ImageClassPath : DefaultTask() {
    @get:Classpath abstract val entries: ConfigurableFileCollection
    @get:OutputFile abstract val list: RegularFileProperty

    @TaskAction fun write() = list.get().asFile.writeText(entries.joinToString("\n") { it.path })
}

val imageClassPath by tasks.registering(ImageClassPath::class) {
    description = "Lists what the native image is made of, for image.py."
    entries.from(tasks.jar, configurations.runtimeClasspath)
    list = layout.buildDirectory.file("image/classpath")
}
