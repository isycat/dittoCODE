package ditto.ide.code.kotlin

import org.junit.jupiter.api.io.TempDir
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class KotlinNeighboursTest {
    @TempDir
    lateinit var directory: Path

    private fun write(path: String, text: String = "") = directory.resolve(path).createParentDirectories().apply { writeText(text) }.filePath

    private fun of(file: FilePath, sources: FilePath? = null, limit: Int = 1000) =
        KotlinNeighbours().of(file, sources, limit).map { FilePath.of(it.path).relativeTo(directory.filePath) }

    @Test
    fun aFileIsReadWithItsSourceSetAndNoOther() {
        val main = write("a/src/main/kotlin/p/Main.kt")
        write("a/src/main/kotlin/p/Shapes.kt")
        write("a/src/main/kotlin/q/Q.kt")
        write("a/src/main/kotlin/notes.txt")
        val test = write("a/src/test/kotlin/p/MainTest.kt")
        write("b/src/main/kotlin/p/Other.kt")
        assertEquals(listOf("a/src/main/kotlin/p/Shapes.kt", "a/src/main/kotlin/q/Q.kt"), of(main))
        assertEquals(setOf("a/src/main/kotlin/p/Main.kt", "a/src/main/kotlin/p/Shapes.kt", "a/src/main/kotlin/q/Q.kt"), of(test).toSet())
    }

    @Test
    fun aPlatformsCodeIsReadWithTheCommonCode() {
        write("src/commonMain/kotlin/Common.kt")
        write("src/jvmMain/kotlin/Jvm.kt")
        val web = write("src/wasmJsMain/kotlin/Web.kt")
        val test = write("src/wasmJsTest/kotlin/WebTest.kt")
        assertEquals(listOf("src/commonMain/kotlin/Common.kt"), of(web))
        assertEquals(listOf("src/wasmJsMain/kotlin/Web.kt", "src/commonMain/kotlin/Common.kt"), of(test))
    }

    @Test
    fun withoutSourceSetsItIsReadWithItsSrcOrWhatIsBesideIt() {
        val main = write("src/Main.kt")
        write("src/shapes/Shapes.kt")
        write("src/build/Made.kt")
        assertEquals(listOf("src/shapes/Shapes.kt"), of(main))
        val loose = write("loose/A.kt")
        write("loose/B.kt")
        write("loose/deeper/C.kt")
        assertEquals(listOf("loose/B.kt"), of(loose))
        assertEquals(listOf("loose/B.kt", "loose/deeper/C.kt"), of(loose, sources = directory.resolve("loose").filePath))
    }

    @Test
    fun whatIsTooMuchIsLeftOutAndAChangedFileIsReadAgain() {
        val main = write("src/Main.kt")
        val near = write("src/Near.kt", "val near = 1")
        write("src/far/Far.kt", "x".repeat(2000))
        assertEquals(listOf("src/Near.kt"), of(main))
        val neighbours = KotlinNeighbours()
        assertEquals("val near = 1", neighbours.of(main, null).first().text)
        write("src/Near.kt", "val near = 2")
        java.io.File(near.text).setLastModified(1_000_000)
        assertEquals("val near = 2", neighbours.of(main, null).first().text)
    }
}
