package ditto.ide.code

import androidx.compose.runtime.snapshots.Snapshot
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.GivenSources
import ditto.ide.ProjectFindState
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinDialect
import ditto.ide.code.kotlin.KotlinFollow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A language of declarations in Kotlin's grammar, whose files are compiled with the sources its host names. */
class TestShaders : KotlinDialect {
    override val extensions: List<String> = listOf("testshader")
    override fun loneModule(target: Path): List<Path> = module()

    companion object {
        @Volatile
        var module: () -> List<Path> = { emptyList() }
    }
}

/** Kotlin analysed with sources a program gives from its memory ([GivenSources]), and one of them opened. */
class GivenSourcesAnalysisTest {
    private val dir = Files.createTempDirectory("ditto-given").toRealPath()
    private val library = "package engine\n\n/** A light. */\nclass Light(val colour: Int) {\n    fun warm(): Int = colour\n}\n"
    private val text = "package game\n\nimport engine.Light\n\nfun shade(light: Light): Int = light.warm()\n"
    private val file = dir.resolve("Glow.testshader").also { it.writeText(text) }

    @AfterTest
    fun cleanUp() {
        TestShaders.module = { emptyList() }
        GivenSources.give("engine", emptyMap())
        dir.toFile().deleteRecursively()
    }

    private fun give(text: String): FilePath {
        val source = GivenSources.give("engine", mapOf("shaders/Light.testshader" to text)).resolve("shaders/Light.testshader")
        TestShaders.module = { listOf(source.path) }
        return source
    }

    @Test
    fun definitionsCompletionAndProblemsComeFromMemoryAndFollowItsChanges() = runBlocking {
        val source = give(library)
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        val document = KotlinFollow.newDocument()
        val errors = ArrayList<Boolean>()
        val following = launch { KotlinFollow.follow(editor, document, file.filePath, null, { emptyList() }, failed = { throw it }, problems = { found -> errors += found.any { it.error } }) }
        try {
            awaitThat("the analysis", step = { Snapshot.sendApplyNotifications() }) { errors.size == 1 }
            assertEquals(false, errors.single(), "its names are found")
            val warm = assertNotNull(KotlinColouring.definition(document, file, text, text.indexOf("warm"), null, emptyMap()))
            assertEquals(source, warm.file.filePath)
            assertEquals(library.indexOf("warm"), warm.offset)
            val at = text.indexOf("warm")
            val offers = KotlinColouring.complete(file, text, at, at + 2, null, emptyMap())
            assertTrue(offers.any { it.text.startsWith("warm") }, "${offers.map { it.text }}")

            give(library.replace("warm", "cold"))
            awaitThat("the analysis with the changed source", step = { Snapshot.sendApplyNotifications() }) { errors.size == 2 }
            assertTrue(errors.last(), "warm is gone")
            assertTrue(!Files.exists(source.path) && dir.toFile().list()!!.toList() == listOf("Glow.testshader"), "nothing is written")
        } finally {
            following.cancel()
            KotlinColouring.forget(document)
        }
    }

    @Test
    fun aGivenSourceOpensReadOnlyUnderItsNameAndStaysAsItIsTakenBack() = runBlocking {
        val source = give(library)
        val lost = ArrayList<CodeDocument>()
        CodeDocuments(object : CodeHost {
            override val root: FilePath get() = dir.filePath
            override val sourceDirectory: FilePath? get() = null
            override val log: CodeLog = object : CodeLog {
                override fun info(message: String) = Unit
                override fun warning(message: String) = Unit
                override fun error(message: String, failure: Throwable?) = Unit
            }
            override fun show(document: CodeDocument) = Unit
            override fun missing(document: CodeDocument) { lost += document }
            override val projectFind: ProjectFindState = ProjectFindState({ dir.filePath }, { emptyMap() }, { null })
        }).use { documents ->
            val document = assertNotNull(documents.openFile(source, readOnly = false))
            assertTrue(document.readOnly)
            assertEquals("engine/shaders/Light.testshader", document.path)
            assertEquals(library, document.text)
            GivenSources.give("engine", emptyMap())
            // Longer than a file has to be gone before its document is told.
            kotlinx.coroutines.delay(5_000)
            assertEquals(library, document.text)
            assertTrue(!document.missing && lost.isEmpty(), "no other program deleted it")
        }
    }
}
