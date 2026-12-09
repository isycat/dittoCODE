package ditto.ide.toml

import ditto.ide.toml.TomlTables.Leaf
import ditto.ide.toml.TomlTables.Node
import ditto.ide.toml.TomlTables.Table

/**
 * A Gradle version catalog (`gradle/libs.versions.toml`, any `*.versions.toml`), read as Gradle 9 reads it
 * (`TomlCatalogFileParser`, `DefaultVersionCatalogBuilder`): its versions, libraries, plugins and bundles, the
 * references between them (`version.ref`, a bundle's libraries), and every problem Gradle would stop the build on, each
 * where it stands. Aliases are compared as Gradle normalizes them: `-` and `_` read as `.`.
 */
class TomlCatalog private constructor(
    /** Each section's aliases, normalized, with the key that defines each. */
    val versions: Map<String, TomlSyntax.KeyPart>,
    val libraries: Map<String, TomlSyntax.KeyPart>,
    val plugins: Map<String, TomlSyntax.KeyPart>,
    val bundles: Map<String, TomlSyntax.KeyPart>,
    /** Each string naming a version or a library, in the text's order. */
    val references: List<Reference>,
    val problems: List<TomlError>,
) {
    enum class Section(val key: String) { VERSIONS("versions"), LIBRARIES("libraries"), PLUGINS("plugins"), BUNDLES("bundles") }

    /** A string naming an alias of [section]: its range (the quotes included), and the alias, normalized. */
    class Reference(val start: Int, val end: Int, val section: Section, val alias: String)

    /** The aliases of [section]. */
    fun aliases(section: Section): Map<String, TomlSyntax.KeyPart> = when (section) {
        Section.VERSIONS -> versions
        Section.LIBRARIES -> libraries
        Section.PLUGINS -> plugins
        Section.BUNDLES -> bundles
    }

    /** The reference whose string holds [offset]. */
    fun referenceAt(offset: Int): Reference? = references.firstOrNull { offset > it.start && offset < it.end }

    /** Where the alias the reference at [offset] names is defined. */
    fun definitionAt(offset: Int): TomlSyntax.KeyPart? = referenceAt(offset)?.let { aliases(it.section)[it.alias] }

    /**
     * The alias at [offset] (its definition's key, or a reference to it), with its section: what Find Usages lists the
     * references of.
     */
    fun aliasAt(offset: Int): Pair<Section, String>? {
        referenceAt(offset)?.let { return it.section to it.alias }
        for (section in Section.entries) for ((alias, key) in aliases(section)) if (offset >= key.start && offset <= key.end) return section to alias
        return null
    }

    /** The references to [alias] of [section]. */
    fun usages(section: Section, alias: String): List<Reference> = references.filter { it.section == section && it.alias == alias }

    companion object {
        /** Whether a file named [name] is a version catalog. */
        fun isCatalog(name: String): Boolean = name.endsWith(".versions.toml")

        private const val FORMAT = "1.1"
        private val TOP = setOf("metadata", "libraries", "bundles", "versions", "plugins")
        private val LIBRARY_KEYS = setOf("group", "name", "version", "module")
        private val PLUGIN_KEYS = setOf("id", "version")
        private val VERSION_KEYS = setOf("ref", "require", "strictly", "prefer", "reject", "rejectAll")
        private val ALIAS = Regex("""[a-z]([a-zA-Z0-9_.\-])+""")
        private val FORBIDDEN_LIBRARY_PREFIXES = listOf("bundles", "versions", "plugins")
        private val RESERVED = setOf("extensions", "convention")

        /** An alias as Gradle compares it. */
        fun normalize(alias: String): String = alias.replace('-', '.').replace('_', '.')

        fun read(tables: TomlTables): TomlCatalog = Reader(tables.root).read()

        /** Completion at a place: the offers, and where the word they replace starts. */
        class Offers(val from: Int, val words: List<String>, val kind: Section?)

        private val NAME = "[A-Za-z0-9_.\\-]*"
        private val VERSION_REF = Regex("""(?:version\s*\.\s*ref|\bref)\s*=\s*"($NAME)$""")
        private val OPEN_STRING = Regex(""""($NAME)$""")
        private val VERSION_TABLE_KEY = Regex("""version\s*=\s*\{[^}]*[{,]\s*([A-Za-z]*)$""")
        private val TABLE_KEY = Regex("""[{,]\s*([A-Za-z]*)$""")
        private val HEADER = Regex("""^\s*\[([a-z]*)$""")

        /**
         * What completes at [offset] of [text], a catalog: in a `version.ref` string the versions' aliases, in a
         * bundle's array the libraries', in a library's or plugin's inline table its keys, in a version table its keys,
         * and in a header the sections not yet there; none elsewhere.
         */
        fun offers(text: String, offset: Int): Offers? {
            val lineStart = text.lastIndexOf('\n', offset - 1) + 1
            val before = text.substring(lineStart, offset)
            val syntax = TomlSyntax.read(text)
            val tables = TomlTables.of(syntax)
            val section = syntax.statements.lastOrNull { it is TomlSyntax.Header && it.end <= lineStart }?.let { (it as TomlSyntax.Header).key.toString() }
            fun names(of: Section) = (tables.root[of.key] as? Table)?.entries?.keys?.toList().orEmpty()
            HEADER.find(before)?.let { m ->
                return Offers(offset - m.groupValues[1].length, listOf("versions", "libraries", "bundles", "plugins", "metadata").filter { tables.root[it] == null }, null)
            }
            VERSION_REF.find(before)?.let { m -> return Offers(offset - m.groupValues[1].length, names(Section.VERSIONS), Section.VERSIONS) }
            if (section == "bundles" && before.count { it == '"' } % 2 == 1) OPEN_STRING.find(before)?.let { m ->
                return Offers(offset - m.groupValues[1].length, names(Section.LIBRARIES), Section.LIBRARIES)
            }
            if (before.count { it == '"' } % 2 == 1) return null
            VERSION_TABLE_KEY.find(before)?.let { m -> return Offers(offset - m.groupValues[1].length, VERSION_KEYS.filter { it != "ref" || section != "versions" }, null) }
            if (section == "libraries" || section == "plugins") TABLE_KEY.find(before)?.let { m ->
                val keys = if (section == "libraries") LIBRARY_KEYS else PLUGIN_KEYS
                return Offers(offset - m.groupValues[1].length, keys.toList(), null)
            }
            return null
        }
    }

    private class Reader(val root: Table) {
        val problems = ArrayList<TomlError>()
        val references = ArrayList<Reference>()

        /** A problem at [node]: a value where it is one, else its key. */
        fun problem(node: Node?, message: String) {
            val at = (node as? Leaf)?.value?.let { it.start to it.end } ?: node?.key?.let { it.start to it.end } ?: (0 to 0)
            problems += TomlError(at.first, at.second, message)
        }

        fun string(node: Node?): String? = ((node as? Leaf)?.value as? TomlSyntax.StringValue)?.value

        fun read(): TomlCatalog {
            for ((name, node) in root.entries) if (name !in TOP) problem(node, "'$name' is no part of a version catalog: it holds ${TOP.sorted().joinToString(", ")}.")
            (root["metadata"] as? Table)?.let { metadata ->
                val format = (metadata["format"] as? Table)?.get("version")
                val value = string(format)
                if (format != null && value != FORMAT) problem(format, "Gradle reads version catalogs of format $FORMAT, not ${value ?: "this"}.")
            }
            val versions = section("versions", library = false)
            val libraries = section("libraries", library = true)
            val plugins = section("plugins", library = false)
            val bundles = section("bundles", library = false)
            sectionTable("versions")?.entries?.values?.forEach(::version)
            sectionTable("libraries")?.entries?.values?.forEach { library(it, versions) }
            sectionTable("plugins")?.entries?.values?.forEach { plugin(it, versions) }
            sectionTable("bundles")?.entries?.values?.forEach { bundle(it, libraries) }
            return TomlCatalog(versions, libraries, plugins, bundles, references.sortedBy { it.start }, problems.sortedBy { it.start })
        }

        fun sectionTable(name: String): Table? = when (val node = root[name]) {
            null -> null
            is Table -> node
            else -> { problem(node, "'$name' is a table of aliases."); null }
        }

        /** A section's aliases, each checked as Gradle checks an alias. */
        fun section(name: String, library: Boolean): Map<String, TomlSyntax.KeyPart> {
            val table = root[name] as? Table ?: return emptyMap()
            val out = LinkedHashMap<String, TomlSyntax.KeyPart>()
            for ((alias, node) in table.entries) {
                val key = node.key ?: continue
                val normal = normalize(alias)
                when {
                    !ALIAS.matches(alias) -> problemKey(node, "'$alias' is no alias Gradle takes: it starts with a lower-case letter, then letters, digits, '-', '_' or '.'.")
                    library && FORBIDDEN_LIBRARY_PREFIXES.any { normal == it || normal.startsWith("$it.") } -> problemKey(node, "A library's alias cannot start with ${FORBIDDEN_LIBRARY_PREFIXES.joinToString(", ") { "'$it'" }}.")
                    normal in RESERVED || normal.split('.').contains("class") -> problemKey(node, "'$alias' is a name Gradle keeps for itself: its accessors could not be made.")
                }
                if (out.put(normal, key) != null) problemKey(node, "'$alias' is the same alias as one before it, as Gradle reads '-', '_' and '.' alike.")
            }
            return out
        }

        /** A problem at [node]'s key. */
        fun problemKey(node: Node, message: String) {
            val key = node.key
            problems += TomlError(key?.start ?: 0, key?.end ?: 0, message)
        }

        fun version(node: Node) {
            when (node) {
                is Leaf -> if (string(node) == null) problem(node, "A version is a string, or a table of require, strictly, prefer, reject and rejectAll.")
                else if (string(node)!!.isEmpty()) problem(node, "A version cannot be empty.")
                is Table -> richVersion(node, allowRef = false)
                else -> problemKey(node, "A version is a string, or a table of require, strictly, prefer, reject and rejectAll.")
            }
        }

        fun richVersion(table: Table, allowRef: Boolean, versions: Map<String, TomlSyntax.KeyPart> = emptyMap()) {
            for ((name, value) in table.entries) {
                when (name) {
                    "ref" -> if (!allowRef) continue else reference(value, Section.VERSIONS, versions, "version")
                    "require", "strictly", "prefer" -> if (string(value) == null) problem(value, "'$name' is a string.") else if (string(value)!!.isEmpty()) problem(value, "'$name' cannot be empty.")
                    "reject" -> if (value !is TomlTables.Array || value.items.any { string(it) == null }) problem(value, "'reject' is an array of strings.")
                    "rejectAll" -> if (((value as? Leaf)?.value !is TomlSyntax.BoolValue)) problem(value, "'rejectAll' is a boolean.")
                    else -> if (allowRef) problemKey(value, "A version holds ${VERSION_KEYS.joinToString(", ")}: not '$name'.")
                }
            }
        }

        /** A string naming an alias of [section], checked to exist among [aliases]. */
        fun reference(node: Node, section: Section, aliases: Map<String, TomlSyntax.KeyPart>, what: String) {
            val value = (node as? Leaf)?.value as? TomlSyntax.StringValue
            if (value == null) { problem(node, "A $what reference is a string."); return }
            val alias = normalize(value.value)
            references += Reference(value.start, value.end, section, alias)
            if (alias !in aliases) {
                val known = aliases.keys.sorted()
                problem(node, "No ${section.key} alias '${value.value}' in this catalog" + if (known.isEmpty()) "." else ": it has ${known.joinToString(", ")}.")
            }
        }

        fun versionOf(owner: Table, versions: Map<String, TomlSyntax.KeyPart>) {
            when (val version = owner["version"]) {
                null -> {}
                is Leaf -> if (string(version) == null) problem(version, "A version is a string, or a table such as { ref = \"name\" }.")
                is Table -> richVersion(version, allowRef = true, versions = versions)
                else -> problemKey(version, "A version is a string, or a table such as { ref = \"name\" }.")
            }
        }

        fun library(node: Node, versions: Map<String, TomlSyntax.KeyPart>) {
            when (node) {
                is Leaf -> {
                    val notation = string(node) ?: return problem(node, "A library is a string 'group:name:version', or a table of module or group and name, and version.")
                    val parts = notation.split(':').map(String::trim)
                    if (parts.size != 3) problem(node, "'$notation' is no dependency notation: 'group:name:version'" + if (parts.size == 2) ", or without a version, { module = \"$notation\" }." else ".")
                    else if (parts.any(String::isEmpty)) problem(node, "No part of '$notation' can be empty.")
                }
                is Table -> {
                    for ((name, value) in node.entries) if (name !in LIBRARY_KEYS) problemKey(value, "A library holds ${LIBRARY_KEYS.joinToString(", ")}: not '$name'.")
                    val module = node["module"]
                    if (module != null) {
                        val notation = string(module)
                        if (notation == null) problem(module, "'module' is a string 'group:name'.")
                        else if (notation.split(':').let { parts -> parts.size != 2 || parts.any { it.isBlank() } }) problem(module, "'$notation' is no module notation: 'group:name'.")
                    } else {
                        for (part in listOf("group", "name")) {
                            val value = node[part]
                            if (value == null) problemKey(node, "The library has no '$part': give 'module', or 'group' and 'name'.")
                            else if (string(value) == null) problem(value, "'$part' is a string.")
                        }
                    }
                    versionOf(node, versions)
                }
                else -> problemKey(node, "A library is a string 'group:name:version', or a table.")
            }
        }

        fun plugin(node: Node, versions: Map<String, TomlSyntax.KeyPart>) {
            when (node) {
                is Leaf -> {
                    val notation = string(node) ?: return problem(node, "A plugin is a string 'id:version', or a table of id and version.")
                    if (notation.split(':').let { parts -> parts.size != 2 || parts.any { it.isBlank() } }) problem(node, "'$notation' is no plugin notation: 'id:version'.")
                }
                is Table -> {
                    for ((name, value) in node.entries) if (name !in PLUGIN_KEYS) problemKey(value, "A plugin holds id and version: not '$name'.")
                    val id = node["id"]
                    if (id == null) problemKey(node, "The plugin has no 'id'.") else if (string(id) == null) problem(id, "'id' is a string.")
                    versionOf(node, versions)
                }
                else -> problemKey(node, "A plugin is a string 'id:version', or a table.")
            }
        }

        fun bundle(node: Node, libraries: Map<String, TomlSyntax.KeyPart>) {
            if (node !is TomlTables.Array) return problem(node, "A bundle is an array of library aliases.")
            for (item in node.items) reference(item, Section.LIBRARIES, libraries, "library")
        }
    }
}
