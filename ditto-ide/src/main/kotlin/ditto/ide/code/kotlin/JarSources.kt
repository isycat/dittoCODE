package ditto.ide.code.kotlin

import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.load.kotlin.JvmPackagePartSource
import org.jetbrains.kotlin.name.ClassId
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.zip.ZipFile
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile

/**
 * The sources of the jars Kotlin is analysed against, found as IntelliJ attaches a library's sources: the jar's
 * `-sources.jar` beside it (a Maven repository's layout), else in the Gradle cache the jar came from (each artifact's
 * files in directories of their own under its version), else downloaded once from the repositories the build reads (Google's
 * mirror of Maven Central, then Central), by the coordinates the jar's place in either names. Each is unpacked once,
 * read-only, into moonshine's cache; a jar whose sources are nowhere has none.
 */
@OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)
internal class JarSources(private val classpath: List<File>, private val repositories: List<String> = REPOSITORIES) {
    private val roots = HashMap<File, Path?>()
    private val jarOfEntry = HashMap<String, File?>()

    /**
     * The directory [symbol]'s library's sources are unpacked in, or null where it has none to be found: fetched from the
     * repositories only where [fetch], else null until they are on the machine.
     */
    @Synchronized
    fun sourcesOf(symbol: FirBasedSymbol<*>, fetch: Boolean = true): Path? {
        val jar = jarOf(symbol) ?: return null
        if (jar in roots) return roots[jar]
        val found = runCatching { unpacked(jar, fetch) }.getOrNull()
        // Not looked for in the repositories: not known to have none.
        if (found != null || fetch) roots[jar] = found
        return found
    }

    /** The jar of the classpath [symbol] is compiled into: the one holding its class's (or file's) class file, or its package's built-ins. */
    private fun jarOf(symbol: FirBasedSymbol<*>): File? {
        val entries = ArrayList<String>()
        val packagePath: String
        when (symbol) {
            is FirClassLikeSymbol<*> -> { entries += classFile(symbol.classId); packagePath = symbol.classId.packageFqName.asString().replace('.', '/') }
            is FirCallableSymbol<*> -> {
                val id = symbol.callableId ?: return null
                id.classId?.let { entries += classFile(it) }
                ((symbol.fir as? FirCallableDeclaration)?.containerSource as? JvmPackagePartSource)?.let { part ->
                    (part.facadeClassName ?: part.className).internalName.let { entries += "$it.class" }
                }
                packagePath = id.packageName.asString().replace('.', '/')
            }
            else -> return null
        }
        // Built-in types (`kotlin.Int`) have no class file of their own: the package's built-ins hold them.
        entries += "$packagePath/${packagePath.substringAfterLast('/')}.kotlin_builtins"
        for (entry in entries) {
            val found = jarOfEntry.getOrPut(entry) { classpath.firstOrNull { jar -> jar.isFile && jar.name.endsWith(".jar") && runCatching { ZipFile(jar).use { it.getEntry(entry) != null } }.getOrDefault(false) } }
            if (found != null) return found
        }
        return null
    }

    private fun classFile(id: ClassId): String =
        id.packageFqName.asString().replace('.', '/').let { if (it.isEmpty()) "" else "$it/" } + id.relativeClassName.asString().replace('.', '$') + ".class"

    /** [jar]'s sources, unpacked into the cache (once: a directory named for the sources jar's name and size). */
    private fun unpacked(jar: File, fetch: Boolean): Path? {
        val sources = sourcesJar(jar, fetch) ?: return null
        val directory = LibrarySources.sourcesCache().resolve(sources.fileName.toString().removeSuffix(".jar") + "-" + Files.size(sources))
        if (directory.isDirectory()) return directory
        Files.createDirectories(directory.parent)
        val making = Files.createTempDirectory(directory.parent, ".unpacking-")
        try {
            ZipFile(sources.toFile()).use { zip ->
                for (entry in zip.entries()) {
                    if (entry.isDirectory || !entry.name.endsWith(".kt")) continue
                    val target = making.resolve(entry.name).normalize()
                    require(target.startsWith(making)) { "${entry.name} is outside its library" }
                    Files.createDirectories(target.parent)
                    zip.getInputStream(entry).use { Files.copy(it, target) }
                    // Library sources are read, never edited.
                    target.toFile().setReadOnly()
                }
            }
            runCatching { Files.move(making, directory, StandardCopyOption.ATOMIC_MOVE) }.onFailure { if (!directory.isDirectory()) throw it }
        } finally {
            if (Files.exists(making)) making.toFile().walkBottomUp().forEach { it.setWritable(true); it.delete() }
        }
        return directory
    }

