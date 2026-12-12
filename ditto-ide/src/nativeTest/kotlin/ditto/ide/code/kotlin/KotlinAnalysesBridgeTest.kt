package ditto.ide.code.kotlin

import com.isycat.editormodule.bridge.ModuleBridge
import com.isycat.editormodule.services.ServicePart
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import platform.posix.getenv
import toolkit.files.FilePath
import toolkit.files.systemFiles
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Kotlin's analysis as the native program has it: from the Kotlin compiler in a JVM the test starts inside itself through
 * the module bridge, its calls and answers crossing as messages (IDE-NATIVE-START-d).
 */
@OptIn(ExperimentalForeignApi::class)
class KotlinAnalysesBridgeTest {
    private val classPath = checkNotNull(getenv("DITTO_IDE_TEST_JVM_CLASS_PATH")?.toKString()) { "the build gives the JVM's class path" }.lines()
    private val preferences = checkNotNull(getenv("DITTO_IDE_TEST_PREFERENCES")?.toKString()) { "the build gives the tests' preferences" }

    // The process's one JVM starts with the options of the first bridge that needs it: the same in every test.
    private val analyses = ModuleBridge(
        options = listOf(
            "-Dtoolkit.product=dittocode", "-Dtoolkit.company=isycat", "-Ddittocode.preferences.home=$preferences",
            "-Dditto.ide.gradle.read=false", "-Djava.awt.headless=true",
        ),
    ).service(KotlinAnalysesCodec, ServicePart.Jvm(classPath, KotlinAnalysesCodec.IMPLEMENTATION))

    private val dir: FilePath = runBlocking { systemFiles.temporaryDirectory("kotlin-bridge") }

    @AfterTest
    fun cleanUp() = runBlocking {
        for (entry in systemFiles.entries(dir)) systemFiles.delete(entry.path)
        systemFiles.delete(dir)
    }

    @Test
    fun theCompilersProblemsColoursUsesAndCompletionCrossToTheNativeProgram() = runBlocking {
        val text = "package p\n\nclass Box(val size: Int)\n\nfun use(): Int {\n    val box = Box(3)\n    return box.size + missing\n}\n"
        val file = dir.resolve("A.kt")
        systemFiles.write(file, text.encodeToByteArray())
        val analysed = analyses.colour(1, file.text, text, dir.text, emptyList())
        assertEquals(listOf("Unresolved reference 'missing'."), analysed.problems.filter { it.error }.map { it.message })
        val missing = text.indexOf("missing")
        assertEquals(missing to missing + "missing".length, analysed.problems.first { it.error }.let { it.start to it.end })
        assertTrue(analysed.lines.lines.any { it != null && it.isNotEmpty() }, "the code is coloured")
        val uses = analyses.uses(file.text, text, text.indexOf("box ="), dir.text, emptyList(), exact = false, conventions = false)
        assertEquals("box", uses?.name)
        assertEquals(listOf(file to 2), uses?.byFile?.map { (path, ranges) -> FilePath.of(path) to ranges.size })
        val typed = text.replace("box.size + missing", "box.si")
        val at = typed.indexOf("box.si") + "box.si".length
        assertTrue("size" in analyses.complete(file.text, typed, at - 2, at, dir.text, emptyList()).map { it.text }, "size is offered")
        analyses.forget(1)
    }
}
