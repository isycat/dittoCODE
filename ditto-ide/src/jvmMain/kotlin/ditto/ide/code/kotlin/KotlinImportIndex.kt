@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class, org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class)

package ditto.ide.code.kotlin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import org.jetbrains.kotlin.config.LanguageVersion
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.utils.visibility
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.load.kotlin.FileBasedKotlinClass
import org.jetbrains.kotlin.load.kotlin.header.KotlinClassHeader
import org.jetbrains.kotlin.metadata.ProtoBuf
import org.jetbrains.kotlin.metadata.deserialization.Flags
import org.jetbrains.kotlin.metadata.deserialization.MetadataVersion
import org.jetbrains.kotlin.metadata.jvm.deserialization.JvmProtoBufUtil
import org.jetbrains.kotlin.metadata.jvm.deserialization.ModuleMapping
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.platform.jvm.isJvm
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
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

        /** Functions and properties of a receiver; one an object declares (`Duration.Companion.seconds`) by the object as its package. */
        val extensions = HashMap<String, List<String>>()

        fun put(into: HashMap<String, List<String>>, name: String, pkg: String) {
            val known = into[name]
            if (known == null) into[name] = listOf(pkg) else if (pkg !in known) into[name] = known + pkg
        }
    }

    /** What is looked for: a name written alone as a type, or anywhere else, or one of a receiver (after a dot, an infix function, an operator). */
    enum class Wanted { TYPE, NAME, MEMBER }

    private val libraries = ConcurrentHashMap<String, Names>()

    private val jdk: Names by lazy { runCatching { readJdk() }.getOrDefault(Names()) }

    /** What objects of klibs declare for a receiver: by the klibs, as reading their classes takes a while. */
    private val objects = ConcurrentHashMap<List<File>, Names>()

    /**
     * The names [name] may be imported as, most likely first, given the file's own imports; of a receiver, those for one of
     * the types [receivers]: what stands before the dot, or for a name alone, what is `this` there.
     */
    fun candidates(name: String, resolved: KotlinAnalysis.Resolved, wanted: Wanted, receivers: List<ConeKotlinType> = emptyList()): List<FqName> =
        found(resolved, wanted, receivers, { if (it == name) 0 else null }) { names, emit -> names[name]?.let { emit(name, it) } }.toList()

    /** [candidates] of every name, by its [order]; of none where that is null. */
    fun matching(resolved: KotlinAnalysis.Resolved, wanted: Wanted, receivers: List<ConeKotlinType>, order: (String) -> Int?): Sequence<FqName> =
        found(resolved, wanted, receivers, order) { names, emit ->
            for ((key, pkgs) in names) if (order(key) != null) emit(key, pkgs)
        }

    /** Whether [resolved]'s libraries have been read; else they are now, on another thread: they take a second or two. */
    fun isRead(resolved: KotlinAnalysis.Resolved): Boolean {
        if (!resolved.session.moduleData.platform.isJvm()) return true
        val now = reading?.takeIf { it.first == resolved.libraries } ?: (resolved.libraries to CompletableFuture.runAsync({ resolved.libraries.forEach(::index); jdk }, Dispatchers.IO.asExecutor())).also { reading = it }
        return now.second.isDone
    }

    // On the analysis' thread.
    private var reading: Pair<List<File>, CompletableFuture<Void>>? = null

    private fun found(
        resolved: KotlinAnalysis.Resolved, wanted: Wanted, receivers: List<ConeKotlinType>, order: (String) -> Int?,
        visit: (Map<String, List<String>>, (String, List<String>) -> Unit) -> Unit,
    ): Sequence<FqName> {
        val file = resolved.file
        val own = file.packageFqName.asString()
        val imported = file.importDirectives.mapNotNull { it.importedFqName?.let { fq -> if (it.isAllUnder) fq.asString() else fq.parent().asString() } }.toSet()
        val ranks = LinkedHashMap<FqName, Int>()
        val extended = wanted == Wanted.MEMBER || wanted == Wanted.NAME && receivers.isNotEmpty()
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
        if (extended) for (each in resolved.others + file) extensionsInObjects(each.declarations) { of, name -> if (order(name) != null) ranks[of.child(Name.identifier(name))] = 0 }
        val pkgFqNames = HashMap<String, FqName>(64)
        val pkgRanks = HashMap<String, Int>(64)
        fun add(map: Map<String, List<String>>) = visit(map) { name, packages ->
            val ident = Name.identifier(name)
            for (pkg in packages) {
                val fq = pkgFqNames.getOrPut(pkg) { FqName(pkg) }
                val r = pkgRanks.getOrPut(pkg) { rank(pkg, imported, own) }
                ranks.putIfAbsent(fq.child(ident), r)
            }
        }
        fun addLibrary(names: Names) {
            if (wanted != Wanted.MEMBER) add(names.classifiers)
            if (wanted == Wanted.NAME) add(names.callables)
            if (extended) add(names.extensions)
        }
        if (resolved.session.moduleData.platform.isJvm()) {
            for (lib in resolved.libraries) index(lib)?.let(::addLibrary)
            addLibrary(jdk)
        } else {
            val names = resolved.session.symbolProvider.symbolNamesProvider
            for (pkg in names.getPackageNamesWithTopLevelCallables().orEmpty()) {
                if (!isOffered(pkg)) continue
                val fq = pkgFqNames.getOrPut(pkg) { FqName(pkg) }
                val r = pkgRanks.getOrPut(pkg) { rank(pkg, imported, own) }
                if (wanted != Wanted.MEMBER) for (ident in names.getTopLevelClassifierNamesInPackage(fq).orEmpty()) {
                    if (!ident.isSpecial && order(ident.asString()) != null) ranks.putIfAbsent(fq.child(ident), r)
                }
                if (wanted != Wanted.TYPE) for (ident in names.getTopLevelCallableNamesInPackage(fq).orEmpty()) {
                    if (!ident.isSpecial && order(ident.asString()) != null) ranks.putIfAbsent(fq.child(ident), r)
                }
            }
            if (extended) add(objects.getOrPut(resolved.libraries) { readObjects(resolved.session) }.extensions)
        }
        // Of functions and properties, the compiler says which there are for the code, and for which receiver.
        val receives = receivers.map { KotlinCompletions.receives(resolved, it) }
        fun fits(name: FqName): Boolean {
            if (wanted == Wanted.TYPE) return true
            val callables = callables(resolved, name)
            return when {
                callables.any { callable -> receives.any { it(callable) } } -> true
                wanted == Wanted.MEMBER -> false
                resolved.session.symbolProvider.getClassLikeSymbolByClassId(ClassId.topLevel(name)) != null -> true
                else -> callables.any { it.receiverParameterSymbol == null }
            }
        }
        return ranks.entries.filter { it.key.parent().asString() != own }
            .sortedWith(compareBy<Map.Entry<FqName, Int>> { order(it.key.shortName().asString()) }.thenBy { it.value }.thenBy { it.key.asString().count { c -> c == '.' } }.thenBy { it.key.asString() })
            .asSequence().map { it.key }.filter(::fits)
    }

    /** The public functions and properties [name] imports: those at the top level, or an object's. */
    fun callables(resolved: KotlinAnalysis.Resolved, name: FqName): List<FirCallableSymbol<*>> =
        resolved.session.symbolProvider.getTopLevelCallableSymbols(name.parent(), name.shortName()).ifEmpty {
            objectAt(resolved, name.parent())?.let { of -> named(resolved, of, name.shortName()) }.orEmpty()
        }.filter { it.visibility == Visibilities.Public || it.visibility == Visibilities.Internal && it.source != null }

    /** The object, or companion, [name] names, where all may use it. */
    fun objectAt(resolved: KotlinAnalysis.Resolved, name: FqName): FirRegularClassSymbol? {
        val provider = resolved.session.symbolProvider
        val path = name.pathSegments()
        // The classes' names, from the last alone to all but the first package's.
        for (classes in 1..path.size) {
            val pkg = FqName.fromSegments(path.dropLast(classes).map(Name::asString))
            val id = path.takeLast(classes).let { names -> names.drop(1).fold(ClassId(pkg, names.first())) { outer, nested -> outer.createNestedClassId(nested) } }
            val found = provider.getClassLikeSymbolByClassId(id) as? FirRegularClassSymbol ?: continue
            val usable = generateSequence(id) { it.outerClassId }.all { each ->
                (provider.getClassLikeSymbolByClassId(each) as? FirRegularClassSymbol)?.let { it.rawStatus.visibility == Visibilities.Public || it.rawStatus.visibility == Visibilities.Internal && it.source != null } == true
            }
            return found.takeIf { usable && it.classKind == ClassKind.OBJECT }
        }
        return null
    }

    /** The functions and properties [of], an object, declares by [name]. */
    private fun named(resolved: KotlinAnalysis.Resolved, of: FirRegularClassSymbol, name: Name): List<FirCallableSymbol<*>> {
        val out = ArrayList<FirCallableSymbol<*>>()
        val scope = of.unsubstitutedScope(resolved.session, resolved.scopeSession, false, FirResolvePhase.STATUS)
        scope.processFunctionsByName(name) { out += it }
        scope.processPropertiesByName(name) { out += it }
        return out
    }

    /** Gives [add] what the objects among [declarations], and in their classes, declare for a receiver: the object's name and its own. */
    private fun extensionsInObjects(declarations: List<KtDeclaration>, add: (FqName, String) -> Unit) {
        for (declaration in declarations) {
            if (declaration !is KtClassOrObject || declaration.hasModifier(KtTokens.PRIVATE_KEYWORD)) continue
            val name = declaration.fqName
            if (declaration is KtObjectDeclaration && name != null) for (member in declaration.declarations) {
                if ((member is KtNamedFunction || member is KtProperty) && (member as KtCallableDeclaration).receiverTypeReference != null && !member.hasModifier(KtTokens.PRIVATE_KEYWORD)) add(name, member.name ?: continue)
            }
            extensionsInObjects(declaration.declarations, add)
        }
    }

    /** What the objects of [session]'s klibs declare for a receiver. */
    private fun readObjects(session: FirSession): Names {
        val out = Names()
        val provider = session.symbolProvider
        fun read(symbol: FirRegularClassSymbol) {
            if (symbol.origin != FirDeclarationOrigin.Library || symbol.rawStatus.visibility != Visibilities.Public) return
            val nested = symbol.fir.declarations.mapNotNull { declaration ->
                if (declaration is FirCallableDeclaration && symbol.classKind == ClassKind.OBJECT && declaration.receiverParameter != null && declaration.status.visibility == Visibilities.Public) {
                    declaration.symbol.callableId?.callableName?.let { out.put(out.extensions, it.asString(), symbol.classId.asSingleFqName().asString()) }
                }
                (declaration as? FirRegularClass)?.symbol
            }
            nested.forEach(::read)
        }
        val names = provider.symbolNamesProvider
        for (pkg in names.getPackageNamesWithTopLevelCallables().orEmpty()) {
            if (!isOffered(pkg)) continue
            for (name in names.getTopLevelClassifierNamesInPackage(FqName(pkg)).orEmpty()) (provider.getClassLikeSymbolByClassId(ClassId(FqName(pkg), name)) as? FirRegularClassSymbol)?.let(::read)
        }
        return out
    }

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
            val top = classOf(entry)
            if (top == null && !isCompanion(entry)) return
            val head = open().use(::head)?.takeIf { it.public } ?: return
            if (top != null) out.put(out.classifiers, top.second, top.first)
            // A companion's instance is a field of its class, any other object's its own.
            if (head.kotlin && (head.instance || top == null)) readObject(out, open().use(InputStream::readAllBytes))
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

    /** What the class file [bytes], where it is of a public object, declares for a receiver, as its metadata says. */
    private fun readObject(out: Names, bytes: ByteArray) {
        val header = FileBasedKotlinClass.create(bytes, version) { _, _, header, _ -> header }?.takeIf { it.kind == KotlinClassHeader.Kind.CLASS } ?: return
        val (names, declared) = JvmProtoBufUtil.readClassDataFrom(header.data ?: header.incompatibleData ?: return, header.strings ?: return)
        val kind = Flags.CLASS_KIND.get(declared.flags)
        if (kind != ProtoBuf.Class.Kind.OBJECT && kind != ProtoBuf.Class.Kind.COMPANION_OBJECT || Flags.VISIBILITY.get(declared.flags) != ProtoBuf.Visibility.PUBLIC) return
        val name = names.getQualifiedClassName(declared.fqName).replace('/', '.')
        fun put(flags: Int, member: Int, extension: Boolean) {
            if (extension && Flags.VISIBILITY.get(flags) == ProtoBuf.Visibility.PUBLIC) out.put(out.extensions, names.getString(member), name)
        }
        for (one in declared.functionList) put(one.flags, one.name, one.hasReceiverType() || one.hasReceiverTypeId())
        for (one in declared.propertyList) put(one.flags, one.name, one.hasReceiverType() || one.hasReceiverTypeId())
    }

    /** The metadata's version read up to: the compiler's own. */
    private val version = MetadataVersion(LanguageVersion.LATEST_STABLE.major, LanguageVersion.LATEST_STABLE.minor, 0)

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
                        if (Files.newInputStream(path).use(::head)?.public == true) out.put(out.classifiers, name, pkg)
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

    /** Whether [entry] is the class file of a class's companion: of the objects in classes, those that declare extensions for others, and quick to tell. */
    private fun isCompanion(entry: String): Boolean {
        if (!entry.endsWith("\$Companion.class") || entry.startsWith("META-INF/")) return false
        val path = entry.removeSuffix(".class")
        val names = path.substringAfterLast('/').split('$')
        return names.size > 1 && names.none { it.isEmpty() || it[0].isDigit() } && isOffered(path.substringBeforeLast('/', "").replace('/', '.'))
    }

    /** What a class file says up to its access flags: whether it is [public], of [kotlin], and names an [instance] as an object's does. */
    private class Head(val public: Boolean, val kotlin: Boolean, val instance: Boolean)

    /** The class file's head (it is read as far as its access flags, past the constant pool). */
    private fun head(stream: InputStream): Head? {
        val input = DataInputStream(stream.buffered())
        if (input.readInt() != 0xCAFEBABE.toInt()) return null
        input.readUnsignedShort()
        input.readUnsignedShort()
        var count = input.readUnsignedShort() - 1
        var kotlin = false
        var instance = false
        while (count > 0) {
            when (input.readUnsignedByte()) {
                1 -> when (val length = input.readUnsignedShort()) {
                    INSTANCE.length -> if (input.readNBytes(length).decodeToString() == INSTANCE) instance = true
                    METADATA.length -> if (input.readNBytes(length).decodeToString() == METADATA) kotlin = true
                    else -> input.skipNBytes(length.toLong())
                }
                3, 4, 9, 10, 11, 12, 17, 18 -> input.skipNBytes(4)
                5, 6 -> { input.skipNBytes(8); count-- }
                7, 8, 16, 19, 20 -> input.skipNBytes(2)
                15 -> input.skipNBytes(3)
                else -> return null
            }
            count--
        }
        return Head(input.readUnsignedShort() and 0x0001 != 0, kotlin, instance)
    }

    private const val INSTANCE = "INSTANCE"
    private const val METADATA = "Lkotlin/Metadata;"
}
