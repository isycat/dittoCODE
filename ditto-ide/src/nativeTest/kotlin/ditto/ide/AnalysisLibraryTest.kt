package ditto.ide

import com.isycat.editormodule.bridge.JvmBeside
import com.isycat.editormodule.services.ServiceFailure
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.code.LanguageFormatsCodec
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinAnalysesCodec
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import platform.posix.getenv
import toolkit.files.FilePath
import toolkit.files.Product
import toolkit.files.programDirectory
import toolkit.files.systemFiles
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The analysis compiled natively, in the program's process, and Java in its place where it can't answer. */
@OptIn(ExperimentalForeignApi::class)
class AnalysisLibraryTest {
    private val classPath = checkNotNull(getenv("DITTO_IDE_TEST_JVM_CLASS_PATH")?.toKString()) { "the build gives the JVM's class path" }.lines()
    private val preferences = checkNotNull(getenv("DITTO_IDE_TEST_PREFERENCES")?.toKString()) { "the build gives the tests' preferences" }
    private val javaHome = checkNotNull(getenv("JAVA_HOME")?.toKString()) { "the build gives a Java" }

    /** The library as ditto-ide-kotlin-native makes it, where the build was given one (-Pditto.ide.library=<file>). */
    private val made = getenv("DITTO_IDE_TEST_LIBRARY")?.toKString()

    // As the other tests start the process' one JVM.
    private val options = listOf(
        "-Dtoolkit.product=dittocode", "-Dtoolkit.company=isycat", "-Ddittocode.preferences.home=$preferences",
        "-Dditto.ide.gradle.read=false", "-Djava.awt.headless=true",
    )
    private val app = checkNotNull(runBlocking { programDirectory() }).resolve("app")
    private val cfg = app.resolve("embedder.cfg")
    private val dir = runBlocking { systemFiles.temporaryDirectory("analysis-library") }

    @AfterTest
    fun cleanUp() = runBlocking {
        systemFiles.delete(cfg)
        systemFiles.delete(app)
        for (entry in systemFiles.entries(dir)) systemFiles.delete(entry.path)
        systemFiles.delete(dir)
    }

    private fun part(library: FilePath): JvmPart {
        Disk.makeDirectories(app)
        Disk.write(cfg, "[Application]\n" + classPath.joinToString("") { "app.classpath=$it\n" })
        Product.start("dittocode", "isycat")
        return JvmPart(JvmBeside("embedder", options), options + "-Djava.home=$javaHome", libraryFile = library)
    }

    private fun JvmPart.analyses(): KotlinAnalyses = assertNotNull(service(KotlinAnalysesCodec, KotlinAnalysesCodec.IMPLEMENTATION))

    private fun answers(part: JvmPart) = runBlocking {
        val analyses = part.analyses()
        val other = dir.resolve("Box.kt").also { Disk.write(it, "package p\n\nclass Box(val size: Int)\n") }
        val file = dir.resolve("A.kt")
        val text = "package p\n\nimport kotlin.math.max\nimport kotlin.math.min\n\nfun use(box: Box): Int = max(box.size, min(1, missing))\n"
        Disk.write(file, text)
        val analysed = analyses.colour(1, file.text, text, dir.text, emptyList())
        assertEquals(listOf("Unresolved reference 'missing'."), analysed.problems.filter { it.error }.map { it.message })
        assertEquals(other, analyses.definition(1, file.text, text, text.indexOf("Box)"), dir.text, emptyList())?.file?.let(FilePath::of))
        analyses.forget(1)
        val folded = assertNotNull(part.service(LanguageFoldingCodec, LanguageFoldingCodec.IMPLEMENTATION)).regions("kotlin", text).map { text.substring(it.start, it.end) }
        if (part.libraryAnswers) assertTrue(folded.any { "kotlin.math.max" in it && "kotlin.math.min" in it }, "the imports fold: $folded")
    }

    @Test
    fun javaAnswersWhereTheLibraryCannotBeLoaded() {
        val part = part(dir.resolve(AnalysisLibrary.FILE).also { Disk.write(it, "not a library") })
        answers(part)
        assertEquals(false, part.libraryAnswers)
    }

    @Test
    fun theLibraryAnswersWithNoJava() {
        val part = part(FilePath.of(made ?: return println("Not run: no library was given (-Pditto.ide.library=<file>)")))
        answers(part)
        val formatted = runBlocking { assertNotNull(part.service(LanguageFormatsCodec, LanguageFormatsCodec.IMPLEMENTATION)).format("kotlin", "fun a( )=1\n", null, "    ") }
        assertEquals("fun a() = 1\n", formatted.text, formatted.reason)
        assertEquals(true, part.libraryAnswers, "the library answered it all")
    }

    /** As a plugin's editor is: its documents were asked of the library, and no file of its opened. */
    @Test
    fun aServiceOnlyJavaHasIsAskedOfJavaBesideTheLibrary() {
        val part = part(FilePath.of(made ?: return println("Not run: no library was given (-Pditto.ide.library=<file>)")))
        val javas = assertNotNull(part.service(GradleRunnerCodec, GradleRunnerCodec.IMPLEMENTATION))
        val failure = assertFailsWith<ServiceFailure> { runBlocking { javas.run(ByteArray(0)) } }
        assertTrue("JvmGradleRunner" in failure.detail, "nothing to run is what Java's own service was asked: ${failure.detail}")
        answers(part)
        assertEquals(true, part.libraryAnswers, "Kotlin is still the library's")
    }
}
