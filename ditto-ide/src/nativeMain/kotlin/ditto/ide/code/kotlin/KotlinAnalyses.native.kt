package ditto.ide.code.kotlin

import com.isycat.editormodule.bridge.ModuleBridge
import com.isycat.editormodule.services.ServicePart
import kotlinx.coroutines.runBlocking
import toolkit.files.FileKind
import toolkit.files.FileProblem
import toolkit.files.programDirectory
import toolkit.files.systemFiles

/**
 * Natively, the Kotlin compiler runs in a JVM the program starts inside itself on the first call (the module bridge),
 * with the jars its packaging puts in `jvm` beside it: their names, one a line, in `jvm/classpath`; the Java in
 * `jvm/runtime` where it carries one. None where it carries no jars, as a test's program does not.
 */
internal actual val kotlinAnalyses: KotlinAnalyses? = runBlocking {
    val jvm = programDirectory()?.resolve("jvm") ?: return@runBlocking null
    val listed = try {
        systemFiles.read(jvm.resolve("classpath")).decodeToString()
    } catch (_: FileProblem) {
        return@runBlocking null
    }
    val classPath = listed.lines().filter { it.isNotBlank() }.map { jvm.resolve(it.trim()).text }
    val runtime = jvm.resolve("runtime").takeIf { systemFiles.kind(it) == FileKind.DIRECTORY }?.text
    ModuleBridge(runtime).service(KotlinAnalysesCodec, ServicePart.Jvm(classPath, KotlinAnalysesCodec.IMPLEMENTATION))
}
