package ditto.ide

import com.isycat.editormodule.bridge.JvmBeside
import com.isycat.editormodule.services.ServiceFailure
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.code.LanguageFormatsCodec
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinAnalysesCodec
import ditto.ide.code.kotlin.OpenText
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
import kotlin.time.TimeSource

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
        deleteTree(dir)
    }

    private suspend fun deleteTree(path: FilePath) {
        if (Disk.isDirectory(path)) {
            for (entry in systemFiles.entries(path)) deleteTree(entry.path)
        }
        systemFiles.delete(path)
    }

    private fun writeFile(relative: String, content: String): FilePath = dir.resolve(relative).also { file ->
        file.parent?.let(Disk::makeDirectories)
        Disk.write(file, content)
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

    /**
     * Multi-module Kotlin Multiplatform graph (expect/actual, internal visibility across modules, cross-module
     * definition, completion, Find Usages, and edit invalidation): the native analysis library gives the exact same
     * answers as K2 on Java across all three desktop systems (CODE-49).
     */
    @Test
    fun multiModuleProjectAnswersMatchJavaAndInvalidateOnEdits() = runBlocking {
        val libraryPath = FilePath.of(made ?: return@runBlocking println("Not run: no library was given (-Pditto.ide.library=<file>)"))
        writeFile("settings.gradle.kts", "rootProject.name = \"multi\"\ninclude(\":core\", \":feature\", \":app\")\n")
        writeFile("core/build.gradle.kts", "plugins { kotlin(\"multiplatform\") }\nkotlin { jvm() }\n")
        writeFile("feature/build.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies { implementation(project(\":core\")) }\n")
        writeFile("app/build.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies { implementation(project(\":core\")); implementation(project(\":feature\")) }\n")

        val coreText = """
            package core

            expect fun platformTag(): String

            class Counter(val step: Int) {
                fun next(value: Int): Int = value + step
            }

            internal fun secretCode(): Int = 42
        """.trimIndent() + "\n"
        val coreJvmText = """
            package core

            actual fun platformTag(): String = "jvm"
        """.trimIndent() + "\n"
        val featureText = """
            package feature

            import core.Counter
            import core.platformTag

            class Formatter(private val counter: Counter) {
                fun label(n: Int): String = "${'$'}{platformTag()}:${'$'}{counter.next(n)}"
            }
        """.trimIndent() + "\n"
        val appText = """
            package app

            import core.Counter
            import core.secretCode
            import feature.Formatter

            fun runApp(): String {
                val fmt = Formatter(Counter(2))
                val bad = secretCode()
                return fmt.label(bad)
            }
        """.trimIndent() + "\n"

        val coreFile = writeFile("core/src/commonMain/kotlin/core/Core.kt", coreText)
        val coreJvmFile = writeFile("core/src/jvmMain/kotlin/core/CoreJvm.kt", coreJvmText)
        val featureFile = writeFile("feature/src/main/kotlin/feature/Feature.kt", featureText)
        val appFile = writeFile("app/src/main/kotlin/app/App.kt", appText)

        val appCleanText = appText.replace("import core.secretCode\n", "").replace("val bad = secretCode()", "val bad = 7")
        val appCompleteText = appCleanText.replace("return fmt.label(bad)", "return fmt.")
        val coreBrokenText = coreText.replace("fun next(value: Int): Int = value + step", "fun next(value: String): Int = value.length + step")

        data class Snapshot(
            val appProblems: List<String>,
            val appHints: List<String>,
            val coreProblems: List<String>,
            val coreJvmProblems: List<String>,
            val featureProblems: List<String>,
            val defFormatter: String?,
            val defCounter: String?,
            val defPlatformTag: String?,
            val completeHasLabel: Boolean,
            val counterUseFiles: Set<String>,
            val cleanAppProblems: List<String>,
            val brokenFeatureProblems: List<String>,
            val restoredFeatureProblems: List<String>,
        )

        suspend fun runAll(label: String, part: JvmPart): Snapshot {
            val started = TimeSource.Monotonic.markNow()
            val analyses = part.analyses()
            val appRes = analyses.colour(1, appFile.text, appText, dir.text, emptyList())
            val coreRes = analyses.colour(2, coreFile.text, coreText, dir.text, emptyList())
            val coreJvmRes = analyses.colour(3, coreJvmFile.text, coreJvmText, dir.text, emptyList())
            val featureRes = analyses.colour(4, featureFile.text, featureText, dir.text, emptyList())

            val defFormatter = analyses.definition(1, appFile.text, appText, appText.indexOf("Formatter("), dir.text, emptyList())?.file
            val defCounter = analyses.definition(1, appFile.text, appText, appText.indexOf("Counter("), dir.text, emptyList())?.file
            val defPlatformTag = analyses.definition(4, featureFile.text, featureText, featureText.indexOf("platformTag()"), dir.text, emptyList())?.file

            val dotOffset = appCompleteText.indexOf("fmt.") + "fmt.".length
            val offers = analyses.complete(appFile.text, appCompleteText, dotOffset, dotOffset, dir.text, emptyList())
            val uses = analyses.uses(coreFile.text, coreText, coreText.indexOf("Counter"), dir.text, emptyList(), exact = true, conventions = false)

            // In-body edit in app, then signature edit in core (invalidating feature), then restore.
            val editStarted = TimeSource.Monotonic.markNow()
            val cleanApp = analyses.colour(1, appFile.text, appCleanText, dir.text, emptyList())
            val brokenFeature = analyses.colour(4, featureFile.text, featureText, dir.text, listOf(OpenText(coreFile.text, coreBrokenText)))
            val restoredFeature = analyses.colour(4, featureFile.text, featureText, dir.text, listOf(OpenText(coreFile.text, coreText)))
            val editMs = editStarted.elapsedNow().inWholeMilliseconds
            val totalMs = started.elapsedNow().inWholeMilliseconds
            for (doc in 1L..4L) analyses.forget(doc)
            println("CODE-49 multi-module ($label): total ${totalMs} ms, 3 edit invalidations ${editMs} ms")
            return Snapshot(
                appProblems = appRes.problems.filter { it.error }.map { it.message },
                appHints = appRes.hints.map { "${it.offset}:${it.text}" },
                coreProblems = coreRes.problems.filter { it.error }.map { it.message },
                coreJvmProblems = coreJvmRes.problems.filter { it.error }.map { it.message },
                featureProblems = featureRes.problems.filter { it.error }.map { it.message },
                defFormatter = defFormatter,
                defCounter = defCounter,
                defPlatformTag = defPlatformTag,
                completeHasLabel = offers.any { it.text == "label" },
                counterUseFiles = uses?.byFile?.keys?.map { FilePath.of(it).name }?.toSet().orEmpty(),
                cleanAppProblems = cleanApp.problems.filter { it.error }.map { it.message },
                brokenFeatureProblems = brokenFeature.problems.filter { it.error }.map { it.message },
                restoredFeatureProblems = restoredFeature.problems.filter { it.error }.map { it.message },
            )
        }

        val nativePart = part(libraryPath)
        val nativeSnap = runAll("native", nativePart)
        assertEquals(true, nativePart.libraryAnswers, "multi-module graph answered natively without Java")

        val jvmPart = part(dir.resolve(AnalysisLibrary.FILE).also { Disk.write(it, "not a library") })
        val jvmSnap = runAll("jvm", jvmPart)
        assertEquals(false, jvmPart.libraryAnswers)

        assertEquals(jvmSnap, nativeSnap, "native K2 answers must match JVM K2 byte-for-byte across multi-module graph")
        assertTrue(nativeSnap.appProblems.isNotEmpty(), "internal secretCode() across modules must error: $nativeSnap")
        assertEquals(emptyList(), nativeSnap.coreProblems)
        assertEquals(emptyList(), nativeSnap.coreJvmProblems)
        assertEquals(emptyList(), nativeSnap.featureProblems)
        assertEquals(featureFile, nativeSnap.defFormatter?.let(FilePath::of))
        assertEquals(coreFile, nativeSnap.defCounter?.let(FilePath::of))
        assertTrue(nativeSnap.completeHasLabel, "completion after fmt. must offer label")
        assertTrue("Feature.kt" in nativeSnap.counterUseFiles && "App.kt" in nativeSnap.counterUseFiles, "Counter uses across modules: ${nativeSnap.counterUseFiles}")
        assertEquals(emptyList(), nativeSnap.cleanAppProblems)
        assertTrue(nativeSnap.brokenFeatureProblems.isNotEmpty(), "signature change in :core must invalidate :feature")
        assertEquals(emptyList(), nativeSnap.restoredFeatureProblems)
    }
}
