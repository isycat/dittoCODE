package ditto.ide.code.kotlin

import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtTypeAlias
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Where a name the code cannot resolve may be imported from: the project's other files' top-level declarations and
 * the public top-level classes of the classpath's jars and directories and of the JDK, each library read once (by its
 * path, size and time) and kept by short name.
 */
internal object KotlinImportIndex {
    /** A library's classes: each public top-level class's package, by its short name. */
    private val libraries = ConcurrentHashMap<String, Map<String, List<String>>>()

    private val jdk: Map<String, List<String>> by lazy { runCatching { readJdk() }.getOrDefault(emptyMap()) }

    /** The names [name] may be imported as, most likely first, given the file's own imports. */
    fun candidates(name: String, file: KtFile, others: List<KtFile>, classpath: List<File>): List<FqName> {
        val found = LinkedHashMap<String, Int>()
        for (other in others) {
            for (declaration in other.declarations) {
                if (declaration.name != name || declaration !is KtNamedDeclaration || declaration.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.PRIVATE_KEYWORD)) continue
                if (declaration !is KtClassOrObject && declaration !is KtTypeAlias && declaration !is KtNamedFunction && declaration !is KtProperty) continue
                found[other.packageFqName.child(org.jetbrains.kotlin.name.Name.identifier(name)).asString()] = 0
            }
        }
        val own = file.packageFqName.asString()
        val imported = file.importDirectives.mapNotNull { it.importedFqName?.let { fq -> if (it.isAllUnder) fq.asString() else fq.parent().asString() } }.toSet()
        for (library in classpath) for (pkg in index(library)[name].orEmpty()) found.putIfAbsent("$pkg.$name", rank(pkg, imported, own))
        for (pkg in jdk[name].orEmpty()) found.putIfAbsent("$pkg.$name", rank(pkg, imported, own))
        return found.entries.filter { it.key.substringBeforeLast('.', "") != own }
            .sortedWith(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key.count { c -> c == '.' } }.thenBy { it.key })
            .map { FqName(it.key) }
    }

    /** Where a library package stands: those the file already imports from, its own project's (the same first package name), Kotlin's, then Java's own, then the rest. */
    private fun rank(pkg: String, imported: Set<String>, own: String): Int = when {
        pkg in imported -> 1
        pkg.substringBefore('.') == own.substringBefore('.') -> 2
        pkg.startsWith("kotlin.") -> 3
        pkg.startsWith("java.util") || pkg.startsWith("java.io") || pkg.startsWith("java.nio") || pkg.startsWith("java.time") -> 4
        else -> 5
    }

    private fun index(library: File): Map<String, List<String>> {
        if (!library.exists()) return emptyMap()
        return libraries.getOrPut("${library.path}:${library.length()}:${library.lastModified()}") { runCatching { read(library) }.getOrDefault(emptyMap()) }
    }

    private fun read(library: File): Map<String, List<String>> {
        val out = HashMap<String, MutableList<String>>()
        fun add(entry: String, open: () -> InputStream) {
            val (pkg, name) = classOf(entry) ?: return
            if (open().use { isPublic(it) }) out.getOrPut(name) { ArrayList() } += pkg
        }
        if (library.isDirectory) {
            val root = library.toPath()
            Files.walk(root).use { walk ->
                walk.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".class") }.forEach { path ->
                    add(root.relativize(path).joinToString("/")) { Files.newInputStream(path) }
                }
            }
        } else if (library.name.endsWith(".jar")) {
            ZipFile(library).use { zip ->
                for (entry in zip.entries()) if (!entry.isDirectory) add(entry.name) { zip.getInputStream(entry) }
            }
        }
        return out
    }

    private fun readJdk(): Map<String, List<String>> {
        val out = HashMap<String, MutableList<String>>()
        val root = FileSystems.getFileSystem(URI("jrt:/")).getPath("/modules")
        Files.list(root).use { modules ->
            for (module in modules) {
                Files.walk(module).use { walk ->
                    walk.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".class") }.forEach { path ->
                        val entry = module.relativize(path).joinToString("/")
                        if (!(entry.startsWith("java/") || entry.startsWith("javax/"))) return@forEach
                        val (pkg, name) = classOf(entry) ?: return@forEach
                        if (Files.newInputStream(path).use { isPublic(it) }) out.getOrPut(name) { ArrayList() } += pkg
                    }
                }
            }
        }
        return out
    }

    /** A class file's package and short name, where it is a top-level class one may import. */
    private fun classOf(entry: String): Pair<String, String>? {
        if (!entry.endsWith(".class")) return null
        val path = entry.removeSuffix(".class")
        val name = path.substringAfterLast('/')
        if ('$' in name || name == "module-info" || name == "package-info" || path.startsWith("META-INF/")) return null
        val pkg = path.substringBeforeLast('/', "").replace('/', '.')
        if (pkg.isEmpty() || pkg.split('.').any { it == "internal" } || pkg.startsWith("sun.") || pkg.startsWith("com.sun.") || pkg.startsWith("jdk.")) return null
        return pkg to name
    }

    /** Whether the class file's access flags say public (the header is read as far as they, past the constant pool). */
    private fun isPublic(stream: InputStream): Boolean {
        val input = DataInputStream(stream.buffered())
        if (input.readInt() != 0xCAFEBABE.toInt()) return false
        input.readUnsignedShort()
        input.readUnsignedShort()
        var count = input.readUnsignedShort() - 1
        while (count > 0) {
            when (input.readUnsignedByte()) {
                1 -> input.skipNBytes(input.readUnsignedShort().toLong())
                3, 4, 9, 10, 11, 12, 17, 18 -> input.skipNBytes(4)
                5, 6 -> { input.skipNBytes(8); count-- }
                7, 8, 16, 19, 20 -> input.skipNBytes(2)
                15 -> input.skipNBytes(3)
                else -> return false
            }
            count--
        }
        return input.readUnsignedShort() and 0x0001 != 0
    }
}
