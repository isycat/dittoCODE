package ditto.ide.code.kotlin

import org.jetbrains.kotlin.scripting.definitions.ScriptDefinition
import java.io.File
import java.net.URLClassLoader
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlin.script.experimental.api.ScriptEvaluationConfiguration
import kotlin.script.experimental.jvm.defaultJvmScriptingHostConfiguration

/**
 * The Kotlin script definitions a classpath carries, found as the Kotlin compiler finds them: a jar or class directory
 * names each of its templates (a class annotated `@KotlinScript`) in `META-INF/kotlin/script/templates/<class>`. A
 * script (`hud.dota.xml.kts`) is compiled by the definition whose file extension its name ends with, which gives its
 * base class, implicit receivers and default imports.
 */
internal object ScriptTemplates {
    private const val MARKERS = "META-INF/kotlin/script/templates/"

    /** Whether [name] is a Kotlin script other than a Gradle build script, which [GradleScriptDefinitions] defines. */
    fun isScript(name: String): Boolean = name.endsWith(".kts") && !name.endsWith(".gradle.kts")

    private class Read(val modified: Long, val size: Long, val names: List<String>)

    // Each classpath entry's templates, read again where the entry changed.
    private val read = ConcurrentHashMap<File, Read>()

    /** The template classes [entry], a jar or class directory, names. */
    fun namesIn(entry: File): List<String> {
        val modified = entry.lastModified()
        val size = entry.length()
        read[entry]?.takeIf { it.modified == modified && it.size == size }?.let { return it.names }
        val names = when {
            entry.isDirectory -> entry.resolve(MARKERS).list()?.sorted().orEmpty()
            entry.isFile -> runCatching {
                ZipFile(entry).use { zip -> zip.entries().asSequence().map { it.name }.filter { it.startsWith(MARKERS) && it.length > MARKERS.length && !it.endsWith("/") }.map { it.removePrefix(MARKERS) }.toList() }
            }.getOrDefault(emptyList())
            else -> emptyList()
        }
        read[entry] = Read(modified, size, names)
        return names
    }

    /** The template classes [classpath] names. */
    fun namesIn(classpath: List<File>): List<String> = classpath.flatMap(::namesIn).distinct()

    /**
     * The definitions of the templates [classpath] names, made from its classes. The loader is closed once they are
     * made, so the project's jars are not held open: a definition keeps its configuration (base class, receivers and
     * imports by name), which the compiler resolves in the analysed classpath.
     */
    fun definitions(classpath: List<File>): List<ScriptDefinition> {
        val names = namesIn(classpath)
        if (names.isEmpty()) return emptyList()
        return URLClassLoader(classpath.map { it.toURI().toURL() }.toTypedArray(), ScriptTemplates::class.java.classLoader).use { loader ->
            names.mapNotNull { name ->
                runCatching {
                    // Its classes (the base class, the configuration's) are found by its own loader.
                    val template = loader.loadClass(name).kotlin
                    val definition = ScriptDefinition.FromTemplate(defaultJvmScriptingHostConfiguration, template, template)
                    ScriptDefinition.FromConfigurations(defaultJvmScriptingHostConfiguration, definition.compilationConfiguration, ScriptEvaluationConfiguration())
                }.onFailure { System.err.println("ditto-ide: the script template $name could not be read: $it"); ditto.ide.library.NeedsJava.say("the script template $name: $it") }.getOrNull()
            }
        }
    }
}
