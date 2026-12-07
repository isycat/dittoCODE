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
}
