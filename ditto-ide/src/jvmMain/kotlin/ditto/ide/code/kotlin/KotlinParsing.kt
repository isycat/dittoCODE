package ditto.ide.code.kotlin

import org.jetbrains.kotlin.CoreEnvironmentDeprecation
import org.jetbrains.kotlin.K1Deprecation
import org.jetbrains.kotlin.cli.create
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
        val configuration = CompilerConfiguration.create(messageCollector = MessageCollector.NONE).apply {
            put(CommonConfigurationKeys.MODULE_NAME, "ditto-parse")
        }
        // The compiler's own environment, which its K2 pipeline makes too, though the class is named part of K1's API.
        @OptIn(K1Deprecation::class, CoreEnvironmentDeprecation::class)
        val environment = KotlinCoreEnvironment.createForProduction(Disposer.newDisposable("ditto Kotlin parsing"), configuration, EnvironmentConfigFiles.JVM_CONFIG_FILES)
        KtPsiFactory(environment.project, markGenerated = false)
    }

    /**
     * Makes the parser's compiler environment on the parsing thread once the program's first window has drawn
     * (toolkit.ui.FirstPicture), so the first Kotlin file opened is folded and read without waiting on it (some 0.7 s).
     * For a directory whose code is Kotlin: [ditto.ide.module.IdeDirectory] asks where the directory is a Gradle build.
     */
    fun prepare() {
        // Waited for off the parsing thread, so a file opened with the window is parsed at once, as before.
        Thread.ofPlatform().daemon().name("ditto-ide-kotlin-parse-prepare").start {
            toolkit.ui.FirstPicture.await()
            thread.execute { factory }
        }
    }

    /** [text] as the file [name] reads, worked out by [use] on the parsing thread, which holds the tree. */
    fun <T> parse(name: String, text: String, use: (KtFile) -> T): T = thread.submit<T> { use(factory.createFile(name, text)) }.get()
}
