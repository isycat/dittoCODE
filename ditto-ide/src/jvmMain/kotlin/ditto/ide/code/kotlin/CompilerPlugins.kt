package ditto.ide.code.kotlin

import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSourceLocation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.create
import org.jetbrains.kotlin.cli.extensionsStorage
import org.jetbrains.kotlin.cli.jvm.plugins.PluginCliParser
import org.jetbrains.kotlin.com.intellij.openapi.Disposable
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.compiler.plugin.getCompilerExtensions
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.KotlinCompilerVersion
import org.jetbrains.kotlin.diagnostics.Severity
import org.jetbrains.kotlin.diagnostics.impl.DiagnosticsCollectorImpl
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.fir.extensions.FirFunctionTypeKindExtension
import org.jetbrains.kotlin.scripting.compiler.plugin.ScriptingK2CompilerPluginRegistrar
import org.jetbrains.kotlin.util.ServiceLoaderLite
import ditto.ide.gradle.GradleBuilds
import ditto.ide.gradle.GradleModel
import ditto.ide.gradle.GradleSync
import ditto.ide.library.NeedsJava
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import toolkit.files.Install

/**
 * The compiler plugins a build compiles its Kotlin with, run in its analysis: whichever the build applies, with its
 * options, loaded by the compiler's own loader from the files the build gives its compiler. Kotlin's own plugins, which
 * each release of the compiler has its own of, are the analysis' compiler's where dittoCODE has them (that loader takes
 * a class the compiler is beside before a plugin's file's). Any other is run as built; one that can't be, as one built
 * for a compiler too different from the analysis', is left out, and why is said ([leftOutOf]).
 */
@OptIn(ExperimentalCompilerApi::class)
internal object CompilerPlugins {
    /** Why each file that can't be run was left out, by the file as it was then: one made again is tried again. */
    private val leftOut = ConcurrentHashMap<Pair<File, Long>, String>()

    /** What the plugins of each classpath and options left after those that can't be run, by the files as they were. */
    private val usable = ConcurrentHashMap<Pair<KotlinAnalysis.Plugins, List<Long>>, KotlinAnalysis.Plugins>()

    /** How many plugins were left out: code analysed when it was another number is analysed again. */
    val leftOutCount: Int get() = leftOut.size

    /** The plugins [set]'s Kotlin is compiled with that can be run. */
    fun of(set: GradleModel.SourceSet): KotlinAnalysis.Plugins {
        if (set.pluginClasspath.isEmpty()) return KotlinAnalysis.Plugins.NONE
        val given = KotlinAnalysis.Plugins(set.pluginClasspath.map(::File), set.compilerPlugins)
        return usable.computeIfAbsent(given to given.classpath.map(File::lastModified)) { usable(given) }
    }

    /** The registrars [file] names, as the compiler's loader finds them. */
    private fun registrars(file: File): Set<String> = ServiceLoaderLite.findImplementations(CompilerPluginRegistrar::class.java, listOf(file))

    /** Those of [given] that load, one tried after another where they don't all. */
    private fun usable(given: KotlinAnalysis.Plugins): KotlinAnalysis.Plugins {
        val plugins = ArrayList<File>()
        // Files plugins are loaded from beside their own: their libraries.
        val beside = ArrayList<File>()
        for (file in given.classpath) {
            if (leftOut.containsKey(file to file.lastModified())) continue
            val registrars = runCatching { registrars(file) }.getOrElse { failure -> leaveOut(file, failure.toString()); continue }
            when {
                // Scripts are read with the analysis' own definitions, by the plugin it always has (KotlinAnalysis).
                registrars == setOf(ScriptingK2CompilerPluginRegistrar::class.java.name) -> Unit
                registrars.isNotEmpty() -> plugins += file
                else -> beside += file
            }
        }
        if (plugins.isEmpty()) return KotlinAnalysis.Plugins.NONE
        fun with(files: List<File>) = KotlinAnalysis.Plugins(files + beside, given.options)
        if (failure(with(plugins)) == null) return with(plugins)
        val sound = ArrayList<File>()
        for (file in plugins) failure(with(sound + file))?.let { leaveOut(file, it) } ?: sound.add(file)
        return if (sound.isEmpty()) KotlinAnalysis.Plugins.NONE else with(sound)
    }

