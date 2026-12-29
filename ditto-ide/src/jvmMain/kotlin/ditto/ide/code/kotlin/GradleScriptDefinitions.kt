package ditto.ide.code.kotlin

import org.jetbrains.kotlin.assignment.plugin.AssignmentComponentRegistrar
import org.jetbrains.kotlin.assignment.plugin.AssignmentConfigurationKeys
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.samWithReceiver.SamWithReceiverComponentRegistrar
import org.jetbrains.kotlin.samWithReceiver.SamWithReceiverConfigurationKeys
import org.jetbrains.kotlin.scripting.configuration.ScriptingConfigurationKeys
import org.jetbrains.kotlin.scripting.definitions.ScriptDefinition
import kotlin.script.experimental.api.KotlinType
import kotlin.script.experimental.api.ScriptCompilationConfiguration
import kotlin.script.experimental.api.ScriptEvaluationConfiguration
import kotlin.script.experimental.api.baseClass
import kotlin.script.experimental.api.defaultImports
import kotlin.script.experimental.api.fileExtension
import kotlin.script.experimental.api.filePathPattern
import kotlin.script.experimental.api.implicitReceivers
import kotlin.script.experimental.jvm.defaultJvmScriptingHostConfiguration

/**
 * Gradle's Kotlin DSL scripts as Gradle compiles them (its `KotlinProjectScriptTemplate`, `KotlinSettingsScriptTemplate`
 * and `KotlinGradleScriptTemplate`, by the same file patterns): each kind's template as the script's base class and
 * its target (the project, the settings, Gradle) as its implicit receiver, the Kotlin DSL's imports, and the two
 * compiler plugins Gradle turns on for them: SAM-with-receiver for `Action`s (`repositories { mavenCentral() }`) and
 * assignment for `Property`s (`version = "1"`). The templates are read from the script's classpath, which Gradle gives.
 */
internal object GradleScriptDefinitions {
    @OptIn(ExperimentalCompilerApi::class)
    fun configure(configuration: CompilerConfiguration, imports: List<String>) {
        configuration.put(ScriptingConfigurationKeys.SCRIPT_DEFINITIONS, KINDS.map { (pattern, template, receiver) -> definition(pattern, template, receiver, imports) })
        configuration.put(SamWithReceiverConfigurationKeys.SAM_WITH_RECEIVER_ANNOTATION, listOf("org.gradle.api.HasImplicitReceiver"))
        configuration.add(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, SamWithReceiverComponentRegistrar())
        configuration.put(AssignmentConfigurationKeys.ASSIGNMENT_ANNOTATION, listOf("org.gradle.api.SupportsKotlinAssignmentOverloading"))
        configuration.add(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, AssignmentComponentRegistrar())
    }

    private fun definition(pattern: String, template: String, receiver: String, imports: List<String>): ScriptDefinition {
        val compilation = ScriptCompilationConfiguration {
            fileExtension("gradle.kts")
            filePathPattern(pattern)
            baseClass(KotlinType(template))
            implicitReceivers(KotlinType(receiver))
            defaultImports(imports)
        }
        return ScriptDefinition.FromConfigurations(defaultJvmScriptingHostConfiguration, compilation, ScriptEvaluationConfiguration())
    }

    /** Each kind of script: Gradle's pattern for its file, its template, and its target. */
    private val KINDS = listOf(
        Triple("""(?:.+\.)?settings\.gradle\.kts""", "org.gradle.kotlin.dsl.KotlinSettingsScriptTemplate", "org.gradle.api.initialization.Settings"),
        Triple("""(?:.+\.)?init\.gradle\.kts""", "org.gradle.kotlin.dsl.KotlinGradleScriptTemplate", "org.gradle.api.invocation.Gradle"),
        Triple(""".+(?<!(^|\.)(init|settings))\.gradle\.kts""", "org.gradle.kotlin.dsl.KotlinProjectScriptTemplate", "org.gradle.api.Project"),
    )
}
