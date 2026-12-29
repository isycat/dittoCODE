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

    /**
     * A project used through a file none of its compilations makes itself (a cinterop's klib, which comes beside the
     * project's own) is read as the user's platform compiles it: never its JVM code beside its native code.
     */
    @Test
    fun aNativeSetSeesTheNativeCodeOfAProjectWhoseCinteropItUses() {
        val text = listOf(
            "project\t:a\t/b/a",
            "set\t:a\tnativeMain\tmultiplatform\t/b/a/src/nativeMain/kotlin\t",
            "compilation\t:a\tlinuxX64/main\tnative\tnativeMain",
            "target\t:a\tlinuxX64/main\tnative\tlinux_x64\t/konan",
            "uses\t:a\tlinuxX64/main\t:c\t/b/c/build/c.klib",
            "uses\t:a\tlinuxX64/main\t:c\t/b/c/build/c-cinterop-crash.klib",
            "project\t:c\t/b/c",
            "set\t:c\tjvmMain\tmultiplatform\t/b/c/src/jvmMain/kotlin\t",
            "set\t:c\tnativeMain\tmultiplatform\t/b/c/src/nativeMain/kotlin\t",
            "compilation\t:c\tjvm/main\tjvm\tjvmMain",
            "compilation\t:c\tlinuxX64/main\tnative\tnativeMain",
            "target\t:c\tlinuxX64/main\tnative\tlinux_x64\t/konan",
            "makes\t:c\tlinuxX64/main\t/b/c/build/c.klib",
        ).joinToString("\n")
        assertEquals(listOf(":c:nativeMain"), IdeModelText.read(text).sourceSets.first { it.id == ":a:nativeMain" }.sees)
    }

    /** A set's code is read with its compilation's arguments, and what a task generates of it is made by that task. */
    @Test
    fun aSetHasItsCompilationsArgumentsAndTheTasksThatGenerateItsCode() {
        val read = IdeModelText.read(
            listOf(
                "project\t:a\t/b/a",
                "set\t:a\tmain\tsingle\t/b/a/src/main/kotlin${java.io.File.pathSeparator}/b/a/build/names\t",
                "compilation\t:a\tmain\tjvm\tmain",
                "argument\t:a\tmain\t-language-version",
                "argument\t:a\tmain\t2.4",
                "make\t:a\tmain\t:a:names\t/b/a/build/names",
            ).joinToString("\n"),
        )
        assertEquals(listOf("-language-version", "2.4"), read.sourceSets.single().arguments)
        assertEquals(listOf(":a:names" to "/b/a/build/names"), read.made.map { it.task to it.file })
    }

    /** A set's compiler plugins are those its compile task has and those its build names as the compiler's arguments do. */
    @Test
    fun compilerPluginsAreTheCompileTasksAndTheArguments() {
        val text = listOf(
            "project\t:a\t/b/a",
            "set\t:a\tmain\tsingle\t/b/a/src/main/kotlin\t",
            "compilation\t:a\tmain\tjvm\tmain",
            "plugin\t:a\tmain\torg.jetbrains.kotlin.allopen:annotation=a.Open",
            "pluginClasspath\t:a\tmain\t/repository/allopen.jar",
            "argument\t:a\tmain\t-P",
            "argument\t:a\tmain\tplugin:one:key=1,plugin:two:key=2",
            "argument\t:a\tmain\t-Xplugin=/b/one.jar,/b/two.jar",
        ).joinToString("\n")
        val set = IdeModelText.read(text).sourceSets.single()
        assertEquals(listOf("org.jetbrains.kotlin.allopen:annotation=a.Open", "one:key=1", "two:key=2"), set.compilerPlugins)
        assertEquals(listOf("/repository/allopen.jar", "/b/one.jar", "/b/two.jar"), set.pluginClasspath)
    }
}
