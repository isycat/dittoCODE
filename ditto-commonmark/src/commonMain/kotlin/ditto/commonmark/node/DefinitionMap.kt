// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.node

import ditto.commonmark.internal.util.Escaping
import kotlin.reflect.KClass

/** Definitions of one [type] (link reference definitions, footnotes) by their normalised label, the first one of a label kept. */
class DefinitionMap<D : Any>(val type: KClass<D>) {
    private val definitions = LinkedHashMap<String, D>()

    fun addAll(that: DefinitionMap<D>) {
        for ((key, value) in that.definitions) if (key !in definitions) definitions[key] = value
    }

    /** Puts [definition] under [label] where none is there yet; the one already there, or null. */
    fun putIfAbsent(label: String, definition: D): D? {
        val normalizedLabel = Escaping.normalizeLabelContent(label)
        val existing = definitions[normalizedLabel]
        if (existing == null) definitions[normalizedLabel] = definition
        return existing
    }

    operator fun get(label: String): D? = definitions[Escaping.normalizeLabelContent(label)]

    fun keySet(): Set<String> = definitions.keys

    fun values(): Collection<D> = definitions.values
}
