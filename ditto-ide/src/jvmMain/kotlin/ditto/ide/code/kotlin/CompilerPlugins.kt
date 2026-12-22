package ditto.ide.code.kotlin

import org.jetbrains.kotlin.assignment.plugin.AssignmentCommandLineProcessor
import org.jetbrains.kotlin.assignment.plugin.AssignmentComponentRegistrar
import org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.samWithReceiver.SamWithReceiverCommandLineProcessor
import org.jetbrains.kotlin.samWithReceiver.SamWithReceiverComponentRegistrar
import org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationComponentRegistrar
import org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationPluginOptions

/**
 * The compiler plugins a build compiles its Kotlin with that change what its code resolves to, taken by their options
 * as `kotlinc` takes them (`-P plugin:<id>:<key>=<value>`, which the Kotlin Gradle plugin gives its compile tasks):
 * SAM-with-receiver (`kotlin-dsl`'s `Action`s, `tasks.register<Exec>("x") { commandLine(...) }`), assignment
 * (`version = "1"`) and serialization (`Point.serializer()` of a `@Serializable class Point`). One that has no options
 * is named by its id alone. Each is the compiler's own, at its version, configured by its own option reader. Plugins the
 * compiler does not ship (Compose) are not run: their own checks are not shown.
 */
@OptIn(ExperimentalCompilerApi::class)
internal object CompilerPlugins {
    /** [declares]: it gives classes declarations of theirs, which code compiled against them without it sees too. */
    private class Plugin(val options: CommandLineProcessor, val declares: Boolean = false, val registrar: () -> CompilerPluginRegistrar)

    private val plugins = listOf(
        Plugin(SamWithReceiverCommandLineProcessor()) { SamWithReceiverComponentRegistrar() },
        Plugin(AssignmentCommandLineProcessor()) { AssignmentComponentRegistrar() },
        Plugin(SerializationPluginOptions(), declares = true) { SerializationComponentRegistrar() },
    ).associateBy { it.options.pluginId }

    /**
     * Those of [options], the plugins another module is compiled with, that are to be on for code compiled against that
     * module's sources: they give its classes declarations the code sees, as it would in the module's compiled classes.
     */
    fun declaring(options: List<String>): List<String> = options.filter { plugins[it.substringBefore(':')]?.declares == true }

    /** Turns on in [configuration] the plugins [options] (`<id>:<key>=<value>`, or `<id>`) name, with those options; others are left out. */
    fun configure(configuration: CompilerConfiguration, options: List<String>) {
        for ((id, given) in options.distinct().groupBy { it.substringBefore(':') }) {
            val plugin = plugins[id] ?: continue
            for (option in given) {
                val (key, value) = option.substringAfter(':', "").split('=', limit = 2).takeIf { it.size == 2 } ?: continue
                plugin.options.processOption(plugin.options.pluginOptions.firstOrNull { it.optionName == key } ?: continue, value, configuration)
            }
            configuration.add(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, plugin.registrar())
        }
    }
}
