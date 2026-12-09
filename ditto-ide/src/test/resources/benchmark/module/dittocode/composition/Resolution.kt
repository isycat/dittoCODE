package dittocode.composition

import dittocode.api.Definition
import dittocode.api.DefinitionChange
import dittocode.api.DefinitionEntry
import dittocode.api.Euler
import dittocode.api.Mesh
import dittocode.api.Placed
import dittocode.api.Transform
import dittocode.api.Vector3
import kotlin.reflect.KClass

/**
 * One entry as resolved: its type, its key (or null), the values it is constructed with, what it holds, and the class
 * whose level of the definition lists it ([origin]).
 */
internal class Resolved(
    val type: KClass<*>,
    val key: String?,
    val parameters: List<Any?>,
    val entries: List<Resolved>,
    val position: Placed<Vector3>?,
    val rotation: Placed<Euler>?,
    val scale: Placed<dittocode.api.Vector3>?,
    /** What is set on each component made from it, once made. */
    val settings: ((Any) -> Unit)? = null,
    /** The class whose level lists it: the definition's own class, or the parent it is inherited from. */
    val origin: KClass<*>,
) {
    fun sameAs(type: KClass<*>, key: String?) = this.type == type && this.key == key

    fun keyed(key: String?) = Resolved(type, key, parameters, entries, position, rotation, scale, settings, origin)

    override fun toString() = type.simpleName + (key?.let { "(\"$it\")" } ?: "")
}

/** A class's definition resolved: its entries sorted into components, Behaviors and children. */
internal class ResolvedDefinition(val type: KClass<*>, val category: KindCategory, val entries: List<Resolved>) {
    /** Components, nested ones included, in the order written. */
    val components = ArrayList<Resolved>()

    /** Behaviors with the index in [components] of the keyed component that holds them, or -1. */
    val behaviors = ArrayList<Pair<Resolved, Int>>()

    /** Child compositions. */
    val children = ArrayList<Resolved>()

    val mesh: Resolved? get() = components.firstOrNull { it.type == Mesh::class }

    private var listed: List<DefinedEntry>? = null

    /** Its entries as the editor lists them, in the order written, each with what it holds. */
    fun listed(catalogue: Catalogue): List<DefinedEntry> = listed ?: entries.map { it.listed(catalogue) }.also { listed = it }

    private fun Resolved.listed(catalogue: Catalogue): DefinedEntry =
        DefinedEntry(type, key, catalogue.maker(type)?.role, origin, entries.map { it.listed(catalogue) })
}

/**
 * One entry of a definition as a world resolved it, as the editor's hierarchy lists it beneath an instance: its type,
 * its key, what it is ([role], null for a type the game does not declare), the class whose level lists it ([origin]:
 * the definition's own class, or the parent it inherits it from) and what it holds.
 */
class DefinedEntry internal constructor(
    val type: KClass<*>,
    val key: String?,
    val role: Catalogue.Role?,
    val origin: KClass<*>,
    val entries: List<DefinedEntry>,
) {
    override fun toString() = type.simpleName + (key?.let { "(\"$it\")" } ?: "")
}

/**
 * Resolves [definition]'s levels, parent first, onto [inherited] (a vanilla parent class's entries), checking each
 * change against what it inherits and each entry against what [category] may list. [owners] are the classes that
 * declared the levels, top first, each entry's [Resolved.origin]; where it does not name one per level, each is [type]'s.
 */
