package ditto.ide.code.kotlin

import org.jetbrains.kotlin.assignment.plugin.AssignmentCommandLineProcessor
import org.jetbrains.kotlin.assignment.plugin.AssignmentComponentRegistrar
import org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.samWithReceiver.SamWithReceiverCommandLineProcessor
import org.jetbrains.kotlin.samWithReceiver.SamWithReceiverComponentRegistrar

/**
 * The compiler plugins a build compiles its Kotlin with that change what its code resolves to, taken by their options
 * as `kotlinc` takes them (`-P plugin:<id>:<key>=<value>`, which the Kotlin Gradle plugin gives its compile tasks):
 * SAM-with-receiver (`kotlin-dsl`'s `Action`s, `tasks.register<Exec>("x") { commandLine(...) }`) and assignment
 * (`version = "1"`). Each is the compiler's own, at its version, configured by its own option reader. Plugins the
 * compiler does not ship (Compose) are not run: their own checks are not shown.
 */
@OptIn(ExperimentalCompilerApi::class)
internal object CompilerPlugins {
    private class Plugin(val options: CommandLineProcessor, val registrar: () -> CompilerPluginRegistrar)

    private val plugins = listOf(
        Plugin(SamWithReceiverCommandLineProcessor()) { SamWithReceiverComponentRegistrar() },
        Plugin(AssignmentCommandLineProcessor()) { AssignmentComponentRegistrar() },
    ).associateBy { it.options.pluginId }

    /** Turns on in [configuration] the plugins [options] (`<id>:<key>=<value>`) name, with those options; others are left out. */
    fun configure(configuration: CompilerConfiguration, options: List<String>) {
        val named = options.mapNotNull { option ->
            val id = option.substringBefore(':')
            val (key, value) = option.substringAfter(':').split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            plugins[id]?.let { plugin -> Triple(plugin, key, value) }
        }
        for ((plugin, entries) in named.groupBy { it.first }) {
            for ((_, key, value) in entries) {
                val option = plugin.options.pluginOptions.firstOrNull { it.optionName == key } ?: continue
                plugin.options.processOption(option, value, configuration)
            }
            configuration.add(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, plugin.registrar())
        }
    }
}
