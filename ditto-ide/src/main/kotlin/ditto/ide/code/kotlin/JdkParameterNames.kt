package ditto.ide.code.kotlin

import org.jetbrains.kotlin.builtins.jvm.JavaToKotlinClassMap
import org.jetbrains.kotlin.com.intellij.psi.PsiArrayType
import org.jetbrains.kotlin.com.intellij.psi.PsiClass
import org.jetbrains.kotlin.com.intellij.psi.PsiClassType
import org.jetbrains.kotlin.com.intellij.psi.PsiJavaFile
import org.jetbrains.kotlin.com.intellij.psi.PsiPrimitiveType
import org.jetbrains.kotlin.com.intellij.psi.PsiType
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.StandardClassIds
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipFile

/**
 * The parameter names of the JDK's methods, which its compiled classes do not keep (a Java method's parameters read
 * from a class file are `p0`, `p1`), read from the sources the JDK ships with (`lib/src.zip`), as IntelliJ reads them:
 * a class's source is found by its package and name, and a method among its overloads by its name and its parameters'
 * types. Each class's source is read once in a process, the first time one of its methods is asked for, and kept as
 * names only; [parse] makes a Java source's tree in the analysis' environment, on the analysis' thread.
 *
 * A packaged IDE runs on a runtime image (`jlink`), which has no sources: it carries the names as an index made from
 * its JDK's sources as it is packaged ([writeIndex], `jdkParameterNames` in ditto-ide's build), read where it was
 * made from the JDK it runs on.
 */
internal class JdkParameterNames private constructor(private val sources: Sources, private val parse: (name: String, text: String) -> PsiJavaFile) {
    /** A method or constructor (named `<init>`) of the class [owner] (its name in its top-level class, `Map.Entry`). */
    private class Member(val owner: String, val name: String, val types: List<String?>, val names: List<String>)

    /** One JDK's parameter names: each top-level class's members, by its name (`java.util.ArrayList`). */
    private sealed class Sources {
        abstract fun members(className: String, parse: (name: String, text: String) -> PsiJavaFile): List<Member>?
    }

    /** The JDK's sources, each class's read the first time it is asked for. */
    private class Archive(val zip: ZipFile) : Sources() {
        /** Where each package's sources are: a JDK since 9 keeps each module's under its name (`java.base/java/util/List.java`). */
        val packages: Map<String, String> by lazy {
            val out = HashMap<String, String>()
            for (entry in zip.entries()) {
                val path = entry.name
                if (!path.endsWith(".java")) continue
                val directory = path.substringBeforeLast('/', "")
                val first = directory.substringBefore('/')
                val packagePath = if ('.' in first) directory.substringAfter('/', "") else directory
                out.putIfAbsent(packagePath.replace('/', '.'), if (packagePath == directory) "" else "$first/")
            }
            out
        }
        val classes = ConcurrentHashMap<String, List<Member>>()

        override fun members(className: String, parse: (name: String, text: String) -> PsiJavaFile): List<Member>? {
            classes[className]?.let { return it }
            val packageName = className.substringBeforeLast('.', "")
            val module = packages[packageName] ?: return null
            val entry = zip.getEntry(module + className.replace('.', '/') + ".java") ?: return null
            val text = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
            return read(parse(className.substringAfterLast('.') + ".java", text)).also { classes[className] = it }
        }
    }

    /** The names an index carries ([writeIndex]), each class's by its name. */
    private class Index(val classes: Map<String, List<Member>>) : Sources() {
        override fun members(className: String, parse: (name: String, text: String) -> PsiJavaFile): List<Member>? = classes[className]
    }

    /** The names of [function]'s parameters, in order, where it is a JDK method or constructor whose source says them. */
    fun names(function: FirFunctionSymbol<*>): List<String>? {
        val owner = function.callableId.classId ?: return null
        // A class Kotlin maps (`kotlin.collections.MutableList`) is the Java one's (`java.util.List`).
        val classId = JavaToKotlinClassMap.mapKotlinToJava(owner.asSingleFqName().toUnsafe()) ?: owner
        val top = classId.outermostClassId
        val members = sources.members(top.asSingleFqName().asString(), parse) ?: return null
        val name = if (function is FirConstructorSymbol) "<init>" else function.name.asString()
        val parameters = function.valueParameterSymbols
        val types = parameters.map { javaName(it.resolvedReturnType) }
        val candidates = members.filter { m ->
            m.owner == classId.relativeClassName.asString() && m.name == name && m.types.size == types.size &&
                m.types.indices.all { i -> m.types[i] == null || types[i] == null || m.types[i] == types[i] }
        }
        return candidates.map { it.names }.distinct().singleOrNull()
    }

