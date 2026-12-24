// A trial (CODE-51): ditto-ide's Kotlin analysis, as it is, compiled with the Kotlin compiler to native code by GraalVM
// (image.py), and compared with itself on Java (compare.py). Nothing of it is in the program.
plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(21)
}

/** What the native image alone needs: GraalVM's settings for the Kotlin compiler. On Java the analysis runs without them. */
val imageOnly by configurations.registering { isTransitive = false }

dependencies {
    implementation(project(":ditto-ide"))
    implementation(libs.editor.module.api)
    implementation(libs.toolkit.files)
    implementation(libs.kotlinx.coroutines.core)
    imageOnly("com.isycat:kotlin-compiler-multiplatform:0.2.0-SNAPSHOT")
}

/** Writes the class path of the analysis and all it runs with into build/image/lists/classpath, and [settings] beside it, an entry a line, for image.py. */
abstract class ImageClassPath : DefaultTask() {
    @get:Classpath abstract val entries: ConfigurableFileCollection
    @get:Classpath abstract val settings: ConfigurableFileCollection
    @get:OutputDirectory abstract val lists: DirectoryProperty

    @TaskAction fun write() {
        lists.file("classpath").get().asFile.writeText(entries.joinToString("\n") { it.path })
        lists.file("settings").get().asFile.writeText(settings.joinToString("\n") { it.path })
    }
}

val imageClassPath by tasks.registering(ImageClassPath::class) {
    description = "Lists what the native image is made of, for image.py."
    entries.from(tasks.jar, configurations.runtimeClasspath)
    settings.from(imageOnly)
    lists = layout.buildDirectory.dir("image/lists")
}
