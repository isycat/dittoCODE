package ditto.ide.code.kotlin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import org.jetbrains.kotlin.config.LanguageVersion
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.fir.declarations.utils.visibility
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.load.kotlin.FileBasedKotlinClass
import org.jetbrains.kotlin.metadata.ProtoBuf
import org.jetbrains.kotlin.metadata.deserialization.Flags
import org.jetbrains.kotlin.metadata.deserialization.MetadataVersion
import org.jetbrains.kotlin.metadata.jvm.deserialization.JvmProtoBufUtil
import org.jetbrains.kotlin.metadata.jvm.deserialization.ModuleMapping
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.platform.jvm.isJvm
import org.jetbrains.kotlin.psi.KtCallableDeclaration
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * What code may import that it does not see: the project's other files' top-level declarations, and the public ones of
 * its libraries. Of JVM libraries (the classpath's jars and directories, and the JDK) the names are read once from their
 * class files (each library by its path, size and time); of klibs the compiler has them.
 */
internal object KotlinImportIndex {
    /** A library's public top-level names, each with the packages declaring it. */
    private class Names {
        /** Classes and type aliases. */
        val classifiers = HashMap<String, List<String>>()

        /** Functions and properties without a receiver. */
        val callables = HashMap<String, List<String>>()

        /** Functions and properties of a receiver. */
        val extensions = HashMap<String, List<String>>()

        fun put(into: HashMap<String, List<String>>, name: String, pkg: String) {
            val known = into[name]
            if (known == null) into[name] = listOf(pkg) else if (pkg !in known) into[name] = known + pkg
        }
    }

    /** What is looked for: a name written alone as a type, or anywhere else, or one after a dot. */
    enum class Wanted { TYPE, NAME, MEMBER }

    private val libraries = ConcurrentHashMap<String, Names>()

    private val jdk: Names by lazy { runCatching { readJdk() }.getOrDefault(Names()) }

    /** The names [name] may be imported as, most likely first, given the file's own imports; after a dot, those for the [receiver]'s type. */
    fun candidates(name: String, resolved: KotlinAnalysis.Resolved, wanted: Wanted, receiver: ConeKotlinType? = null): List<FqName> =
        found(resolved, wanted, receiver, { if (it == name) 0 else null }) { names -> names[name]?.let { listOf(name to it) }.orEmpty() }.toList()

    /** [candidates] of every name, by its [order]; of none where that is null. */
    fun matching(resolved: KotlinAnalysis.Resolved, wanted: Wanted, receiver: ConeKotlinType?, order: (String) -> Int?): Sequence<FqName> =
        found(resolved, wanted, receiver, order) { names -> names.entries.filter { order(it.key) != null }.map { it.key to it.value } }

    /** Whether [resolved]'s libraries have been read; else they are now, on another thread: they take a second or two. */
    fun isRead(resolved: KotlinAnalysis.Resolved): Boolean {
        if (!resolved.session.moduleData.platform.isJvm()) return true
        val now = reading?.takeIf { it.first == resolved.libraries } ?: (resolved.libraries to CompletableFuture.runAsync({ resolved.libraries.forEach(::index); jdk }, Dispatchers.IO.asExecutor())).also { reading = it }
        return now.second.isDone
    }

    // On the analysis' thread.
    private var reading: Pair<List<File>, CompletableFuture<Void>>? = null

    private fun found(
        resolved: KotlinAnalysis.Resolved, wanted: Wanted, receiver: ConeKotlinType?, order: (String) -> Int?,
        of: (Map<String, List<String>>) -> List<Pair<String, List<String>>>,
    ): Sequence<FqName> {
        val file = resolved.file
        val own = file.packageFqName.asString()
        val imported = file.importDirectives.mapNotNull { it.importedFqName?.let { fq -> if (it.isAllUnder) fq.asString() else fq.parent().asString() } }.toSet()
        val ranks = LinkedHashMap<FqName, Int>()
        for (other in resolved.others) for (declaration in other.declarations) {
            val name = (declaration as? KtNamedDeclaration)?.name ?: continue
            if (order(name) == null || declaration.hasModifier(KtTokens.PRIVATE_KEYWORD)) continue
            val fits = when (declaration) {
                is KtClassOrObject, is KtTypeAlias -> wanted != Wanted.MEMBER
                is KtNamedFunction, is KtProperty -> when (wanted) {
                    Wanted.TYPE -> false
                    Wanted.NAME -> true
                    Wanted.MEMBER -> (declaration as KtCallableDeclaration).receiverTypeReference != null
                }
                else -> false
            }
            if (fits) ranks[other.packageFqName.child(Name.identifier(name))] = 0
        }
        fun add(names: List<Pair<String, List<String>>>) {
            for ((name, packages) in names) for (pkg in packages) ranks.putIfAbsent(FqName(pkg).child(Name.identifier(name)), rank(pkg, imported, own))
        }
        if (resolved.session.moduleData.platform.isJvm()) {
            for (names in resolved.libraries.mapNotNull(::index) + jdk) {
                if (wanted != Wanted.MEMBER) add(of(names.classifiers))
                if (wanted == Wanted.NAME) add(of(names.callables))
                if (wanted == Wanted.MEMBER) add(of(names.extensions))
            }
        } else {
            val names = resolved.session.symbolProvider.symbolNamesProvider
            for (pkg in names.getPackageNamesWithTopLevelCallables().orEmpty()) {
                if (!isOffered(pkg)) continue
                val declared = if (wanted == Wanted.MEMBER) emptySet() else names.getTopLevelClassifierNamesInPackage(FqName(pkg)).orEmpty()
                val called = if (wanted == Wanted.TYPE) emptySet() else names.getTopLevelCallableNamesInPackage(FqName(pkg)).orEmpty()
                add((declared + called).filter { !it.isSpecial && order(it.asString()) != null }.map { it.asString() to listOf(pkg) })
            }
        }
        // Of functions and properties, the compiler says which there are for the code, and for which receiver.
        val receives = receiver?.let { KotlinCompletions.receives(resolved, it) }
        fun fits(name: FqName): Boolean {
            if (wanted == Wanted.TYPE) return true
            val callables = callables(resolved, name)
            return when {
                wanted == Wanted.MEMBER -> receives != null && callables.any(receives)
                ranks[name] == 0 || resolved.session.symbolProvider.getClassLikeSymbolByClassId(org.jetbrains.kotlin.name.ClassId.topLevel(name)) != null -> true
                else -> callables.any { it.receiverParameterSymbol == null }
            }
        }
        return ranks.entries.filter { it.key.parent().asString() != own }
            .sortedWith(compareBy<Map.Entry<FqName, Int>> { order(it.key.shortName().asString()) }.thenBy { it.value }.thenBy { it.key.asString().count { c -> c == '.' } }.thenBy { it.key.asString() })
            .asSequence().map { it.key }.filter(::fits)
    }

    /** The public functions and properties named [name] at the top level. */
    fun callables(resolved: KotlinAnalysis.Resolved, name: FqName): List<FirCallableSymbol<*>> =
        resolved.session.symbolProvider.getTopLevelCallableSymbols(name.parent(), name.shortName()).filter { it.visibility == Visibilities.Public || it.visibility == Visibilities.Internal && it.source != null }

    /** Where a library package stands: those the file already imports from, its own project's (the same first package name), Kotlin's, then Java's own, then the rest. */
    private fun rank(pkg: String, imported: Set<String>, own: String): Int = when {
        pkg in imported -> 1
        pkg.substringBefore('.') == own.substringBefore('.') -> 2
        pkg.startsWith("kotlin.") -> 3
        pkg.startsWith("java.util") || pkg.startsWith("java.io") || pkg.startsWith("java.nio") || pkg.startsWith("java.time") -> 4
        else -> 5
    }

    private fun index(library: File): Names? {
        if (!library.exists()) return null
        return libraries.getOrPut("${library.path}:${library.length()}:${library.lastModified()}") { runCatching { read(library) }.getOrDefault(Names()) }
    }

    private fun read(library: File): Names {
        val out = Names()
        fun add(entry: String, open: () -> InputStream) {
            val (pkg, name) = classOf(entry) ?: return
            if (open().use { isPublic(it) }) out.put(out.classifiers, name, pkg)
        }
        if (library.isDirectory) {
            val root = library.toPath()
            Files.walk(root).use { walk ->
                walk.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".class") }.forEach { path ->
                    add(root.relativize(path).joinToString("/")) { Files.newInputStream(path) }
                }
            }
            val modules = Files.list(root.resolve("META-INF").takeIf(Files::isDirectory) ?: return out).use { list -> list.filter { it.toString().endsWith(MODULE) }.toList() }
            for (module in modules) readCallables(out, Files.readAllBytes(module)) { root.resolve(it).takeIf(Files::isRegularFile)?.let(Files::readAllBytes) }
        } else if (library.name.endsWith(".jar")) {
            ZipFile(library).use { zip ->
                fun bytes(name: String) = zip.getEntry(name)?.let { entry -> zip.getInputStream(entry).use(InputStream::readAllBytes) }
                val modules = ArrayList<String>()
                for (entry in zip.entries()) {
                    if (entry.isDirectory) continue
                    if (entry.name.startsWith("META-INF/") && entry.name.endsWith(MODULE)) modules += entry.name
                    add(entry.name) { zip.getInputStream(entry) }
                }
                for (module in modules) readCallables(out, bytes(module)!!, ::bytes)
            }
        }
        return out
    }

    /** What the class files that [module], a library's `.kotlin_module`, lists declare outside classes, as their metadata says; [bytes]: a file of the library. */
    private fun readCallables(out: Names, module: ByteArray, bytes: (String) -> ByteArray?) {
        val version = MetadataVersion(LanguageVersion.LATEST_STABLE.major, LanguageVersion.LATEST_STABLE.minor, 0)
        val mapping = ModuleMapping.loadModuleMapping(module, "", true, true, version) {}
        for ((pkg, parts) in mapping.packageFqName2Parts) {
            if (!isOffered(pkg)) continue
            for (part in parts.parts) {
                val header = FileBasedKotlinClass.create(bytes("$part.class") ?: continue, version) { _, _, header, _ -> header } ?: continue
                val data = header.data ?: header.incompatibleData ?: continue
                val (names, declared) = JvmProtoBufUtil.readPackageDataFrom(data, header.strings ?: continue)
                fun put(flags: Int, name: Int, extension: Boolean) {
                    if (Flags.VISIBILITY.get(flags) == ProtoBuf.Visibility.PUBLIC) out.put(if (extension) out.extensions else out.callables, names.getString(name), pkg)
                }
                for (one in declared.functionList) put(one.flags, one.name, one.hasReceiverType() || one.hasReceiverTypeId())
                for (one in declared.propertyList) put(one.flags, one.name, one.hasReceiverType() || one.hasReceiverTypeId())
                for (one in declared.typeAliasList) if (Flags.VISIBILITY.get(one.flags) == ProtoBuf.Visibility.PUBLIC) out.put(out.classifiers, names.getString(one.name), pkg)
            }
        }
    }

    private const val MODULE = "." + ModuleMapping.MAPPING_FILE_EXT

    private fun readJdk(): Names {
        val out = Names()
        val root = FileSystems.getFileSystem(URI("jrt:/")).getPath("/modules")
        Files.list(root).use { modules ->
            for (module in modules) {
                Files.walk(module).use { walk ->
                    walk.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".class") }.forEach { path ->
                        val entry = module.relativize(path).joinToString("/")
                        if (!(entry.startsWith("java/") || entry.startsWith("javax/"))) return@forEach
                        val (pkg, name) = classOf(entry) ?: return@forEach
                        if (Files.newInputStream(path).use { isPublic(it) }) out.put(out.classifiers, name, pkg)
                    }
                }
            }
        }
        return out
    }

    /** Whether a package's declarations are for others to use. */
    private fun isOffered(pkg: String): Boolean =
        pkg.isNotEmpty() && pkg.split('.').none { it == "internal" } && !pkg.startsWith("sun.") && !pkg.startsWith("com.sun.") && !pkg.startsWith("jdk.")

    /** A class file's package and short name, where it is a top-level class one may import. */
    private fun classOf(entry: String): Pair<String, String>? {
        if (!entry.endsWith(".class")) return null
        val path = entry.removeSuffix(".class")
        val name = path.substringAfterLast('/')
        if ('$' in name || name == "module-info" || name == "package-info" || path.startsWith("META-INF/")) return null
        val pkg = path.substringBeforeLast('/', "").replace('/', '.')
        return if (isOffered(pkg)) pkg to name else null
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
