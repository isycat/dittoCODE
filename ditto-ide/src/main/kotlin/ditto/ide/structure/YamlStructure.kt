package ditto.ide.structure

import ditto.ide.yaml.YamlBuilder
import ditto.ide.yaml.YamlElements
import ditto.ide.yaml.YamlNode
import ditto.ide.yaml.YamlParser
import ditto.ide.yaml.YamlTokenTypes

/**
 * YAML's structure as VS Code's YAML extension gives its document symbols: each key by its name, with its value's
 * kind, nested; a sequence's mappings and sequences by their index among all its items; each document of several
 * apart. Read from the IDE's port of IntelliJ's YAML parser, which reads on past what does not parse.
 */
object YamlStructure : StructureProvider {
    private const val DETAIL = 40

    override fun structure(text: CharSequence, name: String): List<StructureNode> {
        // None where its tree would not fit the memory checks may take (CheckMemory), as the checks are skipped there.
        if (!ditto.ide.code.CheckMemory.fits(text.length, ditto.ide.code.CheckMemory.YAML)) return emptyList()
        val root = YamlParser(YamlBuilder(text) {}).parse() as? YamlNode.Composite ?: return emptyList()
        val documents = root.children.filter { it.type === YamlElements.DOCUMENT }
        if (documents.size <= 1) return nodes(root, text)
        return documents.mapIndexed { i, document ->
            StructureNode("Document ${i + 1}", StructureKind.MODULE, document.start, document.end, document.start, document.start, children = nodes(document, text))
        }
    }

    /** The keys and items under [node], however deep its other nodes hold them. */
    private fun nodes(node: YamlNode, text: CharSequence): List<StructureNode> {
        val out = ArrayList<StructureNode>()
        var items = 0
        var child = node.first
        while (child != null) {
            when {
                child.token -> {}
                child.type === YamlElements.KEY_VALUE_PAIR -> pair(child, text)?.let(out::add)
                child.type === YamlElements.SEQUENCE_ITEM -> item(child, items++, text)?.let(out::add)
                else -> out += nodes(child, text)
            }
            child = child.next
        }
        return out
    }

    private fun pair(pair: YamlNode, text: CharSequence): StructureNode? {
        val key = pair.children.firstOrNull { it.token && it.type !in YamlElements.BLANK_ELEMENTS && it.type !== YamlTokenTypes.COLON } ?: return null
        val name = key.text(text).trim().removeSurrounding("\"").removeSurrounding("'")
        val value = pair.children.firstOrNull { !it.token && it.type in YamlElements.VALUES }
        val (kind, detail) = describe(value, text)
        return StructureNode(name, kind, pair.start, pair.end, key.start, key.end, detail, value?.let { nodes(it, text) }.orEmpty())
    }

    private fun item(item: YamlNode, index: Int, text: CharSequence): StructureNode? {
        val value = item.children.firstOrNull { !it.token && it.type in YamlElements.VALUES } ?: return null
        if (value.type !in YamlElements.COMPOUND) return null
        val (kind, detail) = describe(value, text)
        return StructureNode(index.toString(), kind, item.start, item.end, item.start, item.start + 1, detail, nodes(value, text))
    }

    /** A value's kind, and the scalar's text shown after its key. */
    private fun describe(value: YamlNode?, text: CharSequence): Pair<StructureKind, String> {
        if (value == null) return StructureKind.NULL to ""
        return when (value.type) {
            YamlElements.SEQUENCE, YamlElements.ARRAY -> StructureKind.ARRAY to ""
            in YamlElements.COMPOUND -> StructureKind.OBJECT to ""
            else -> {
                val shown = value.text(text).trim().lineSequence().first()
                val kind = when {
                    value.type === YamlElements.SCALAR_QUOTED_STRING -> StructureKind.STRING
                    shown == "true" || shown == "false" -> StructureKind.BOOLEAN
                    shown == "null" || shown == "~" -> StructureKind.NULL
                    shown.toDoubleOrNull() != null -> StructureKind.NUMBER
                    else -> StructureKind.STRING
                }
                kind to if (shown.length > DETAIL) shown.take(DETAIL - 1) + "…" else shown
            }
        }
    }
}
