package ditto.ide.java

import androidx.compose.runtime.snapshotFlow
import ditto.ide.CodeDocuments
import ditto.ide.Disk
import ditto.ide.code.findProgram
import ditto.ide.gradle.ProjectBuilds
import ditto.ide.ioDispatcher
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.ServerKind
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
import kotlinx.serialization.json.jsonObject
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
internal class JavaServerClient(root: FilePath, kind: ServerKind) : LanguageServerClient(root, kind) {
    private val telling = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val told = ditto.ide.code.LockedMap<FilePath, String>()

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
        snapshotFlow { ProjectBuilds.revision }.drop(1).collectLatest { (server as? JavaServerClient)?.refresh() }
    }
}