internal fun resolve(
    type: KClass<*>,
    category: KindCategory,
    definition: Definition,
    inherited: List<Resolved>,
    catalogue: Catalogue,
    owners: List<KClass<*>> = emptyList(),
): ResolvedDefinition {
    fun fail(message: String): Nothing = throw DefinitionException("${type.simpleName}: $message")

    fun resolveEntry(entry: DefinitionEntry, origin: KClass<*>): Resolved {
        // A game's own component type bound to one of the engine's is held as the engine's.
        val type = catalogue.vanilla?.engineComponent(entry.type) ?: entry.type
        val written = entry.parameters
        val impliedKey = entry.key == null && !catalogue.takesParameters(type) && written.size == 1 && written[0] is String
        val key = entry.key ?: if (impliedKey) written[0] as String else null
        val parameters = if (impliedKey) emptyList() else written
        if (parameters.isNotEmpty() && !catalogue.takesParameters(type)) {
            fail("${type.simpleName} takes no parameters, but is given $parameters")
        }
        val inner = entry.entries.map { resolveEntry(it, origin) }
        inner.groupBy { it.type to it.key }.forEach { (identity, same) ->
            if (same.size > 1) fail("${identity.first.simpleName} is listed more than once in ${type.simpleName}; key each one")
        }
        return Resolved(type, key, parameters, inner, entry.position, entry.rotation, entry.scale, entry.settings, origin)
    }

    val entries = ArrayList(inherited)
    val levels = definition.levels
    val named = owners.size == levels.size
    for ((index, level) in levels.withIndex()) {
        val owner = if (named) owners[index] else type
        val ownStart = entries.size
        for (change in level.changes) {
            when (change) {
                is DefinitionChange.Add -> {
                    val resolved = resolveEntry(change.entry, owner)
                    val at = entries.indexOfFirst { it.sameAs(resolved.type, resolved.key) }
                    when {
                        at in 0 until ownStart ->
                            fail("$resolved is inherited; use replace($resolved) or - $resolved")
                        at >= 0 -> fail("${resolved.type.simpleName} is listed more than once; key each one")
                    }
                    entries += resolved
                }
                is DefinitionChange.Remove -> {
                    val key = change.key
                    val removed = catalogue.vanilla?.engineComponent(change.type) ?: change.type
                    val at = entries.indexOfFirst { it.sameAs(removed, key) }
                    if (at < 0) fail("- ${change.type.simpleName}${key?.let { "(\"$it\")" } ?: ""} removes nothing: no such entry is inherited")
                    entries.removeAt(at)
                }
                is DefinitionChange.Replace -> {
                    val resolved = resolveEntry(change.entry, owner)
                    val at = entries.indexOfFirst { it.sameAs(resolved.type, resolved.key) }
                    if (at < 0) fail("replace($resolved) replaces nothing: no such entry is inherited")
                    entries[at] = resolved
                }
            }
        }
    }

    val result = ResolvedDefinition(type, category, entries)
    fun sort(written: Resolved, holder: Int) {
        // A nested entry with no key of its own is known by its holder's: the gripper of RobotArm("left") is "left".
        val entry = if (written.key == null && holder >= 0) written.keyed(result.components[holder].key) else written
        val maker = catalogue.maker(entry.type)
        // Placement says where a held composition stands from what holds it; the rest are parts of the composition itself.
        val placed = listOfNotNull(entry.position?.let { "at" }, entry.rotation?.let { "rotated" }, entry.scale?.let { "scaled" })
        if (placed.isNotEmpty() && maker?.role != Catalogue.Role.COMPOSITION) {
            fail("${entry.type.simpleName} is placed with the composition it is part of, so it takes no `${placed.joinToString("`, `")}`: only a composition held is placed")
        }
        when (maker?.role) {
            Catalogue.Role.COMPONENT -> {
                if ((entry.type == Transform::class || entry.type == Mesh::class) && result.components.any { it.type == entry.type }) {
                    fail("${entry.type.simpleName} is listed more than once; a composition has one, and holds more as child compositions")
                }
                if (result.components.any { it.sameAs(entry.type, entry.key) }) fail("$entry is listed more than once; key each one")
                result.components += entry
                val at = result.components.size - 1
                for (inner in entry.entries) sort(inner, at)
            }
            Catalogue.Role.BEHAVIOR -> {
                if (category != KindCategory.ENTITY) fail("${entry.type.simpleName} is a Behavior; only an Entity holds Behaviors")
                if (entry.entries.isNotEmpty()) fail("${entry.type.simpleName} is a Behavior, which holds no entries")
                result.behaviors += entry to holder
            }
            Catalogue.Role.COMPOSITION -> {
                if (category != KindCategory.COMPOSITION) fail("${entry.type.simpleName} is a composition; only a plain Composition holds others")
                if (holder >= 0) fail("${entry.type.simpleName} is a composition, which a component cannot hold")
                result.children += entry
            }
            Catalogue.Role.INSTANCED -> fail("${entry.type.simpleName} is instanced; place it with `${entry.type.simpleName}::class into world at positions`")
            null -> fail("${entry.type.simpleName} is not a component, Behavior or composition the game declares")
        }
    }
    for (entry in entries) sort(entry, -1)
    return result
}
