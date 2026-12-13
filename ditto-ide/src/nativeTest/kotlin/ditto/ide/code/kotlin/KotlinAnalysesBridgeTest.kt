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
 * Kotlin's analysis, the JVM's formatters and its parsers' folding as the native program has them: from the Kotlin compiler in a JVM the test starts inside itself through
 * the module bridge, its calls and answers crossing as messages (IDE-NATIVE-START-d).
 */
@OptIn(ExperimentalForeignApi::class)
class KotlinAnalysesBridgeTest {
    private val classPath = checkNotNull(getenv("DITTO_IDE_TEST_JVM_CLASS_PATH")?.toKString()) { "the build gives the JVM's class path" }.lines()
    private val preferences = checkNotNull(getenv("DITTO_IDE_TEST_PREFERENCES")?.toKString()) { "the build gives the tests' preferences" }

    // The process's one JVM starts with the options of the first bridge that needs it: the same in every test.
    private val bridge = ModuleBridge(
        options = listOf(
            "-Dtoolkit.product=dittocode", "-Dtoolkit.company=isycat", "-Ddittocode.preferences.home=$preferences",
            "-Dditto.ide.gradle.read=false", "-Djava.awt.headless=true",
        ),
    )
    private val analyses = bridge.service(KotlinAnalysesCodec, ServicePart.Jvm(classPath, KotlinAnalysesCodec.IMPLEMENTATION))
    private val folding = bridge.service(ditto.ide.code.LanguageFoldingCodec, ServicePart.Jvm(classPath, ditto.ide.code.LanguageFoldingCodec.IMPLEMENTATION))
    private val symbols = bridge.service(KotlinSymbolsCodec, ServicePart.Jvm(classPath, KotlinSymbolsCodec.IMPLEMENTATION))
    private val formats = bridge.service(ditto.ide.code.LanguageFormatsCodec, ServicePart.Jvm(classPath, ditto.ide.code.LanguageFormatsCodec.IMPLEMENTATION))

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

    @Test
    fun kotlinIsFormattedByKtlintInTheJvm() = runBlocking {
        val formatted = formats.format("kotlin", "fun  f( ) = 1\n", null, "    ")
        assertEquals("fun f() = 1\n" to null, formatted.text to formatted.reason)
        val broken = formats.format("kotlin", "fun f( = \n", null, "    ")
        assertEquals(null, broken.text)
        assertTrue(broken.reason.orEmpty().isNotEmpty(), "why it is left as it was")
    }

    @Test
    fun kotlinAndRustFoldAsTheJvmFindsThem() = runBlocking {
        val kotlin = "import a.B\nimport a.C\n\nfun f() {\n    g()\n}\n"
        assertTrue(folding.regions("kotlin", kotlin).any { kotlin.substring(it.start, it.end).startsWith("{") }, "the body folds")
        val rust = "fn f() {\n    g();\n}\n"
        assertEquals(1, folding.regions("rust", rust).size)
        assertEquals(emptyList(), folding.regions("plaintext", "a\nb"))
    }

    @Test
    fun goToSymbolFindsTheProjectsKotlinDeclarationsInTheJvm() = runBlocking {
        val dir = systemFiles.temporaryDirectory("symbols")
        val file = dir.resolve("A.kt")
        try {
            systemFiles.write(file, "package a\n\nclass Alpha {\n    fun beta() = 1\n}\n".encodeToByteArray())
            symbols.read(dir.text)
            symbols.next(dir.text, 0)
            val found = symbols.find(dir.text, "beta")
            assertEquals(listOf("beta"), found.map { it.name })
            assertEquals(KotlinSymbolKind.FUNCTION, found.single().kind)
            assertEquals("Alpha", found.single().container)
            assertEquals(3, found.single().line)
        } finally {
            systemFiles.delete(file)
            systemFiles.delete(dir)
        }
    }
}