    /** Why the compiler can't load [plugins] and have them say their extensions of its frontend, or null where it can. */
    internal fun failure(plugins: KotlinAnalysis.Plugins): String? {
        val errors = ArrayList<String>()
        val messages = object : MessageCollector {
            override fun clear() = errors.clear()
            override fun hasErrors() = errors.isNotEmpty()
            override fun report(severity: CompilerMessageSeverity, message: String, location: CompilerMessageSourceLocation?) { if (severity.isError) errors += message }
        }
        val diagnostics = DiagnosticsCollectorImpl()
        val disposable = Disposer.newDisposable("ditto compiler plugins")
        return try {
            val configuration = CompilerConfiguration.create(diagnostics, messages)
            if (load(plugins, configuration, disposable)) {
                configuration.getList(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS).firstOrNull { !it.supportsK2 }?.let { return "it does not support Kotlin 2" }
                extensions(configuration).forEach { it.configure() }
                null
            } else errors.firstOrNull() ?: diagnostics.diagnostics.firstOrNull { it.severity == Severity.ERROR }?.renderMessage() ?: "the compiler could not load it"
        } catch (failure: Exception) {
            failure.toString()
        } catch (failure: LinkageError) {
            failure.toString()
        } finally {
            Disposer.dispose(disposable)
        }
    }

    /** Turns [plugins] on in [configuration], as `kotlinc` does those it is given (`-Xplugin`, `-P`), until [disposable] ends; whether it could. */
    fun load(plugins: KotlinAnalysis.Plugins, configuration: CompilerConfiguration, disposable: Disposable): Boolean {
        if (plugins.classpath.isEmpty()) return true
        // A copy of a configuration has the same list of plugins, which the loader adds to: this one gets its own.
        configuration.put(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, ArrayList(configuration.getList(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS)))
        return PluginCliParser.loadPluginsSafe(
            plugins.classpath.map { held(it).path }, plugins.options.map { "plugin:$it" }, emptyList(), emptyList(), configuration, disposable, pluginsLoader = null,
        ) == ExitCode.OK
    }

