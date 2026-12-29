package ditto.ide.web

import com.isycat.editormodule.services.MessageReader
import ditto.ide.gradle.BuildLibraries
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeBytes

/**
 * The libraries beside the page (libraries.txt), each fetched as code that uses it is first analysed: its declarations alone,
 * without the code a program would be linked with. [fetch] gives a file beside the analysis, null where it can't be had; it throws
 * [Awaited] for one that is not here yet: the question it was needed for is asked again once it is.
 */
internal class PageLibraries(private val fetch: (String) -> ByteArray?) : BuildLibraries {
    /** Thrown where an answer has to wait for a file. */
    class Awaited(path: String) : RuntimeException("$path is on its way", null, false, false) {
        /** Nothing has failed. */
        override fun printStackTrace() {}
    }

    private class Held(val versions: MutableList<String> = ArrayList(), val uses: MutableMap<String, List<String>> = HashMap())

    /** Each module's versions, and what each uses. */
    private val held: Map<String, Held> by lazy {
        val found = HashMap<String, Held>()
        for (line in fetch("libraries/libraries.txt")?.decodeToString().orEmpty().lineSequence()) {
            if (line.isEmpty()) continue
            // After the library its artifact and its licence.
            val said = line.split(' ')
            val of = found.getOrPut(said[0].substringBeforeLast(':'), ::Held)
            val version = said[0].substringAfterLast(':')
            of.versions += version
            of.uses[version] = said.drop(3)
        }
        found
    }
    private val files = HashMap<String, List<String>>()

    override fun versions(module: String): List<String> = held[module]?.versions.orEmpty()

    override fun uses(library: String): List<String> = held[library.substringBeforeLast(':')]?.uses?.get(library.substringAfterLast(':')).orEmpty()

    /** All are asked for before the first is waited for. */
    override fun ready(libraries: List<String>) {
        var awaited: Awaited? = null
        for (library in libraries) try { files(library) } catch (missing: Awaited) { awaited = missing }
        awaited?.let { throw it }
    }

    override fun files(library: String): List<String> = files.getOrPut(library) {
        val name = library.replace(':', '_')
        val packed = MessageReader(fetch("libraries/$name.bin") ?: return@getOrPut emptyList())
        val directory = Path.of("/libraries", name)
        repeat(packed.int()) { directory.resolve(packed.string()).createParentDirectories().writeBytes(packed.bytes()) }
        listOf(directory.toString())
    }
}
