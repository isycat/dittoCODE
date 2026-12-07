package ditto.ide.code.kotlin

import org.jetbrains.kotlin.K1Deprecation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtPsiFactory
import java.util.concurrent.Executors

/**
 * Kotlin read into its syntax tree alone, as IntelliJ's "dumb aware" features read it (folding, structure): no
 * classpath, no resolution, so a file reads in a few milliseconds, never waiting on an analysis. One environment, made
 * the first time it is asked for, on its own thread, which every parse runs on.
 */
object KotlinParsing {
    private val thread = Executors.newSingleThreadExecutor { task -> Thread(task, "ditto-ide-kotlin-parse").apply { isDaemon = true } }

    private val factory: KtPsiFactory by lazy {
        val configuration = CompilerConfiguration().apply {
            put(CommonConfigurationKeys.MODULE_NAME, "moonshine-parse")
            put(CommonConfigurationKeys.MESSAGE_COLLECTOR_KEY, MessageCollector.NONE)
        }
        // The compiler's own environment, which its K2 pipeline makes too, though the class is named part of K1's API.
        @OptIn(K1Deprecation::class)
        val environment = KotlinCoreEnvironment.createForProduction(Disposer.newDisposable("moonshine Kotlin parsing"), configuration, EnvironmentConfigFiles.JVM_CONFIG_FILES)
        KtPsiFactory(environment.project, markGenerated = false)
    }

    /** [text] as the file [name] reads, worked out by [use] on the parsing thread, which holds the tree. */
    fun <T> parse(name: String, text: String, use: (KtFile) -> T): T = thread.submit<T> { use(factory.createFile(name, text)) }.get()
}