    companion object {
        private val opened = ConcurrentHashMap<File, Archive>()

        /** The index a packaged IDE carries, as a resource beside this class. */
        private const val INDEX = "jdk-parameter-names.gz"

        /** What an index's first line starts with; its version is the format's, bumped when what it writes changes. */
        private const val HEADER = "moonshine JDK parameter names 1"

        /** The sources the JDK at [home] ships, or null where it ships none (a runtime image made by `jlink`). */
        fun sources(home: File): File? = listOf(File(home, "lib/src.zip"), File(home, "src.zip")).firstOrNull { it.isFile }

        private val carried: Index? by lazy {
            JdkParameterNames::class.java.getResourceAsStream(INDEX)?.let { readIndex(it, System.getProperty("java.runtime.version")) }
        }

        /** The index [stream] holds ([writeIndex]), where it was made from the JDK whose `java.runtime.version` is [version]. */
        private fun readIndex(stream: InputStream, version: String): Index? = GZIPInputStream(stream).bufferedReader().use { reader ->
            // Made from another JDK, its names may not be this one's.
            if (reader.readLine() != "$HEADER $version") return null
            val classes = HashMap<String, MutableList<Member>>()
            var current: MutableList<Member>? = null
            for (line in reader.lineSequence()) {
                if (line.startsWith("C ")) { current = classes.getOrPut(line.substring(2)) { ArrayList() }; continue }
                val (owner, name, types, names) = line.split('\t')
                current?.add(Member(owner, name, if (types.isEmpty()) emptyList() else types.split(',').map { it.takeUnless { t -> t == "?" } }, if (names.isEmpty()) emptyList() else names.split(',')))
            }
            Index(classes)
        }

        /** The names the index [stream] holds ([writeIndex]), where it was made from the JDK whose version is [version]. */
        internal fun ofIndex(stream: InputStream, version: String): JdkParameterNames? =
            readIndex(stream, version)?.let { index -> JdkParameterNames(index) { _, _ -> error("an index is read, not parsed") } }

        /**
         * The names of the JDK at [home]: from its sources, or, where it has none, from the index this IDE was packaged
         * with, where that was made from this JDK; null where neither is had.
         */
        fun of(home: File, parse: (name: String, text: String) -> PsiJavaFile): JdkParameterNames? {
            val zip = sources(home)
            val sources = if (zip != null) opened.computeIfAbsent(zip.canonicalFile) { Archive(ZipFile(it)) } else carried ?: return null
            return JdkParameterNames(sources, parse)
        }

        /**
         * Writes the index of the JDK sources [zip] to [out], for the JDK whose `java.runtime.version` is [version], each
         * source parsed by [parse]: the classes [include] takes, by default the API game code calls (`java.`, `javax.`).
         */
        fun writeIndex(
            zip: File, version: String, out: OutputStream, parse: (name: String, text: String) -> PsiJavaFile,
            include: (className: String) -> Boolean = { it.startsWith("java.") || it.startsWith("javax.") },
        ) {
            ZipFile(zip).use { archive ->
                GZIPOutputStream(out).bufferedWriter().use { writer ->
                    writer.write("$HEADER $version\n")
                    for (entry in archive.entries().asSequence().sortedBy { it.name }) {
                        val path = entry.name
                        val module = path.substringBefore('/')
                        if (!path.endsWith(".java") || !module.startsWith("java.") || path.endsWith("/module-info.java") || path.endsWith("/package-info.java")) continue
                        val className = path.substringAfter('/').removeSuffix(".java").replace('/', '.')
                        if (!include(className)) continue
                        val text = archive.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                        val members = read(parse(className.substringAfterLast('.') + ".java", text)).filter { it.names.isNotEmpty() }
                        if (members.isEmpty()) continue
                        writer.write("C $className\n")
                        for (m in members) writer.write("${m.owner}\t${m.name}\t${m.types.joinToString(",") { it ?: "?" }}\t${m.names.joinToString(",")}\n")
                    }
                }
            }
        }

        /** The members of the classes a Java source declares, nested classes' by their names in the top-level one's. */
        private fun read(file: PsiJavaFile): List<Member> {
            val out = ArrayList<Member>()
            fun visit(c: PsiClass, owner: String) {
                for (method in c.methods) {
                    val parameters = method.parameterList.parameters
                    out += Member(owner, if (method.isConstructor) "<init>" else method.name, parameters.map { javaName(it.type) }, parameters.map { it.name })
                }
                for (inner in c.innerClasses) visit(inner, "$owner.${inner.name}")
            }
            for (c in file.classes) visit(c, c.name ?: continue)
            return out
        }

        /** A Java type as its source writes it, without type arguments: `List`, `int`, `E`, `Object[]`. */
        private fun javaName(type: PsiType): String? = when (type) {
            // A vararg (`Object...`) is an array.
            is PsiArrayType -> javaName(type.componentType)?.let { "$it[]" }
            is PsiPrimitiveType -> type.name
            is PsiClassType -> type.className
            else -> null
        }

        /** The Java type a parameter of [type] has in its source, as [javaName] writes it (a vararg's, an array); null where it cannot be told. */
        private fun javaName(type: ConeKotlinType): String? {
            val flexible = type is ConeFlexibleType
            return when (val t = if (type is ConeFlexibleType) type.lowerBound else type) {
                is ConeTypeParameterType -> t.lookupTag.name.asString()
                is ConeClassLikeType -> {
                    val classId = t.lookupTag.classId
                    arrayElement(t)?.let { return "$it[]" }
                    // A Java `int` is Kotlin's `Int`; its `Integer`, `Int!`.
                    if (!flexible) PRIMITIVES[classId]?.let { return it }
                    (JavaToKotlinClassMap.mapKotlinToJava(classId.asSingleFqName().toUnsafe()) ?: classId).shortClassName.asString()
                }
                else -> null
            }
        }

        /** An array type's element as Java writes it, or null where [type] is no array. */
        private fun arrayElement(type: ConeClassLikeType): String? {
            val classId = type.lookupTag.classId
            StandardClassIds.elementTypeByPrimitiveArrayType[classId]?.let { return PRIMITIVES[it] }
            if (classId != StandardClassIds.Array) return null
            val element = (type.typeArguments.singleOrNull() as? ConeKotlinTypeProjection)?.type ?: return null
            return javaName(element)
        }

        private val PRIMITIVES: Map<ClassId, String> = mapOf(
            StandardClassIds.Int to "int", StandardClassIds.Long to "long", StandardClassIds.Short to "short", StandardClassIds.Byte to "byte",
            StandardClassIds.Char to "char", StandardClassIds.Boolean to "boolean", StandardClassIds.Float to "float", StandardClassIds.Double to "double",
        )
    }
}
