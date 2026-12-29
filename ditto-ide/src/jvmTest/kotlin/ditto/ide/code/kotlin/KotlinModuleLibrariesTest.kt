package ditto.ide.code.kotlin

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The libraries of the modules an analysed module compiles against: read in one session with the analysis' own, however
 * many modules with classpaths of their own it has (each its own session read the same libraries again: IDE-89), while
 * the analysed module's code sees its own classpath alone.
 */
class KotlinModuleLibrariesTest {
    private val jars = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
    private val stdlib = jars.first { it.name.matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }
    private val coroutines = jars.first { it.name.matches(Regex("""kotlinx-coroutines-core-jvm-\d.*\.jar""")) }
    private val annotations = jars.first { it.name.matches(Regex("""annotations-\d.*\.jar""")) }

    @Test
    fun modulesShareOneLibrarySession() {
        KotlinAnalysis(listOf(stdlib, coroutines, annotations), moduleClasspath = listOf(stdlib)).use { analysis ->
            // Three projects, each with a classpath of its own.
            val modules = listOf(listOf(stdlib, coroutines, annotations), listOf(coroutines), listOf(stdlib, annotations)).mapIndexed { i, classpath ->
                KotlinAnalysis.Module("p$i", KotlinAnalysis.Module.Use.DEPENDENCY, classpath = classpath)
            }
            val sources = listOf(
                KotlinAnalysis.Source("App.kt", "package app\n\nval job = p0.job()\nval unseen: kotlinx.coroutines.Job? = null\n"),
            ) + modules.mapIndexed { i, module ->
                KotlinAnalysis.Source("P$i.kt", "package p$i\n\nfun job(): kotlinx.coroutines.Job? = null\n", module)
            }
            val errors = analysis.checkModule(sources).first().filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }
            // The module's code resolves its library; the analysed module's does not see it, and, as the compiler says,
            // cannot use what the module's function gives.
            assertEquals(listOf("MISSING_DEPENDENCY_CLASS", "UNRESOLVED_REFERENCE"), errors.map { it.name }, errors.joinToString { it.message })
            // The analysis' libraries and the analysed module's own: no more for the three projects (one each before).
            assertEquals(2, analysis.librarySessions)
        }
    }

    @Test
    fun singleModuleDefersFullClasspathLibrarySessionUntilOtherModulesNeedIt() {
        KotlinAnalysis(listOf(stdlib, coroutines, annotations), moduleClasspath = listOf(stdlib)).use { analysis ->
            val target = KotlinAnalysis.Source("App.kt", "package app\n\nfun greet(name: String) = name.length\n")
            val peer = KotlinAnalysis.Source("Peer.kt", "package app\n\nval answer = greet(\"hi\")\n")
            val resolved = analysis.analyse(target, listOf(peer))!!
            assertEquals(emptyList(), resolved.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR })
            // Only the analysed module's own classpath session was needed; the wider dependent/dependency session stays unbuilt.
            assertEquals(1, analysis.librarySessions)
            val dependent = KotlinAnalysis.Module("dep", KotlinAnalysis.Module.Use.DEPENDENT, dependencies = listOf(KotlinAnalysis.Module.OWN), classpath = listOf(stdlib, coroutines))
            val sources = listOf(target, peer, KotlinAnalysis.Source("Use.kt", "package dep\n\nval n = app.greet(\"x\")\n", dependent))
            assertEquals(3, analysis.analyseModule(sources).size)
            assertEquals(2, analysis.librarySessions)
        }
    }

    private fun errors(vararg sources: KotlinAnalysis.Source, analyse: KotlinAnalysis.(List<KotlinAnalysis.Source>) -> List<KotlinAnalysis.Diagnostic>) =
        KotlinAnalysis(listOf(stdlib)).use { it.analyse(sources.toList()) }
            .filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { "${it.name}: ${it.message}" }

    /** A module that uses a project sees what the project's platform code depends on (its `commonMain`), in its own declarations' types. */
    @Test
    fun aUsedModuleSeesTheCommonCodeOfWhatItUses() {
        val common = KotlinAnalysis.Module("kool:commonMain", KotlinAnalysis.Module.Use.DEPENDENCY)
        val jvm = KotlinAnalysis.Module("kool:jvmMain", KotlinAnalysis.Module.Use.DEPENDENCY, dependsOn = listOf(common))
        val view = KotlinAnalysis.Module("render:commonMain", KotlinAnalysis.Module.Use.DEPENDS_ON, dependencies = listOf(jvm))
        val sources = arrayOf(
            KotlinAnalysis.Source("Held.kt", "package render\n\nfun names(view: View) = view.roots.map { it.name.length }\n"),
            KotlinAnalysis.Source("View.kt", "package render\n\nclass View {\n    val roots: List<kool.Node> = emptyList()\n}\n", view),
            KotlinAnalysis.Source("Node.kt", "package kool\n\nclass Node(val name: String)\n", common),
            KotlinAnalysis.Source("Desktop.kt", "package kool\n\nfun desktop(): Node? = null\n", jvm),
        )
        assertEquals(emptyList(), errors(*sources) { checkModule(it).first() })
    }

    /** A project only a used one uses is not seen: a name of a library's it has too is the library's, for the code that does not use it. */
    @Test
    fun aModuleOnlyAnotherUsesIsNotSeen() {
        val copy = KotlinAnalysis.Module("copy", KotlinAnalysis.Module.Use.DEPENDENCY, seen = false)
        val runtime = KotlinAnalysis.Module("runtime", KotlinAnalysis.Module.Use.DEPENDENCY, dependencies = listOf(copy))
        val sources = arrayOf(
            KotlinAnalysis.Source("App.kt", "package app\n\nval words = kotlin.text.Regex(\" \").split(runtime.said())\n"),
            KotlinAnalysis.Source("Runtime.kt", "package runtime\n\nfun said() = kotlin.text.Regex(\"a\").own()\n", runtime),
            KotlinAnalysis.Source("Regex.kt", "package kotlin.text\n\nclass Regex(val pattern: String) {\n    fun own() = pattern\n}\n", copy),
        )
        assertEquals(emptyList(), errors(*sources) { checkModule(it).first() })
    }

    /** Of a module only used, the code in braces is not held, and its declarations stay where they are; asked for its bodies, it is whole. */
    @Test
    fun aUsedModulesBodiesAreHeldWhereAskedFor() {
        val used = KotlinAnalysis.Module("used", KotlinAnalysis.Module.Use.DEPENDENCY)
        val text = """
            package used

            import kotlin.contracts.*

            class Held(val count: Int) {
                init { println("made") }
                constructor() : this(1) { println("one") }
                val half: Int get() { return count / 2 }
                fun twice(): Int {
                    return count + count
                }
                fun thrice() = count * 3
            }

            @OptIn(ExperimentalContracts::class)
            fun present(value: Any?): Boolean {
                contract { returns(true) implies (value != null) }
                return value != null
            }

            val last = Held().thrice()
        """.trimIndent()
        val sources = listOf(
            KotlinAnalysis.Source("App.kt", "package app\n\nfun sum(word: String?): Int = if (used.present(word)) word.length + used.last + used.Held().twice() else used.Held(2).half\n"),
            KotlinAnalysis.Source("Held.kt", text, used),
        )
        KotlinAnalysis(listOf(stdlib)).use { analysis ->
            assertEquals(emptyList(), analysis.checkModule(sources).first().map { "${it.name}: ${it.message}" })
            val held = analysis.analyse(sources[0], sources.drop(1))!!.others.single().text
            assertEquals(listOf("made", "one", "count / 2", "count + count").associateWith { false }, listOf("made", "one", "count / 2", "count + count").associateWith { it in held })
            assertEquals(text.lines().map { it.length }, held.lines().map { it.length })
            assertEquals(text.indexOf("val last"), held.indexOf("val last"))
            assertEquals(text, analysis.analyseModule(sources)[1].file.text)
        }
    }

    /** An override is checked against the type its overridden member's code leaves out, of another module or file, in an object's code too. */
    @Test
    fun anOverridesTypeIsCheckedAgainstOneLeftOut() {
        val common = KotlinAnalysis.Module("commonMain", KotlinAnalysis.Module.Use.DEPENDS_ON)
        val sources = { module: KotlinAnalysis.Module? ->
            arrayOf(
                KotlinAnalysis.Source("Desktop.kt", "class Desktop : Placed {\n    override fun act() = println()\n}\n\nfun made() = object : Placed {\n    override fun act() = Unit\n}\n"),
                KotlinAnalysis.Source("Files.kt", "interface Files {\n    fun act() = Unit\n}\n\ninterface Placed : Files\n", module),
            )
        }
        for (module in listOf(common, null)) {
            assertEquals(emptyList(), errors(*sources(module)) { checkModule(it).first() })
            assertEquals(emptyList(), errors(*sources(module)) { analyse(it.first(), it.drop(1))!!.diagnostics })
        }
    }
}