    /** [jar]'s sources jar: beside it, in the Gradle cache beside it, else downloaded by its coordinates where [fetch]. */
    private fun sourcesJar(jar: File, fetch: Boolean): Path? {
        val name = jar.name.removeSuffix(".jar")
        val beside = jar.toPath().resolveSibling("$name-sources.jar")
        if (beside.isRegularFile()) return beside
        val coordinates = coordinates(jar.toPath()) ?: return null
        // Gradle's cache: `<group>/<artifact>/<version>/<hash>/<file>`, each file of a version in its own hash's directory.
        if (coordinates.gradle) {
            val version = jar.toPath().parent.parent
            Files.list(version).use { directories -> directories.map { it.resolve("$name-sources.jar") }.filter { it.isRegularFile() }.findFirst().orElse(null) }?.let { return it }
        }
        val downloaded = LibrarySources.sourcesCache().resolve("downloads").resolve("$name-sources.jar")
        if (downloaded.isRegularFile()) return downloaded
        return if (fetch) download(coordinates, "$name-sources.jar") else null
    }

    /** Where a library's coordinates are, read from its jar's place in Gradle's cache or a Maven repository. */
    private class Coordinates(val group: String, val artifact: String, val version: String, val gradle: Boolean)

    private fun coordinates(jar: Path): Coordinates? {
        val parts = jar.toAbsolutePath().normalize().map { it.toString() }
        val gradle = parts.indexOf("files-2.1")
        if (gradle >= 0 && parts.size == gradle + 6) return Coordinates(parts[gradle + 1], parts[gradle + 2], parts[gradle + 3], true)
        val maven = parts.indexOf("repository")
        if (maven >= 0 && parts.size >= maven + 5) {
            val version = parts[parts.size - 2]
            val artifact = parts[parts.size - 3]
            if (!jar.fileName.toString().startsWith("$artifact-$version")) return null
            return Coordinates(parts.subList(maven + 1, parts.size - 3).joinToString("."), artifact, version, false)
        }
        return null
    }

    /** [file] of [coordinates] fetched from the first repository that has it, kept in the cache; null where none does. */
    private fun download(coordinates: Coordinates, file: String): Path? {
        val target = LibrarySources.sourcesCache().resolve("downloads").resolve(file)
        if (target.isRegularFile()) return target
        val path = "${coordinates.group.replace('.', '/')}/${coordinates.artifact}/${coordinates.version}/$file"
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build()
        for (repository in repositories) {
            val response = runCatching {
                client.send(HttpRequest.newBuilder(URI.create("$repository/$path")).timeout(Duration.ofSeconds(60)).GET().build(), HttpResponse.BodyHandlers.ofByteArray())
            }.getOrNull() ?: continue
            if (response.statusCode() != 200) continue
            Files.createDirectories(target.parent)
            val making = Files.createTempFile(target.parent, ".$file-", ".part")
            Files.write(making, response.body())
            runCatching { Files.move(making, target, StandardCopyOption.ATOMIC_MOVE) }.onFailure { Files.deleteIfExists(making); if (!target.isRegularFile()) return null }
            return target
        }
        return null
    }

    private companion object {
        /** The repositories the build resolves from, in its order (settings.gradle.kts). */
        val REPOSITORIES = listOf("https://maven-central.storage-download.googleapis.com/maven2", "https://repo.maven.apache.org/maven2")
    }
}
