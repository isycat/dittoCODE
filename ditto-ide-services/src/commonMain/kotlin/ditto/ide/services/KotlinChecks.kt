package ditto.ide.services

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.ServicePart
import com.isycat.editormodule.services.call

/** Kotlin checked as its compiler checks it, in the JVM where the compiler runs (ditto-ide's KotlinAnalysis). */
interface KotlinChecks {
    /** [files] checked as one module compiled against [classpath]: each file's problems, in [files]' order. */
    suspend fun check(classpath: List<String>, files: List<SourceFile>): List<List<Problem>>
}

class SourceFile(val name: String, val text: String)

/** A problem the compiler reports: its diagnostic's name, severity, where it is ([start] to [end]) and what it says. */
data class Problem(val name: String, val severity: String, val start: Int, val end: Int, val message: String)

object KotlinChecksCodec : ServiceCodec<KotlinChecks> {
    override val id = "ditto.ide.services.KotlinChecks"
    override val version = 1

    private const val CHECK = 0

    /** ditto-ide's implementation, in the JVM with [classPath] (ditto-ide's jars and theirs). */
    fun part(classPath: List<String>) = ServicePart.Jvm(classPath, "ditto.ide.code.kotlin.JvmKotlinChecks")

    override fun client(calls: ServiceCalls): KotlinChecks = object : KotlinChecks {
        override suspend fun check(classpath: List<String>, files: List<SourceFile>) = calls.call(
            CHECK,
            { list(classpath) { string(it) }; list(files) { string(it.name); string(it.text) } },
        ) { list { list { problem() } } }
    }

    override suspend fun dispatch(service: KotlinChecks, method: Int, request: MessageReader, reply: MessageWriter) = when (method) {
        CHECK -> {
            val problems = service.check(request.list { string() }, request.list { SourceFile(string(), string()) })
            reply.list(problems) { list(it) { problem(it) } }
        }
        else -> error("$id has no call $method")
    }

    private fun MessageWriter.problem(problem: Problem) {
        string(problem.name)
        string(problem.severity)
        int(problem.start)
        int(problem.end)
        string(problem.message)
    }

    private fun MessageReader.problem() = Problem(string(), string(), int(), int(), string())
}
