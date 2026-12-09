package ditto.ide.structure

import ditto.ide.SlangDeclarationReader
import ditto.ide.SlangSymbolKind

/**
 * Slang's structure as slangd gives VS Code's Outline its document symbols: the shader's types (structs, enums,
 * interfaces, classes, type aliases) with their fields, methods and an enum's constants inside them, and its
 * functions, constants and globals; parameters and locals left out. Read from the shader's own declarations
 * ([SlangDeclarationReader]), so it needs no server; a function's detail is its result and parameters, as clangd's.
 */
object SlangStructure : StructureProvider {
    override fun structure(text: CharSequence, name: String): List<StructureNode> {
        val symbols = SlangDeclarationReader.read(text.toString()).symbols.filter { it.scope == null }.sortedBy { it.start }
        class Built(val node: StructureNode) { val children = ArrayList<Built>() }
        val top = ArrayList<Built>()
        val open = ArrayDeque<Built>()
        for (symbol in symbols) {
            val words = symbol.detail.substringBefore(' ')
            val kind = when (symbol.kind) {
                SlangSymbolKind.TYPE -> when (words) {
                    "struct" -> StructureKind.STRUCT
                    "enum" -> StructureKind.ENUM
                    "interface" -> StructureKind.INTERFACE
                    "class" -> StructureKind.CLASS
                    else -> StructureKind.TYPE_ALIAS
                }
                SlangSymbolKind.FUNCTION -> StructureKind.FUNCTION
                SlangSymbolKind.FIELD -> StructureKind.FIELD
                SlangSymbolKind.CONSTANT -> if (symbol.owner != null && symbol.detail == "${symbol.owner}.${symbol.name}") StructureKind.ENUM_ENTRY else StructureKind.CONSTANT
                SlangSymbolKind.VARIABLE -> StructureKind.VARIABLE
            }
            val detail = when (kind) {
                StructureKind.FUNCTION -> symbol.type + " " + symbol.detail.substring(symbol.detail.indexOf('(').coerceAtLeast(0))
                StructureKind.FIELD, StructureKind.CONSTANT, StructureKind.VARIABLE -> symbol.type
                else -> ""
            }
            val built = Built(StructureNode(symbol.name, kind, symbol.start, symbol.end, symbol.at, symbol.at + symbol.name.length, detail))
            // Inside the last declaration still open round it, as a struct's fields are.
            while (open.isNotEmpty() && symbol.start >= open.last().node.end) open.removeLast()
            (open.lastOrNull()?.children ?: top) += built
            open.addLast(built)
        }
        fun node(built: Built): StructureNode = built.node.let { StructureNode(it.name, it.kind, it.start, it.end, it.nameStart, it.nameEnd, it.detail, built.children.map(::node)) }
        return top.map(::node)
    }
}
