package ditto.ide.trial

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import ditto.ide.code.kotlin.JvmKotlinAnalyses
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinAnalysesCodec
import ditto.ide.gradle.GradleBuilds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.system.exitProcess

/**
 * Asks the program's Kotlin analysis ([KotlinAnalyses], through its messages, as the native program does) the same
 * questions on Java and natively, and says each reply's digest, which compare.py compares.
 *
 *     model <directory>           reads the Gradle build once, on Java, so both have its model
 *     check <replies> <file>...   asks everything of each file; <replies>: a directory for the replies' bytes, or -
 *     bench <file> [<edits>]      a start with <file>, edits in it and its use counts, timed
 */
fun main(arguments: Array<String>) {
    // As the program's launcher names it.
    System.setProperty("toolkit.product", "dittocode")
    // Where the images' reader of a JDK's modules, and the analysis, find Java's classes.
    System.getenv("TRIAL_JDK")?.let { System.setProperty("java.home", it) }
    // A native program has no class path, in which the analysis finds the Kotlin standard library for a file of no build.
    if (System.getProperty("java.class.path").isNullOrEmpty()) System.setProperty("java.class.path", System.getenv("CLASSPATH").orEmpty())
    when (arguments[0]) {
        "model" -> model(Path.of(arguments[1]))
        "check" -> check(arguments[1].takeIf { it != "-" }?.let(::File), arguments.drop(2))
        "inline" -> inline(arguments.drop(1))
        "bench" -> bench(arguments[1], arguments.getOrNull(2)?.toInt() ?: 6)
    }
    exitProcess(0)
}

private val started = System.nanoTime()
private fun since(from: Long) = (System.nanoTime() - from) / 1_000_000

private fun model(directory: Path) {
    GradleBuilds.reads = true
    val build = checkNotNull(GradleBuilds.buildOf(directory)) { "$directory is in no Gradle build" }
    while (build.model == null && build.failure == null || build.syncing || build.making) Thread.sleep(500)
    println("model: ${build.model?.sourceSets?.size} source sets; failure: ${build.failure}")
    GradleBuilds.stopDaemons()
}

/** The analysis behind its messages, each reply given to [replied] with its call's number. */
private fun analyses(replied: (method: Int, bytes: ByteArray) -> Unit): KotlinAnalyses {
    val service = JvmKotlinAnalyses()
    return KotlinAnalysesCodec.client(ServiceCalls { method, request ->
        MessageWriter().also { KotlinAnalysesCodec.dispatch(service, method, MessageReader(request), it) }.toBytes().also { replied(method, it) }
    })
}

/** Names and call brackets of [text], [most] of each at most, spread over it. */
private fun places(text: String, of: Regex, most: Int): List<Int> {
    val all = of.findAll(text).map { it.range.first }.toList()
    return if (all.size <= most) all else List(most) { all[it * all.size / most] }
}

private fun check(replies: File?, files: List<String>) = runBlocking(Dispatchers.Default) {
    GradleBuilds.reads = false
    replies?.mkdirs()
    val most = System.getenv("TRIAL_PLACES")?.toInt() ?: 40
    var label = ""
    var count = 0
    var asked = System.nanoTime()
    val analyses = analyses { method, bytes ->
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).take(12).joinToString("") { "%02x".format(it) }
        println("$label\t$method\t$digest\t${bytes.size}\t${since(asked)}")
        replies?.resolve("${count++}")?.writeBytes(bytes)
        asked = System.nanoTime()
    }
    suspend fun ask(what: String, question: suspend () -> Unit) {
        label = what
        asked = System.nanoTime()
        try {
            question()
        } catch (failure: Throwable) {
            println("$label\tfailed\t${failure::class.java.name}: ${failure.message?.lineSequence()?.first()}\t0\t${since(asked)}")
            if (System.getenv("TRIAL_TRACES") != null) failure.printStackTrace()
        }
    }
    files.forEachIndexed { index, file ->
        val text = Files.readString(Path.of(file)).replace("\r\n", "\n")
        val document = index + 1L
        val name = Path.of(file).fileName.toString()
        ask("$name colour") { analyses.colour(document, file, text, null, emptyList()) }
        ask("$name structure") { analyses.structure(name, text) }
        ask("$name counts") { analyses.usageCounts(file, text, null, emptyList(), null, false) }
        ask("$name format") {
            val formatted = ditto.ide.code.kotlin.KotlinFormat.format(text, toolkit.files.FilePath.of(file), "    ")
            if (System.getenv("TRIAL_TRACES") != null) formatted.exceptionOrNull()?.printStackTrace()
            println("$label\tformatted\t${formatted.fold({ it.hashCode() }, { it.toString() })}\t0\t${since(asked)}")
        }
        val names = places(text, Regex("""\b[A-Za-z_]\w*"""), most)
        for (at in names) {
            ask("$name definition $at") { analyses.definition(document, file, text, at, null, emptyList()) }
            ask("$name inspect $at") { analyses.inspect(document, file, text, at, at, false, null, emptyList()) }
            ask("$name occurrences $at") { analyses.occurrences(document, text, at) }
        }
        for (at in names.filterIndexed { i, _ -> i % 2 == 0 }) ask("$name intentions $at") {
            for (action in analyses.intentions(document, text, at, file, null, emptyList()).orEmpty()) {
                (action.choice?.actions ?: listOf(action)).forEach { analyses.change(it.id) }
            }
        }
        // Of a name declared in the file, as one asks.
        for (at in places(text, Regex("""(?<=\b(?:val|fun|class|object|interface) )[A-Za-z_]\w*"""), (most / 8).coerceAtLeast(1))) {
            ask("$name uses $at") { analyses.uses(file, text, at, null, emptyList(), false, true) }
            ask("$name implementations $at") { analyses.implementations(file, text, at, null, emptyList()) }
            ask("$name introduce $at") {
                analyses.introduceCandidates(file, text, at, at, null, emptyList()).candidates.firstOrNull()?.let {
                    analyses.introduceVariable(file, text, it.range, 0, ditto.ide.code.kotlin.KotlinIntroduceOptions(), null, emptyList())
                }
            }
            ask("$name extract $at") {
                analyses.extractCandidates(file, text, at, at, null, emptyList()).candidates.firstOrNull()?.let {
                    analyses.extractFunction(file, text, it.range, 0, null, emptyList())
                }
            }
        }
        for (at in (places(text, Regex("""(?<=\n {8}val )\w+"""), 1) + places(text, Regex("""(?<=\bfun )\w+(?=\()"""), 1)).distinct()) {
            ask("$name inline $at") {
                if (analyses.inlineOffer(file, text, at, null, emptyList())?.why == null) analyses.inline(file, text, at, 0, null, emptyList())
            }
        }
        for (at in places(text, Regex("""(?<=\w\()"""), 6)) ask("$name parameters $at") { analyses.parameterInfo(file, text, at, null, emptyList()) }
        for (at in places(text, Regex("""(?<=\w\.)[a-z]"""), 6)) ask("$name complete $at") { analyses.complete(file, text, at, at + 1, null, emptyList()) }
        analyses.forget(document)
    }
}

