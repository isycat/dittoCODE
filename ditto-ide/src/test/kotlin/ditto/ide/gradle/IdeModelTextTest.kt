package ditto.ide.gradle

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class IdeModelTextTest {
    @Test
    fun aSetIsAnalysedAsTheJvmsElseItsNativeOrWasmTargetsWithItsOwnOptIns() {
        val host = when {
            System.getProperty("os.name").lowercase().startsWith("windows") -> "mingw_x64"
            System.getProperty("os.name").lowercase().startsWith("mac") -> "macos_arm64"
            else -> "linux_x64"
        }
        val text = listOf(
            "project\t:a\t/b/a",
            "set\t:a\tcommonMain\tmultiplatform\t/b/a/src/commonMain/kotlin\t",
            "set\t:a\tnativeMain\tmultiplatform\t/b/a/src/nativeMain/kotlin\t",
            "set\t:a\twasmJsMain\tmultiplatform\t/b/a/src/wasmJsMain/kotlin\t",
            "dependsOn\t:a\tnativeMain\tcommonMain",
            "dependsOn\t:a\twasmJsMain\tcommonMain",
            "optIn\t:a\tnativeMain\tkotlinx.cinterop.ExperimentalForeignApi",
            "compilation\t:a\tjvm/main\tjvm\tcommonMain",
            "compilation\t:a\tother/main\tnative\tnativeMain,commonMain",
            "target\t:a\tother/main\tnative\tandroid_x64\t/konan",
            "compilation\t:a\thost/main\tnative\tnativeMain,commonMain",
            "target\t:a\thost/main\tnative\t$host\t/konan",
            "compilation\t:a\twasmJs/main\twasm\twasmJsMain,commonMain",
            "target\t:a\twasmJs/main\twasm\tjs\t",
        ).joinToString("\n")
        val sets = IdeModelText.read(text).sourceSets.associateBy { it.id }
        assertEquals(GradleModel.Platform.JVM, sets.getValue(":a:commonMain").platform, "a set the JVM compiles is read as JVM code")
        assertEquals(GradleModel.Platform("native", host, "/konan"), sets.getValue(":a:nativeMain").platform, "else as the host's native target")
        assertEquals(GradleModel.Platform("wasm", "js"), sets.getValue(":a:wasmJsMain").platform)
        assertEquals(listOf("kotlinx.cinterop.ExperimentalForeignApi"), sets.getValue(":a:nativeMain").optIns)
        assertEquals(emptyList(), sets.getValue(":a:commonMain").optIns)
    }

    /**
     * A file on a classpath from no repository is a library, unless a project of the build makes it of its sources
     * (another project's classes, given as `files(task)`), whose code is read from its sources: told by that project's
     * own `makes` lines, as no project's model reads another's compilations.
     */
    @Test
    fun aBuiltFileIsOnTheClasspathUnlessAProjectOfTheBuildMakesIt() {
        val text = listOf(
            "project\t:a\t/b/a",
            "set\t:a\tmain\tsingle\t/b/a/src/main/kotlin\t",
            "compilation\t:a\tmain\tjvm\tmain",
            "classpath\t:a\tmain\t/repository/library.jar",
            "built\t:a\tmain\t/b/c/build/classes/kotlin/jvm/main",
            "built\t:a\tmain\t/b/a/build/generated/classes",
            "project\t:c\t/b/c",
            "set\t:c\tjvmMain\tmultiplatform\t/b/c/src/jvmMain/kotlin\t",
            "compilation\t:c\tjvm/main\tjvm\tjvmMain",
            "makes\t:c\tjvm/main\t/b/c/build/classes/kotlin/jvm/main",
        ).joinToString("\n")
        val sets = IdeModelText.read(text).sourceSets.associateBy { it.id }
        assertEquals(listOf("/repository/library.jar", "/b/a/build/generated/classes"), sets.getValue(":a:main").classpath)
    }

    /** A test set is one compiled in test compilations alone: Java's `test`, and Kotlin's `commonTest` in every target's test. */
    @Test
    fun aSetCompiledInTestCompilationsAloneIsATestSet() {
        val text = listOf(
            "project\t:a\t/b/a",
            "set\t:a\tmain\tsingle\t/b/a/src/main/kotlin\t",
            "set\t:a\ttest\tsingle\t/b/a/src/test/kotlin\t",
            "compilation\t:a\tmain\tjvm\tmain",
            "compilation\t:a\ttest\tjvm\ttest",
            "tests\t:a\ttest",
            "project\t:k\t/b/k",
            "set\t:k\tcommonMain\tmultiplatform\t/b/k/src/commonMain/kotlin\t",
            "set\t:k\tcommonTest\tmultiplatform\t/b/k/src/commonTest/kotlin\t",
            "compilation\t:k\tjvm/main\tjvm\tcommonMain",
            "compilation\t:k\tjvm/test\tjvm\tcommonTest,commonMain",
            "tests\t:k\tjvm/test",
            "compilation\t:k\tjs/test\tjs\tcommonTest,commonMain",
            "tests\t:k\tjs/test",
        ).joinToString("\n")
        val sets = IdeModelText.read(text).sourceSets.associateBy { it.id }
        assertEquals(mapOf(":a:main" to false, ":a:test" to true, ":k:commonMain" to false, ":k:commonTest" to true), sets.mapValues { it.value.test })
    }
}
