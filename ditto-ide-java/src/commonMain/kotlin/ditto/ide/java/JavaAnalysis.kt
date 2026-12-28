package ditto.ide.java

import androidx.compose.runtime.snapshotFlow
import ditto.ide.CodeDocuments
import ditto.ide.Disk
import ditto.ide.code.Place
import ditto.ide.code.findProgram
import ditto.ide.code.kotlin.OpenText
import ditto.ide.code.kotlin.kotlinAnalyses
import ditto.ide.gradle.ProjectBuilds
import ditto.ide.ioDispatcher
import ditto.ide.lsp.Change
import ditto.ide.lsp.Changes
import ditto.ide.lsp.Edit
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.ServerKind
import ditto.ide.lsp.Span
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import toolkit.files.FilePath

/** The jar holding Java's server ([ditto.ide.java.server]); null where this program carries none. */
internal expect fun javaServerJar(): String?

/**
 * Java's analysis: dittoCODE's own language server over javac, run with the Java a terminal runs (`JAVA_HOME`, else the
 * `PATH`'s), so its problems are what the build's compiler says.
 */
internal object JavaServer : ServerKind {
    override val name = "javac"
    override val notInstalled = "no Java was found (set JAVA_HOME, or put a JDK's java on the PATH)"
    override fun languageId(file: FilePath) = "java"

    override fun command(root: FilePath): List<String>? {
        val jar = javaServerJar() ?: return null
        val home = Disk.environment("JAVA_HOME")?.takeIf { it.isNotBlank() }
        val inHome = home?.let { FilePath.of(it).resolve(if (Disk.windows) "bin/java.exe" else "bin/java") }?.takeIf(Disk::isFile)
        val java = inHome?.text ?: findProgram("java") ?: return null
        // A server answering as the person types: the quick compiler and the small collector start it soonest.
        return listOf(java, "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-cp", jar, "ditto.ide.java.server.Main")
    }
}

/**
 * The javac server's client, which tells it what each open file is compiled with ([ProjectBuilds.javaContext]) once its
 * build is read, and again as the build is read anew. Until then only the file's syntax is checked.
 */
internal class JavaServerClient(private val projectRoot: FilePath, kind: ServerKind) : LanguageServerClient(projectRoot, kind) {
    private val telling = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val told = ditto.ide.code.LockedMap<FilePath, String>()
    internal var documents: CodeDocuments? = null

    private class JavaSymbol(
        val packageName: String, val className: String, val member: String?, val kind: String,
        val arity: Int, val name: String, val project: Boolean,
    )

    private suspend fun symbolAt(file: FilePath, place: Place): JavaSymbol? {
        if (!started()) return null
        val answer = server?.request("ditto/symbol", at(file, place)) as? JsonObject ?: return null
        val className = answer["className"]?.jsonPrimitive?.contentOrNull ?: return null
        val name = answer["name"]?.jsonPrimitive?.contentOrNull ?: return null
        val kind = answer["kind"]?.jsonPrimitive?.contentOrNull ?: return null
        return JavaSymbol(
            packageName = answer["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            className = className,
            member = answer["member"]?.jsonPrimitive?.contentOrNull,
            kind = kind,
            arity = answer["arity"]?.jsonPrimitive?.intOrNull ?: -1,
            name = name,
            project = answer["project"]?.jsonPrimitive?.booleanOrNull == true,
        )
    }

    private fun openKotlin(): List<OpenText> = documents?.documents.orEmpty()
        .filter { it.file.name.endsWith(".kt") }
        .map { OpenText(it.file.text, it.editor.text) }

    override suspend fun references(file: FilePath, place: Place, declaration: Boolean): List<Span> {
        val java = super.references(file, place, declaration)
        val analyses = kotlinAnalyses ?: return java
        val symbol = symbolAt(file, place) ?: return java
        val uses = runCatching {
            analyses.javaUses(file.text, symbol.packageName, symbol.className, symbol.member, symbol.arity, projectRoot.text, openKotlin())
        }.getOrNull() ?: return java
        val extra = ArrayList<Span>()
        for ((pathText, ranges) in uses.byFile) {
            val text = uses.texts[pathText] ?: continue
            val starts = lineStartsOf(text)
            val ktFile = FilePath.of(pathText)
            for (range in ranges) {
                extra += Span(ktFile, placeAt(starts, range.first), placeAt(starts, range.last + 1))
            }
        }
        return if (extra.isEmpty()) java else java + extra
    }

    override suspend fun rename(file: FilePath, place: Place, newName: String): Changes {
        val symbol = symbolAt(file, place)
        val java = super.rename(file, place, newName)
        if (java.why != null || symbol == null || !symbol.project || symbol.name == newName) return java
        val analyses = kotlinAnalyses ?: return java
        val member = if (symbol.kind == "constructor") null else symbol.member
        val arity = if (symbol.kind == "constructor") -1 else symbol.arity
        val uses = runCatching {
            analyses.javaUses(file.text, symbol.packageName, symbol.className, member, arity, projectRoot.text, openKotlin())
        }.getOrNull() ?: return java
        val extra = ArrayList<Change>()
        for ((pathText, ranges) in uses.byFile) {
            val text = uses.texts[pathText] ?: continue
            val starts = lineStartsOf(text)
            // Rename only direct name references in Kotlin (not synthetic property accesses whose text differs).
            val edits = ranges.filter { it.last < text.length && text.substring(it.first, it.last + 1) == symbol.name }
                .map { Edit(placeAt(starts, it.first), placeAt(starts, it.last + 1), newName) }
            if (edits.isNotEmpty()) extra += Change.Text(FilePath.of(pathText), edits)
        }
        return if (extra.isEmpty()) java else Changes(java.parts + extra, null)
    }

    private fun lineStartsOf(text: String): IntArray {
        val starts = ArrayList<Int>().apply { add(0) }
        for (i in text.indices) if (text[i] == '\n') starts += i + 1
        return starts.toIntArray()
    }

    private fun placeAt(starts: IntArray, offset: Int): Place {
        var low = 0
        var high = starts.lastIndex
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (starts[mid] <= offset) low = mid else high = mid - 1
        }
        return Place(low, offset - starts[low])
    }

    override fun opened(file: FilePath, text: String) {
        super.opened(file, text)
        told[file] = ""
        telling.launch { tell(file) }
    }

    override fun closed(file: FilePath) {
        told.remove(file)
        super.closed(file)
    }

    /** Has the open files' contexts read again. */
    fun refresh() {
        for (file in told.keys) telling.launch { tell(file) }
    }

    private suspend fun tell(file: FilePath) {
        val context = try {
            ProjectBuilds.javaContext(file)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        } ?: return
        if (told[file] == null || told[file] == context) return
        told[file] = context
        told(file, Json.parseToJsonElement(context).jsonObject)
    }

    /** Tells it what [file] is compiled with, and asks for its problems again. */
    internal fun told(file: FilePath, context: JsonObject) {
        server?.notify("ditto/context", JsonObject(context + ("uri" to JsonPrimitive(uriOf(file)))))
        ask(file)
    }

    override fun close() {
        telling.cancel()
        super.close()
    }
}

/** The javac servers, one for each project directory. */
internal object JavaServers : LanguageServers(JavaServer, "Java analysis", ::JavaServerClient) {
    override suspend fun follow(server: LanguageServerClient, documents: CodeDocuments) {
        (server as? JavaServerClient)?.documents = documents
        snapshotFlow { ProjectBuilds.revision }.drop(1).collectLatest { (server as? JavaServerClient)?.refresh() }
    }
}
