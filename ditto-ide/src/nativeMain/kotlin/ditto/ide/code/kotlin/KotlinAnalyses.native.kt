package ditto.ide.code.kotlin

import com.isycat.editormodule.bridge.ModuleBridge
import com.isycat.editormodule.services.ServicePart
import kotlinx.coroutines.runBlocking
import toolkit.files.FileKind
import toolkit.files.FileProblem
import toolkit.files.Product
import toolkit.files.programDirectory
import toolkit.files.systemFiles

/**
 * Natively, the Kotlin compiler runs in a JVM the program starts inside itself on the first call (the module bridge),
 * with the jars its packaging puts in `jvm` beside it: their names, one a line, in `jvm/classpath`; the Java options the
 * JVM program runs with in `jvm/options`; the Java in `jvm/runtime` where it carries one. The JVM is told the program's
 * product and the person's directory of it, as the JVM program's launcher tells it, and opens no window. None where the
 * program carries no jars, as a test's program does not.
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
    val given = systemFiles.read(jvm.resolve("options")).decodeToString().lines().filter { it.isNotBlank() }.map { it.trim() }
    val options = given + listOf(
        "-Dtoolkit.product=${Product.id}", "-Dtoolkit.company=${Product.company}",
        "-D${Product.id}.preferences.home=${Product.home().text}", "-Djava.awt.headless=true",
    )
    ModuleBridge(runtime, options).service(KotlinAnalysesCodec, ServicePart.Jvm(classPath, KotlinAnalysesCodec.IMPLEMENTATION))
}
