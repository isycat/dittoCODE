package ditto.ide

import com.isycat.editormodule.bridge.JvmBeside
import ditto.ide.code.kotlin.kotlinAnalyses
import ditto.ide.code.languages.LanguageParsers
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The JVM a program that embeds the editor gives it: carried beside the test under a launcher's name of its own, as jpackage lays it out. */
@OptIn(ExperimentalForeignApi::class)
class JvmPartTest {
    private val classPath = checkNotNull(getenv("DITTO_IDE_TEST_JVM_CLASS_PATH")?.toKString()) { "the build gives the JVM's class path" }.lines()
    private val preferences = checkNotNull(getenv("DITTO_IDE_TEST_PREFERENCES")?.toKString()) { "the build gives the tests' preferences" }

    // A process has one JVM, started with the first options: those of KotlinAnalysesBridgeTest.
    private val options = listOf(
        "-Dtoolkit.product=dittocode", "-Dtoolkit.company=isycat", "-Ddittocode.preferences.home=$preferences",
        "-Dditto.ide.gradle.read=false", "-Djava.awt.headless=true",
    )
    private val own = jvmPart
    private val app = checkNotNull(runBlocking { programDirectory() }).resolve("app")
    private val cfg = app.resolve("embedder.cfg")
    private val dir = runBlocking { systemFiles.temporaryDirectory("jvm-part") }

    @AfterTest
    fun cleanUp() {
        jvmPart = own
        runBlocking {
            systemFiles.delete(cfg)
            systemFiles.delete(app)
            for (entry in systemFiles.entries(dir)) systemFiles.delete(entry.path)
            systemFiles.delete(dir)
        }
    }

    /** Why a build could not be read is asked of every directory opened: one in no build starts no JVM, which takes hundreds of megabytes. */
    @Test
    fun aDirectoryInNoBuildStartsNoJvm() {
        Disk.makeDirectories(app)
        Disk.write(cfg, "[Application]\napp.classpath=none.jar\n")
        jvmPart = JvmPart(JvmBeside("embedder"))
        assertTrue(jvmPart.carried)
        assertNull(ditto.ide.gradle.ProjectBuilds.failureOf(dir))
        // What it would ask is asked on another thread.
        runBlocking { kotlinx.coroutines.delay(300) }
        assertFalse(jvmPart.asked)
    }

    @Test
    fun theProgramsOwnJvmAnswersForKotlin() {
        Disk.makeDirectories(app)
        Disk.write(cfg, "[Application]\n" + classPath.joinToString("") { "app.classpath=$it\n" } + "\n[JavaOptions]\njava-options=-Dditto.ide.embedded=yes\n")
        assertNull(kotlinAnalyses, "a test's program carries no JVM of the editor's own")
        assertNull(LanguageParsers.kotlinFolding)

        // As a program names itself first thing: the JVM is told it.
        Product.start("dittocode", "isycat")
        val jvm = JvmBeside("embedder", options)
        configureEditorRuntime(jvm)
        assertEquals("yes", Disk.property("ditto.ide.embedded"), "the editor's settings are its launcher's")
        assertEquals(classPath.distinct(), jvmProgramClassPath())

        val analyses = assertNotNull(kotlinAnalyses)
        val other = dir.resolve("Box.kt").also { Disk.write(it, "package p\n\nclass Box(val size: Int)\n") }
        val file = dir.resolve("A.kt")
        val text = "package p\n\nimport kotlin.math.max\nimport kotlin.math.min\n\nfun use(box: Box): Int = max(box.size, min(1, missing))\n"
        Disk.write(file, text)
        runBlocking {
            val analysed = analyses.colour(1, file.text, text, dir.text, emptyList())
            assertEquals(listOf("Unresolved reference 'missing'."), analysed.problems.filter { it.error }.map { it.message })
            // The JVM names files its system's way, with backslashes on Windows: the same file all the same.
            assertEquals(other, analyses.definition(1, file.text, text, text.indexOf("Box)"), dir.text, emptyList())?.file?.let(FilePath::of))
            assertEquals("Box", analyses.uses(file.text, text, text.indexOf("Box)"), dir.text, emptyList(), exact = false, conventions = false)?.name)
            val typed = text.replace("max(box.size, min(1, missing))", "box.si")
            val at = typed.indexOf("box.si") + "box.si".length
            assertTrue("size" in analyses.complete(file.text, typed, at - 2, at, dir.text, emptyList()).map { it.text }, "size is offered")
            analyses.forget(1)
        }
        val folded = assertNotNull(LanguageParsers.kotlinFolding).regions(text).map { text.substring(it.start, it.end) }
        assertTrue(folded.any { "kotlin.math.max" in it && "kotlin.math.min" in it }, "the imports fold: $folded")

        // What answers already goes on answering: another JVM is refused, not silently left unused.
        assertFailsWith<IllegalStateException> { configureEditorRuntime(JvmBeside("embedder")) }
    }
}