/** What inlining gives at [at] of [file], as a line. Its own function: GraalVM compiles no coroutine that waits in a `try` in a loop. */
private suspend fun inlined(analyses: ditto.ide.code.kotlin.KotlinAnalyses, file: String, text: String, at: Int): String {
    val offer = analyses.inlineOffer(file, text, at, null, emptyList())
    if (offer == null || offer.why != null) return "none: ${offer?.why}"
    val made = analyses.inline(file, text, at, 0, null, emptyList())
    val files = made.files.toSortedMap().map { (path, new) -> "$path ${new.first.length} ${new.second.size} ${new.second.map { "${it.start}-${it.end} ${it.text}" }.hashCode()}" }
    return "${offer.title}|${offer.marks.map { it.size }}|${made.why}|${made.conflict}|${files.joinToString(";")}"
}

/** What inlining gives at places of [files] (`path` or `path:offset`), in full: local values and declarations of each. */
private fun inline(files: List<String>) = runBlocking(Dispatchers.Default) {
    GradleBuilds.reads = false
    val analyses = analyses { _, _ -> }
    val most = System.getenv("TRIAL_PLACES")?.toInt() ?: 3
    for (one in files) {
        val file = one.replace(Regex(":\\d+$"), "")
        val text = Files.readString(Path.of(file)).replace("\r\n", "\n")
        val asked = one.removePrefix(file).removePrefix(":").toIntOrNull()?.let(::listOf)
            ?: (places(text, Regex("""(?<=\n {8}val )\w+"""), most) + places(text, Regex("""(?<=(?:val|fun) )\w+(?=[(:])"""), most)).distinct()
        for (at in asked) {
            val from = System.nanoTime()
            val said = runCatching { inlined(analyses, file, text, at) }.getOrElse { "failed ${it::class.java.name}: ${it.message?.lineSequence()?.first()}" }
            println("${file.substringAfterLast('/')}:$at\t${text.substring(at).takeWhile { it.isLetterOrDigit() }}\t${said.replace("\n", " ")}\t${since(from)}")
        }
    }
}

/** This process' memory in MB: all in RAM, and what is its own there. */
private fun memory(): String = runCatching {
    val lines = File("/proc/self/smaps_rollup").readLines()
    fun of(vararg names: String) = names.sumOf { name -> lines.first { it.startsWith("$name:") }.filter(Char::isDigit).toLong() } / 1024
    "RSS ${of("Rss")} own ${of("Private_Dirty", "Private_Clean")}"
}.getOrDefault("-")

private fun bench(file: String, edits: Int) = runBlocking(Dispatchers.Default) {
    GradleBuilds.reads = false
    val analyses = analyses { _, _ -> }
    val text = Files.readString(Path.of(file)).replace("\r\n", "\n")
    fun say(what: String, from: Long) = println("$what\t${since(from)}\t${memory()}")
    say("main", started)
    var from = System.nanoTime()
    val first = analyses.colour(1, file, text, null, emptyList())
    say("first hints (${first.hints.size}, ${first.problems.size} problems)", from)
    System.getenv("TRIAL_HINTS")?.let { File(it).writeText(first.hints.joinToString("\n") { "${it.offset} ${it.text}" }) }
    from = System.nanoTime()
    val counts = analyses.usageCounts(file, text, null, emptyList(), null, false)
    say("use counts (${counts?.size}, ${counts?.sumOf { it.count }})", from)
    // Each edit another, inside a body, as typing makes them.
    val body = text.indexOf('\n', text.indexOf(") {\n", text.length / 2))
    repeat(edits) { edit ->
        val edited = text.substring(0, body) + "\n        val trial$edit = ${edit}" + text.substring(body)
        from = System.nanoTime()
        analyses.colour(1, file, edited, null, emptyList())
        say("hints after edit $edit", from)
    }
    from = System.nanoTime()
    Thread.sleep(15_000)
    say("at rest", from)
    // As HeapRest does on Java once nothing is asked for a while; natively it isn't started (HotSpot's options say when).
    from = System.nanoTime()
    System.gc()
    say("after a whole collection", from)
}
