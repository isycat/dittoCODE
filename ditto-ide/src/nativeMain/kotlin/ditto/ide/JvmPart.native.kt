package ditto.ide

import com.isycat.editormodule.bridge.ModuleBridge
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.ServicePart
import kotlinx.coroutines.runBlocking
import toolkit.files.FileKind
import toolkit.files.FileProblem
import toolkit.files.Product
import toolkit.files.programDirectory
import toolkit.files.systemFiles

/**
 * The JVM the native program starts inside itself on its first call (the module bridge), where the language tools that
 * run on the JVM run: the jars its packaging puts in `jvm` beside it, named one a line in `jvm/classpath`; the Java
 * options the JVM program runs with in `jvm/options`; the Java in `jvm/runtime` where it carries one. The JVM is told
 * the program's product and the person's directory of it, as the JVM program's launcher tells it, and opens no window.
 * None where the program carries no jars, as a test's program does not.
 */
internal object JvmPart {
    private class Carried(val bridge: ModuleBridge, val classPath: List<String>)

    private val carried: Carried? by lazy {
        runBlocking {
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
            Carried(ModuleBridge(runtime, options), classPath)
        }
    }

    /** The service [codec] speaks for, its JVM end [implementation]; null where the program carries no JVM. */
    fun <S : Any> service(codec: ServiceCodec<S>, implementation: String): S? =
        carried?.let { it.bridge.service(codec, ServicePart.Jvm(it.classPath, implementation)) }
}
