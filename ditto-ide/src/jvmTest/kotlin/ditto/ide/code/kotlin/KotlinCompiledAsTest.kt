package ditto.ide.code.kotlin

import org.jetbrains.kotlin.diagnostics.Severity
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Code is read as its own build compiles it: each source set's `actual`s before the `expect`s they are for, in its own language version. */
class KotlinCompiledAsTest {
    private val jars = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
    private val stdlib = jars.first { it.name.matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }

    private fun errors(arguments: List<String>, sources: List<KotlinAnalysis.Source>, vararg libraries: File): List<String> =
        KotlinAnalysis(listOf(stdlib) + libraries, arguments = arguments).use { analysis ->
            analysis.checkModule(sources).first().filter { it.severity == Severity.ERROR }.map { it.name }
        }

    /** `linuxMain` over `nativeMain` over `commonMain`, of the module itself and of a project it uses: what only the `actual` declares is seen. */
    @Test
    fun anActualIsReadBeforeItsExpectThroughEveryLevel() {
        for (use in listOf(KotlinAnalysis.Module.Use.DEPENDENCY, KotlinAnalysis.Module.Use.DEPENDS_ON)) {
            val common = KotlinAnalysis.Module("commonMain", use)
            val native = KotlinAnalysis.Module("nativeMain", use, dependsOn = listOf(common))
            val linux = KotlinAnalysis.Module("linuxMain", use, dependsOn = listOf(native))
            val sources = listOf(
                KotlinAnalysis.Source("App.kt", "package app\n\nval told = lib.Crashes.tell(\"log\")\n"),
                KotlinAnalysis.Source("Crashes.kt", "package lib\n\nexpect object Crashes {\n    fun ended()\n}\n", common),
                KotlinAnalysis.Source("Crashes.native.kt", "package lib\n\nactual object Crashes {\n    actual fun ended() {}\n    fun tell(log: String): Int = log.length\n}\n", native),
                KotlinAnalysis.Source("Linux.kt", "package lib\n\nval onLinux = Crashes.tell(\"\")\n", linux),
            )
            assertEquals(emptyList(), errors(emptyList(), sources), "$use")
        }
    }

    /** A rule of a later language version is none of an earlier one's; one later than the compiler knows is read as its latest. */
    @Test
    fun codeIsReadInItsOwnLanguageVersion() {
        val source = listOf(KotlinAnalysis.Source("A.kt", "class Buffer {\n    val items: List<String>\n        field = mutableListOf()\n    fun add(item: String) { items.add(item) }\n}\n"))
        assertEquals(emptyList(), errors(listOf("-language-version", "9.0", "-api-version", "9.0"), source))
        val early = listOf("-language-version", "2.2", "-api-version", "2.2")
        val late = listOf("-language-version", "9.0", "-api-version", "9.0")
        assertEquals(false, errors(early, source).isEmpty())
        // A host's arguments come after the build's (KotlinColouring.hostArguments): the last of each counts.
        assertEquals(false, errors(late + early, source).isEmpty())
        assertEquals(emptyList(), errors(early + late, source))
    }

    /** A library's inline function is inlined into code for its Java version or a later one, not an earlier one, as the code's build says. */
    @Test
    fun codeIsCompiledForItsOwnJavaVersion() {
        val source = listOf(KotlinAnalysis.Source("A.kt", "val shown = ditto.ide.code.kotlin.inlined { 1 }\n"))
        val library = File(KotlinCompiledAsTest::class.java.protectionDomain.codeSource.location.toURI())
        assertEquals(emptyList(), errors(listOf("-jvm-target", "25"), source, library))
        assertEquals(listOf("INLINE_FROM_HIGHER_PLATFORM"), errors(listOf("-jvm-target", "1.8"), source, library))
    }

    /** Serialization's plugin, which has no options, gives a `@Serializable` class the `serializer()` its code names. */
    @Test
    fun aSerializableClassHasItsSerializer() {
        val serialization = jars.first { it.name.matches(Regex("""kotlinx-serialization-core-jvm-\d.*\.jar""")) }
        val source = listOf(KotlinAnalysis.Source("A.kt", "@kotlinx.serialization.Serializable\nclass Point(val x: Int)\n\nval written = Point.serializer().descriptor\n"))
        fun names(plugins: KotlinAnalysis.Plugins) = KotlinAnalysis(listOf(stdlib, serialization), compilerPlugins = plugins).use { analysis ->
            analysis.checkModule(source).first().filter { it.severity == Severity.ERROR }.map { it.name }
        }
        assertEquals(emptyList(), names(KotlinAnalysis.Plugins(listOf(jars.first { it.name.startsWith("kotlin-serialization-compiler-plugin") }), emptyList())))
        assertEquals(listOf("UNRESOLVED_REFERENCE"), names(KotlinAnalysis.Plugins.NONE))
    }
}

/** What [KotlinCompiledAsTest] inlines from this module's classes. */
inline fun inlined(made: () -> Int): Int = made()
