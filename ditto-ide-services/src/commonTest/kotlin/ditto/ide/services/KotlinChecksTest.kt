package ditto.ide.services

import com.isycat.editormodule.bridge.ModuleBridge
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.systemFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.measureTime

/**
 * Kotlin checked through the module bridge, the same in every runtime: in the JVM the part is made beside the test and
 * called directly; in a native program it runs in a JVM the program starts inside itself (the build gives ditto-ide's
 * classes). Both runs check the same files and must find the same problems.
 */
class KotlinChecksTest {
    private val checks = ModuleBridge().service(KotlinChecksCodec, KotlinChecksCodec.part(environment("DITTO_IDE_CLASS_PATH").lines().filter { it.isNotEmpty() }))
    private val classpath = environment("DITTO_CHECKED_CLASS_PATH").lines()

    @Test
    fun aFilesProblemsAreTheCompilers() = runBlocking {
        val uses = SourceFile("Uses.kt", "package p\n\nfun twice(word: String): Int = word.length * 2\n\nval wrong: String = twice(missing)\n")
        val clean = SourceFile("Clean.kt", "package p\n\nfun four() = twice(\"ab\")\n")
        val problems = checks.check(classpath, listOf(uses, clean))
        assertEquals(listOf(listOf("INITIALIZER_TYPE_MISMATCH ERROR 77..78", "UNRESOLVED_REFERENCE ERROR 85..92"), emptyList()), problems.map { file -> file.map { "${it.name} ${it.severity} ${it.start}..${it.end}" } })
    }

    @Test
    fun thisRepositorysOwnCodeHasNoProblems() = runBlocking {
        val root = environment("DITTO_CHECKED_ROOT")
        val name = "ditto-ide-services/src/commonMain/kotlin/ditto/ide/services/KotlinChecks.kt"
        val file = SourceFile(name, systemFiles.read(FilePath.of("$root/$name")).decodeToString())
        lateinit var problems: List<List<Problem>>
        val first = measureTime { problems = checks.check(classpath, listOf(file)) }
        val again = measureTime { checks.check(classpath, listOf(file)) }
        println("KotlinChecks.kt checked: first $first, again $again")
        assertEquals(listOf(emptyList()), problems)
    }
}
