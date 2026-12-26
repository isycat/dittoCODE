package ditto.ide.code.kotlin

import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtScript
import org.jetbrains.kotlin.psi.KtTypeAlias
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * The Kotlin declarations of a project's files, for Go to Symbol, as IntelliJ's symbol index holds them: classes,
 * interfaces, objects, enum entries, type aliases, and the functions and properties of files and classes (a class's
 * primary constructor's `val`s and `var`s too), none declared inside a function. Each file is parsed alone, without
 * resolution ([KotlinParsing]), once while its size and time stay the same.
 */
object KotlinSymbols {
    /** A declaration: its [name], [kind], what holds it (its classes, else its package) and where its name is. */
    class Declared(val name: String, val kind: KotlinSymbolKind, val container: String?, val line: Int, val column: Int)

    private class Read(val size: Long, val time: Long, val declared: List<Declared>)

    private val read = ConcurrentHashMap<Path, Read>()

    // Each directory's Kotlin files, as its last walk found them.
    private val filesOf = ConcurrentHashMap<Path, List<Path>>()

    /**
     * Reads [root]'s Kotlin files (`.kt`, `.kts`) that are new or changed, but those of directories tools make (`build`,
     * `target`, hidden ones). [progress] is told as more is read, now and then and at the end. Blocks.
     */
    fun read(directory: Path, progress: () -> Unit) {
        var told = System.nanoTime()
        for (file in reading(directory)) {
            if (Thread.currentThread().isInterrupted) return
            if (System.nanoTime() - told > PROGRESS_NANOS) {
                progress()
                told = System.nanoTime()
            }
        }
        progress()
    }

    /** [read], a file at a time, each read as the next is asked for. */
    fun reading(directory: Path): Sequence<Path> = sequence {
        val root = directory.toAbsolutePath().normalize()
        val files = ArrayList<Path>()
        walk(root, files)
        filesOf[root] = files
        val seen = files.toHashSet()
        read.keys.removeIf { it.startsWith(root) && it !in seen }
        for (file in files) {
            val attributes = runCatching { Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes::class.java) }.getOrNull() ?: continue
            val size = attributes.size()
            val time = attributes.lastModifiedTime().toMillis()
            val old = read[file]
            if (old != null && old.size == size && old.time == time) continue
            val text = runCatching { Files.readString(file).replace("\r\n", "\n") }.getOrNull() ?: continue
            read[file] = Read(size, time, declarations(file.fileName.toString(), text))
            yield(file)
        }
    }

    /** [root]'s declarations, as read so far, whose names [keep] keeps; with their files. */
    fun find(root: Path, keep: (String) -> Boolean): List<Pair<Path, Declared>> {
        val found = ArrayList<Pair<Path, Declared>>()
        for (file in filesOf[root.toAbsolutePath().normalize()].orEmpty()) for (declared in read[file]?.declared.orEmpty()) if (keep(declared.name)) found += file to declared
        return found
    }

    /** The declarations of [text], a file named [name]. */
    fun declarations(name: String, text: String): List<Declared> = KotlinParsing.parse(name, text) { file ->
        val starts = ArrayList<Int>().apply { add(0); for ((i, c) in text.withIndex()) if (c == '\n') add(i + 1) }
        val found = ArrayList<Declared>()
        fun add(declaration: KtNamedDeclaration, kind: KotlinSymbolKind, container: String?) {
            val named = declaration.name ?: return
            val offset = declaration.nameIdentifier?.textOffset ?: declaration.textOffset
            val line = starts.binarySearch(offset).let { if (it >= 0) it else -it - 2 }
            found += Declared(named, kind, container, line, offset - starts[line])
        }
        fun collect(declarations: List<KtDeclaration>, container: String?) {
            for (declaration in declarations) when (declaration) {
                is KtEnumEntry -> add(declaration, KotlinSymbolKind.ENUM_ENTRY, container)
                is KtClassOrObject -> {
                    val kind = when {
                        declaration is KtObjectDeclaration -> KotlinSymbolKind.OBJECT
                        declaration is KtClass && declaration.isInterface() -> KotlinSymbolKind.INTERFACE
                        declaration is KtClass && declaration.isEnum() -> KotlinSymbolKind.ENUM
                        else -> KotlinSymbolKind.CLASS
                    }
                    // A companion named by no one is its class's part, not a symbol of its own.
                    if (!(declaration is KtObjectDeclaration && declaration.isCompanion() && declaration.nameIdentifier == null)) add(declaration, kind, container)
                    // A companion's members are its class's, as IntelliJ shows them.
                    val inner = declaration.name?.takeIf { !(declaration is KtObjectDeclaration && declaration.isCompanion()) }
                    val holder = if (inner == null) container else if (container == null || container == packageName(file)) inner else "$container.$inner"
                    for (parameter in declaration.primaryConstructorParameters) if (parameter.hasValOrVar()) add(parameter, KotlinSymbolKind.PROPERTY, holder)
                    collect(declaration.declarations, holder)
                }
                is KtNamedFunction -> add(declaration, KotlinSymbolKind.FUNCTION, container)
                is KtProperty -> add(declaration, KotlinSymbolKind.PROPERTY, container)
                is KtTypeAlias -> add(declaration, KotlinSymbolKind.TYPE_ALIAS, container)
                is KtScript -> collect(declaration.declarations, container)
            }
        }
        collect(file.declarations, packageName(file))
        found
    }

    private fun packageName(file: org.jetbrains.kotlin.psi.KtFile): String? = file.packageFqName.asString().ifEmpty { null }

    private fun walk(directory: Path, into: MutableList<Path>) {
        val children: List<Path> = runCatching { Files.list(directory).use { it.sorted().toList() } }.getOrDefault(emptyList())
        for (child in children) {
            val name = child.fileName.toString()
            if (Files.isDirectory(child)) {
                if (!name.startsWith('.') && name != "target" && !ditto.ide.gradle.BuildFiles.isMade(name)) walk(child, into)
            } else if (name.endsWith(".kt") || name.endsWith(".kts")) into.add(child)
        }
    }

    private const val PROGRESS_NANOS = 200_000_000L
}
