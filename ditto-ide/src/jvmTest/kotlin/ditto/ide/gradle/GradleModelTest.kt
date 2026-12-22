package ditto.ide.gradle

import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GradleModelTest {
    private fun takes(includes: List<String>, excludes: List<String> = emptyList(), path: String) = GradleModel.Patterns(includes, excludes).takes(path)

    @Test
    fun patternsTakeFilesAsGradlesPatternSetDoes() {
        assertTrue(takes(emptyList(), path = "a/b/C.kt"), "no include takes every file")
        assertTrue(takes(listOf("dittocode/gradle/**"), path = "dittocode/gradle/x/Y.kt"))
        assertFalse(takes(listOf("dittocode/gradle/**"), path = "dittocode/gpu/Y.kt"))
        assertTrue(takes(listOf("dittocode/gpu/SpirvReads.kt"), path = "dittocode/gpu/SpirvReads.kt"))
        assertFalse(takes(listOf("dittocode/gpu/SpirvReads.kt"), path = "dittocode/gpu/Spirv.kt"))
        assertTrue(takes(listOf("**/*.java"), path = "A.java"), "** is also no directory")
        assertTrue(takes(listOf("**/*.java"), path = "a/b/A.java"))
        assertFalse(takes(listOf("**/*.java"), path = "a/b/A.kt"))
        assertTrue(takes(listOf("a/**/b/*.kt"), path = "a/b/X.kt"))
        assertTrue(takes(listOf("a/**/b/*.kt"), path = "a/x/y/b/X.kt"))
        assertFalse(takes(listOf("a/*.kt"), path = "a/b/X.kt"), "* is one name")
        assertTrue(takes(listOf("a/?.kt"), path = "a/X.kt"))
        assertTrue(takes(listOf("generated/"), path = "generated/a/X.kt"), "a trailing / is everything below")
        assertFalse(takes(emptyList(), listOf("**/internal/**"), "a/internal/X.kt"))
        assertTrue(takes(listOf("a+b/(c).kt"), path = "a+b/(c).kt"), "other characters are themselves")
        assertFalse(takes(emptyList(), listOf("generated"), "generated/a/X.kt"), "an excluded directory's files are left out")
        assertFalse(takes(emptyList(), listOf("**/legacy"), "a/legacy/X.kt"))
        assertTrue(takes(listOf("a/**/"), path = "a/b/c.kt"), "**/** is **")
        assertTrue(takes(listOf("a\\*.kt"), path = "a/X.kt"), "\\ separates directories too")
    }

    @Test
    fun aFileIsTheSetsWhosePatternsTakeItAndOfTheProjectHoldingItWhereSetsShareADirectory() {
        val gpu = "/b/gpu/src/commonMain/kotlin"
        fun set(id: String, directory: String, roots: List<String>, filters: List<GradleModel.Filter>) =
            GradleModel.SourceSet(id, id.substringBeforeLast(':'), false, roots, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), filters, directory, emptyList())
        val none = GradleModel.Patterns(emptyList(), emptyList())
        val logic = set(
            ":logic:main", "/b/logic", listOf("/b/logic/src/main/kotlin", "/b/logic/src/main/java", gpu),
            listOf(
                GradleModel.Filter("/b/logic/src/main/java", GradleModel.Filter.JAVA, GradleModel.Patterns(listOf("acme/**"), emptyList())),
                GradleModel.Filter("/b/logic/src/main/java", GradleModel.Filter.KOTLIN, GradleModel.Patterns(emptyList(), listOf("old/"))),
                GradleModel.Filter(gpu, GradleModel.Filter.KOTLIN, GradleModel.Patterns(listOf("dittocode/gradle/**", "dittocode/gpu/SpirvReads.kt"), emptyList())),
            ),
        )
        val gpuSet = set(":gpu:commonMain", "/b/gpu", listOf(gpu), listOf(GradleModel.Filter(gpu, GradleModel.Filter.KOTLIN, none)))
        val model = GradleModel("/b", "", emptyList(), emptyList(), listOf(logic, gpuSet), emptyList())
        assertTrue(logic.holds(Path.of("/b/logic/src/main/java/a/K.kt")), "Kotlin is taken by Kotlin's patterns")
        assertFalse(logic.holds(Path.of("/b/logic/src/main/java/old/K.kt")), "and left out by them, whatever Java's take")
        assertFalse(logic.holds(Path.of("/b/logic/src/main/java/a/J.java")), "Java by Java's")
        assertTrue(logic.holds(Path.of("/b/logic/src/main/java/acme/J.java")))
        assertTrue(logic.holds(Path.of("$gpu/dittocode/gpu/SpirvReads.kt")))
        assertFalse(logic.holds(Path.of("$gpu/dittocode/gpu/Device.kt")), "its include leaves the rest of the directory out")
        assertEquals(":gpu:commonMain", model.sourceSetOf(Path.of("$gpu/dittocode/gpu/Device.kt"))?.id)
        assertEquals(":gpu:commonMain", model.sourceSetOf(Path.of("$gpu/dittocode/gpu/SpirvReads.kt"))?.id, "the project holding the file")
        assertEquals(":logic:main", model.sourceSetOf(Path.of("/b/logic/src/main/kotlin/L.kt"))?.id)
    }

    /** A code root holds tests where only test sets hold it, and the model keeps that through its cache. */
    @Test
    fun aRootOfTestSetsAloneHoldsTestsAndIsKeptThroughTheCache() {
        fun set(id: String, roots: List<String>, test: Boolean) =
            GradleModel.SourceSet(id, ":a", false, roots, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "/b/a", emptyList(), test = test, arguments = listOf("-language-version", "2.4"))
        val model = GradleModel(
            "/b", "f", emptyList(), emptyList(),
            listOf(set(":a:main", listOf("/b/a/src/main/kotlin", "/b/a/shared"), false), set(":a:test", listOf("/b/a/src/test/kotlin", "/b/a/shared"), true)),
            emptyList(),
        )
        val bytes = java.io.ByteArrayOutputStream().also { model.write(java.io.DataOutputStream(it)) }.toByteArray()
        val read = assertNotNull(GradleModel.read(java.io.DataInputStream(bytes.inputStream())))
        assertEquals(listOf(false, true), read.sourceSets.map { it.test })
        assertEquals(listOf("-language-version", "2.4"), read.sourceSets.first().arguments)
        assertEquals(
            mapOf(Path.of("/b/a/src/main/kotlin") to false, Path.of("/b/a/src/test/kotlin") to true, Path.of("/b/a/shared") to false),
            read.codeRoots,
        )
    }
}
