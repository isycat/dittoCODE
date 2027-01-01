package ditto.ide.code.kotlin

import java.io.File

/**
 * Makes the index of the JDK's parameter names a packaged IDE carries ([JdkParameterNames.writeIndex]):
 * `JdkParameterNamesIndex <src.zip> <java.runtime.version> <out.gz>`, run by ditto-ide's `jdkParameterNames` task.
 */
object JdkParameterNamesIndex {
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 3) { "usage: JdkParameterNamesIndex <src.zip> <java.runtime.version> <out.gz>" }
        val out = File(args[2]).apply { parentFile?.mkdirs() }
        val made = File(out.path + ".part")
        KotlinAnalysis(emptyList()).use { analysis -> made.outputStream().use { JdkParameterNames.writeIndex(File(args[0]), args[1], it, analysis::parseJava) } }
        check(made.renameTo(out) || (out.delete() && made.renameTo(out))) { "could not write $out" }
    }
}
