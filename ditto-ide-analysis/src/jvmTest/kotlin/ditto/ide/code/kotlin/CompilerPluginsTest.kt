package ditto.ide.code.kotlin

import ditto.ide.gradle.GradleModel
import org.jetbrains.kotlin.compiler.plugin.AbstractCliOption
import org.jetbrains.kotlin.compiler.plugin.CliOption
import org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.compiler.plugin.registerExtension
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey
import org.jetbrains.kotlin.descriptors.Modality
import org.jetbrains.kotlin.diagnostics.Severity
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.copy
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationStatus
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.fir.extensions.FirStatusTransformerExtension
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Code is analysed with the compiler plugins its build compiles it with, whichever they are, and what can't be run is said ([CompilerPlugins]). */
@OptIn(ExperimentalCompilerApi::class)
class CompilerPluginsTest {
    /** Kotlin's standard library and Compose's runtime, where this test has them. */
    private val libraries = listOf(Unit::class, androidx.compose.runtime.Composable::class).map { File(it.java.protectionDomain.codeSource.location.toURI()) }
    private val directory = Files.createTempDirectory("ditto-compiler-plugins").toFile()

    /** Compose's plugin as a build of an older Kotlin than the analysis' gives it. */
    private val compose = KotlinAnalysis.Plugins(listOf(File(System.getProperty("ditto.ide.composePlugin"))), listOf("androidx.compose.compiler.plugins.kotlin:sourceInformation=true"))

    @AfterTest
    fun end() { directory.deleteRecursively() }

    private fun errors(plugins: KotlinAnalysis.Plugins, vararg sources: KotlinAnalysis.Source): List<String> =
        KotlinAnalysis(libraries, compilerPlugins = plugins).use { analysis ->
            analysis.checkModule(sources.toList()).flatten().filter { it.severity == Severity.ERROR }.map { it.name }
        }

