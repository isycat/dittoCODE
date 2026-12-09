package ditto.code.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

/**
 * Fails on any file of this repository that names another product: dittoCODE holds no product's code, and no product
 * builds it (AGENTS.md). The names are the lines of [names] (product-free.txt), matched in any case, in file names and
 * in text, gzipped text and zip archives' entries read through.
 */
abstract class ProductFree : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val names: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val files: ConfigurableFileCollection

    @get:Internal
    abstract val root: DirectoryProperty

    /** Written when the check passes, so it is up to date until a file changes. */
    @get:OutputFile
    abstract val passed: RegularFileProperty

    @TaskAction
    fun check() {
        val words = names.get().asFile.readLines().map { it.trim().lowercase() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val top = root.get().asFile
        val found = files.files.sorted().mapNotNull { file ->
            val path = file.relativeTo(top).invariantSeparatorsPath
            val text = text(file)?.lowercase()
            val hits = words.filter { it in path.lowercase() || (text != null && it in text) }
            if (hits.isEmpty()) null else "$path names ${hits.joinToString()}"
        }
        if (found.isNotEmpty()) throw GradleException("Files naming another product (AGENTS.md: dittoCODE holds no product's code):\n  " + found.joinToString("\n  "))
        passed.get().asFile.apply { parentFile.mkdirs() }.writeText("${files.files.size} files\n")
    }

    /** The file's text, or null where it is not text (a picture, a font, a library). */
    private fun text(file: File): String? {
        if (file.name.endsWith(".zip") || file.name.endsWith(".jar")) ZipFile(file).use { zip ->
            return zip.entries().asSequence().joinToString("\n") { entry -> entry.name + "\n" + (zip.getInputStream(entry).use { String(it.readBytes(), Charsets.UTF_8) }) }
        }
        val bytes = if (file.name.endsWith(".gz")) GZIPInputStream(file.inputStream()).use { it.readBytes() } else file.readBytes()
        if (bytes.take(8000).any { it == 0.toByte() }) return null
        return String(bytes, Charsets.UTF_8)
    }
}
