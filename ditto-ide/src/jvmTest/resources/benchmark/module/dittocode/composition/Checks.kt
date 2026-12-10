package dittocode.composition

import dittocode.api.Composition
import dittocode.api.InstancedObject
import dittocode.api.Mesh
import dittocode.api.Transform
import kotlin.reflect.KClass

/**
 * Checks [type]'s definition as a world resolves it, before any world does: what it inherits, removes and replaces,
 * what each entry may be where it is listed, and that each entry's parameters fit a constructor of its type. The game
 * build runs it on every definition it can evaluate (docs/universal-composition.md, "Discovery and produced code"):
 * each vanilla definition, and each Direct class with a constructor taking nothing, given as [instance]. Throws
 * [DefinitionException] naming the class and the entry.
 */
fun Catalogue.check(type: KClass<*>, instance: Any? = null) {
    val resolved = resolvedOf(type, instance)
    for (entry in resolved.components) checkParameters(type, entry)
    for ((entry, _) in resolved.behaviors) checkParameters(type, entry)
    for (entry in resolved.children) checkParameters(type, entry)
}

/**
 * [type]'s definition as a world resolves it, its entries in the order written, each marked with the class it comes
 * from: for the composition editor, which shows what a class inherits beside what it writes. [instance] is an instance
 * of a Direct class, as [check] takes it.
 */
fun Catalogue.entriesOf(type: KClass<*>, instance: Any? = null): List<DefinedEntry> = resolvedOf(type, instance).listed(this)

/**
 * [type]'s definition resolved: its vanilla definition on its parent's entries ([parentOf] resolves the parent), or
 * the definition of [instance], an instance of a Direct class.
 */
internal fun Catalogue.resolvedOf(
    type: KClass<*>,
    instance: Any?,
    parentOf: (KClass<*>) -> ResolvedDefinition = { resolvedOf(it, null) },
): ResolvedDefinition {
    val declared = declared[type]
    if (declared != null) {
        val inherited = declared.parent?.let { parentOf(it).entries } ?: emptyList()
        return resolve(type, categoryOf(declared), declared.definition, inherited, this)
    }
    val owners = definers?.invoke(type).orEmpty()
    return when (instance) {
        is dittocode.api.Entity -> resolve(type, KindCategory.ENTITY, instance.definition, emptyList(), this, owners)
        is dittocode.api.Object -> resolve(type, KindCategory.OBJECT, instance.definition, emptyList(), this, owners)
        is InstancedObject -> resolve(type, KindCategory.INSTANCED, instance.definition, emptyList(), this, owners)
        is Composition -> resolve(type, KindCategory.COMPOSITION, instance.definition, emptyList(), this, owners)
        else -> throw DefinitionException("${type.simpleName} has no definition")
    }
}

/**
 * What [declared] defines: what its definition class says (`ObjectDefinition<T>`), which a type the game's bindings
 * cover must agree with, as its bound base type says it. An instanced type is defined by an `ObjectDefinition`.
 */
private fun Catalogue.categoryOf(declared: Catalogue.Declared): KindCategory {
    val bound = vanilla?.categoryOf(declared.type) ?: return declared.category
    if (bound == declared.category || bound == KindCategory.INSTANCED && declared.category == KindCategory.OBJECT) return bound
    val name = declared.type.simpleName
    val word = when (bound) {
        KindCategory.COMPOSITION -> "composition"
        KindCategory.OBJECT -> "object"
        KindCategory.INSTANCED -> "instanced"
        KindCategory.ENTITY -> "entity"
    }
    throw DefinitionException("$name extends a bound $word type, so it is defined by ${definitionClass(bound)}<$name>, not ${definitionClass(declared.category)}<$name>")
}

private fun definitionClass(category: KindCategory) = when (category) {
    KindCategory.COMPOSITION -> "CompositionDefinition"
    KindCategory.OBJECT, KindCategory.INSTANCED -> "ObjectDefinition"
    KindCategory.ENTITY -> "EntityDefinition"
}

private fun Catalogue.checkParameters(owner: KClass<*>, entry: Resolved) {
    fun fail(message: String): Nothing = throw DefinitionException("${owner.simpleName}: $message")
    when (entry.type) {
        Transform::class -> if (entry.parameters.isNotEmpty()) fail("Transform takes no parameters, but is given ${entry.parameters}")
        Mesh::class -> if (entry.parameters.size > 1 || entry.parameters.any { it !is String }) {
            fail("Mesh takes the path of its model among the game's assets, as Mesh::class(\"models/coin.glb\"), but is given ${entry.parameters}")
        }
        else -> {
            val fits = maker(entry.type)?.fits ?: return
            if (!fits(entry.parameters)) fail(noConstructor(entry.type.simpleName, entry.parameters))
        }
    }
}

/** What a definition is told when [type] has no constructor taking [parameters]. */
fun noConstructor(type: String?, parameters: List<Any?>): String =
    "$type has no constructor taking ${parameters.joinToString { it?.let { v -> v::class.simpleName } ?: "null" }.ifEmpty { "nothing" }}"