    /**
     * The file the loader holds open for [file] while code is analysed: one Gradle downloaded is itself, as it never
     * changes; for any other, as a plugin the build makes, a copy in the IDE's cache, so that Windows lets the build make
     * it again. Copies of it as it was before are deleted, where nothing holds them any more.
     */
    private fun held(file: File): File {
        if (!file.isFile || file.toPath().startsWith(File(GradleSync.userHome(), "caches").toPath())) return file
        return synchronized(copies) {
            copies.getOrPut(file to file.lastModified()) {
                val directory = Install.cache("compiler-plugins").toFile()
                val named = UUID.nameUUIDFromBytes(file.path.toByteArray()).toString()
                val copy = File(directory, "$named-${file.lastModified()}-${file.length()}.jar")
                directory.listFiles { other -> other.name.startsWith(named) && other != copy }?.forEach(File::delete)
                if (!copy.isFile) {
                    // Whole or not at all: another window's analysis may read it.
                    val written = Files.createTempFile(Files.createDirectories(directory.toPath()), named, null)
                    try {
                        Files.copy(file.toPath(), written, StandardCopyOption.REPLACE_EXISTING)
                        Files.move(written, copy.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    } finally {
                        Files.deleteIfExists(written)
                    }
                }
                copy
            }
        }
    }

    /** The copies [held] made, by the files as they were. */
    private val copies = HashMap<Pair<File, Long>, File>()

    /** The extensions of the frontend the plugins turned on in [configuration] register, where no environment is made with it. */
    private fun extensions(configuration: CompilerConfiguration): List<FirExtensionRegistrar> {
        val storage = CompilerPluginRegistrar.ExtensionStorage()
        configuration.extensionsStorage = storage
        for (registrar in configuration.getList(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS)) with(registrar) { storage.registerExtensions(configuration) }
        return configuration.getCompilerExtensions(FirExtensionRegistrar)
    }

    /**
     * The extensions a module compiled with [plugins] is read with by code whose own are [reader]'s, over [configuration],
     * that code's without its plugins: what the module's plugins make of its declarations is there, as in its classes.
     * Which kinds of function types there are (Compose's) is the reader's to say: a class file has them as plain ones,
     * annotated, and each compiler reads them as its own plugins say.
     */
    fun extensionsOf(plugins: KotlinAnalysis.Plugins, reader: List<FirExtensionRegistrar>, configuration: CompilerConfiguration, disposable: Disposable): List<FirExtensionRegistrar> {
        val own = configuration.copy()
        check(load(plugins, own, disposable)) { "the compiler could not load ${plugins.classpath}" }
        return extensions(own).filterNot(::namesKinds) + reader.filter(::namesKinds)
    }

    private fun namesKinds(registrar: FirExtensionRegistrar): Boolean = registrar.configure().extensions[FirFunctionTypeKindExtension::class].orEmpty().isNotEmpty()

    /**
     * Leaves out the one of [plugins] whose code [failure] of an analysis comes from, where one is: the class it failed
     * in is the plugin's, or it is of a class of the plugin's that does not fit the compiler. Whether one was: the code
     * is analysed again without it.
     */
    fun leaveOutFailed(failure: Throwable, plugins: List<KotlinAnalysis.Plugins>): Boolean {
        val cause = generateSequence(failure) { it.cause }.last()
        if (cause is VirtualMachineError) return false
        val at = cause.stackTrace.firstOrNull { frame -> LIBRARIES.none { frame.className.startsWith(it) } }?.className
        val named = if (cause is LinkageError) CLASS_NAME.findAll(cause.message.orEmpty()).mapTo(ArrayList()) { it.value.replace('/', '.') } else emptyList()
        val file = plugins.flatMap { it.classpath }.distinct().filter { runCatching { registrars(it) }.getOrDefault(emptySet()).isNotEmpty() }.firstOrNull { file ->
            runCatching { ZipFile(file).use { zip -> (named + listOfNotNull(at)).any { zip.getEntry(it.replace('.', '/') + ".class") != null } } }.getOrDefault(false)
        } ?: return false
        leaveOut(file, cause.toString())
        usable.clear()
        return true
    }

    private fun leaveOut(file: File, why: String) {
        leftOut[file to file.lastModified()] = why.lineSequence().first()
        NeedsJava.say("the Kotlin compiler plugin ${file.name}: ${why.lineSequence().first()}")
        // What code is analysed with has changed, and what is said of its build.
        GradleBuilds.changed()
    }

    /** What is said of the first plugin [model]'s build compiles its Kotlin with that its code is analysed without. */
    fun leftOutOf(model: GradleModel): String? {
        if (leftOut.isEmpty()) return null
        val given = model.sourceSets.flatMapTo(HashSet()) { it.pluginClasspath }
        val (key, why) = leftOut.entries.filter { (key, _) -> key.first.path in given && key.first.lastModified() == key.second }.minByOrNull { it.key.first.path } ?: return null
        return "The code is analysed without the Kotlin compiler plugin ${key.first.name}, which does not run in the editor's Kotlin ${KotlinCompilerVersion.VERSION}: $why"
    }

    /** What a plugin's code calls: the class that failed is the first that is none of these. */
    private val LIBRARIES = listOf("java.", "jdk.", "sun.", "kotlin.")

    /** A class as the JVM names it in what it says of one that does not link. */
    private val CLASS_NAME = Regex("""[\w$]+(?:[./][\w$]+)+""")
}