    /** A jar naming [registrar], and this file's [Opening] plugin's classes in it. */
    private fun plugin(name: String, registrar: String = OpeningRegistrar::class.java.name): File = directory.resolve(name).also { jar ->
        ZipOutputStream(jar.outputStream()).use { zip ->
            fun entry(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes) }
            entry("META-INF/services/${CompilerPluginRegistrar::class.java.name}", registrar.toByteArray())
            entry("META-INF/services/${CommandLineProcessor::class.java.name}", OpeningOptions::class.java.name.toByteArray())
            for (each in listOf(OpeningRegistrar::class, OpeningOptions::class, Opening::class)) {
                val path = each.java.name.replace('.', '/') + ".class"
                entry(path, each.java.classLoader.getResourceAsStream(path)!!.readBytes())
            }
        }
    }

    private fun model(vararg plugins: File, options: List<String> = emptyList()) = GradleModel(
        "/game", "", emptyList(), emptyList(),
        listOf(
            GradleModel.SourceSet(
                ":main", ":", false, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "/game", options,
                pluginClasspath = plugins.map { it.path },
            ),
        ),
        emptyList(),
    )

    /** Compose's own errors, by its plugin, given as built for another Kotlin than the analysis'. */
    @Test
    fun composeSaysWhatItsCompilerDoes() {
        val right = "import androidx.compose.runtime.Composable\n\n@Composable\nfun Label(text: String) {}\n\n@Composable\nfun Box(content: @Composable () -> Unit) { content() }\n\n@Composable\nfun Page() { Box { Label(\"a\") } }\n"
        assertEquals(emptyList(), errors(compose, KotlinAnalysis.Source("A.kt", right)))
        val wrong = KotlinAnalysis.Source("A.kt", "$right\nfun plain() { Label(\"b\") }\n")
        assertEquals(listOf("COMPOSABLE_EXPECTED", "COMPOSABLE_INVOCATION"), errors(compose, wrong).sorted())
        assertEquals(emptyList(), errors(KotlinAnalysis.Plugins.NONE, wrong))
    }

    /** Composables of another module, used by code compiled with Compose's plugin and by code compiled without. */
    @Test
    fun aModuleIsReadWithItsOwnPlugins() {
        val ui = KotlinAnalysis.Module("ui", KotlinAnalysis.Module.Use.DEPENDENCY, compilerPlugins = compose)
        val box = KotlinAnalysis.Source("Box.kt", "package ui\n\nimport androidx.compose.runtime.Composable\n\nclass Style(val content: @Composable () -> Unit)\n\n@Composable\nfun Box(content: @Composable () -> Unit) { content() }\n", ui)
        assertEquals(emptyList(), errors(compose, KotlinAnalysis.Source("A.kt", "import androidx.compose.runtime.Composable\n\n@Composable\nfun Page() { ui.Box { ui.Box {} } }\n\nval style = ui.Style { ui.Box {} }\n"), box))
        assertEquals(emptyList(), errors(KotlinAnalysis.Plugins.NONE, KotlinAnalysis.Source("A.kt", "val style = ui.Style {}\nval content: () -> Unit = style.content\n"), box))
        // What a plugin makes of a module's classes is so for the code that uses them, whose own it leaves as they are.
        val opened = KotlinAnalysis.Module("opened", KotlinAnalysis.Module.Use.DEPENDENCY, compilerPlugins = KotlinAnalysis.Plugins(listOf(plugin("opening.jar")), listOf("$OPENING:name=Base")))
        val base = KotlinAnalysis.Source("Base.kt", "package opened\n\nclass Base\n", opened)
        assertEquals(emptyList(), errors(compose, KotlinAnalysis.Source("A.kt", "class Page : opened.Base()\n"), base))
        assertEquals(listOf("FINAL_SUPERTYPE"), errors(compose, KotlinAnalysis.Source("A.kt", "class Base\n\nclass Page : Base()\n"), base))
    }

    /** A plugin dittoCODE has never heard of runs as built, with its build's options. */
    @Test
    fun anyPluginRunsWithItsOptions() {
        val source = KotlinAnalysis.Source("A.kt", "class Base\n\nclass Page : Base()\n")
        val jar = plugin("opening.jar")
        fun with(name: String) = CompilerPlugins.of(model(jar, options = listOf("$OPENING:name=$name")).sourceSets.single())
        assertEquals(emptyList(), errors(with("Base"), source))
        assertEquals(listOf("FINAL_SUPERTYPE"), errors(with("Other"), source))
    }

    /** One that does not load is left out and said, the others still run; so is one whose code fails as it runs. */
    @Test
    fun aPluginThatCannotRunIsSaid() {
        val source = KotlinAnalysis.Source("A.kt", "class Base\n\nclass Page : Base()\n")
        val broken = plugin("broken.jar", "acme.NoSuchRegistrar")
        val sound = plugin("sound.jar")
        val model = model(broken, sound, options = listOf("$OPENING:name=Base"))
        val left = CompilerPlugins.of(model.sourceSets.single())
        assertEquals(listOf(sound), left.classpath)
        assertEquals(emptyList(), errors(left, source))
        val said = assertNotNull(CompilerPlugins.leftOutOf(model))
        assertContains(said, "broken.jar")
        assertContains(said, "acme.NoSuchRegistrar")
        assertNull(CompilerPlugins.leftOutOf(model(sound)))

        val failing = plugin("failing.jar")
        val failingModel = model(failing, options = listOf("$OPENING:name=$FAILS"))
        val plugins = CompilerPlugins.of(failingModel.sourceSets.single())
        assertEquals(listOf(failing), plugins.classpath)
        KotlinAnalysis(libraries, compilerPlugins = plugins).use { analysis ->
            val failure = assertFails { analysis.checkModule(listOf(source)) }
            assertTrue(analysis.leaveOutFailed(failure), "$failure")
        }
        assertEquals(KotlinAnalysis.Plugins.NONE, CompilerPlugins.of(failingModel.sourceSets.single()))
        assertContains(assertNotNull(CompilerPlugins.leftOutOf(failingModel)), "failing.jar")
    }
}

private const val OPENING = "acme.opening"

/** The name that makes [Opening] fail as a plugin built for another compiler does. */
private const val FAILS = "Fails"
private val NAME = CompilerConfigurationKey<String>("the class to open")

@OptIn(ExperimentalCompilerApi::class)
class OpeningOptions : CommandLineProcessor {
    override val pluginId = OPENING
    override val pluginOptions = listOf(CliOption("name", "<name>", "the class to open"))
    override fun processOption(option: AbstractCliOption, value: String, configuration: CompilerConfiguration) = configuration.put(NAME, value)
}

@OptIn(ExperimentalCompilerApi::class)
class OpeningRegistrar : CompilerPluginRegistrar() {
    override val pluginId = OPENING
    override val supportsK2 = true

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        val name = configuration.get(NAME)!!
        FirExtensionRegistrar.registerExtension(object : FirExtensionRegistrar() {
            override fun ExtensionRegistrarContext.configurePlugin() { +{ session: FirSession -> Opening(session, name) } }
        })
    }
}

/** Makes the classes of the name [open] open. */
class Opening(session: FirSession, private val open: String) : FirStatusTransformerExtension(session) {
    override fun needTransformStatus(declaration: FirDeclaration): Boolean {
        if (open == FAILS) throw NoSuchMethodError("org.jetbrains.kotlin.fir.FirSession.gone()")
        return declaration is FirRegularClass && declaration.name.asString() == open
    }

    override fun transformStatus(status: FirDeclarationStatus, declaration: FirDeclaration): FirDeclarationStatus = status.copy(modality = Modality.OPEN)
}
