package dittocode.api

import kotlin.concurrent.Volatile
import kotlin.reflect.KClass

/**
 * What a class is made of: its levels of entries, parent first, as each class in its hierarchy declared them with
 * `define { }`. This is data; the world that takes instances in resolves it once per class.
 */
class Definition internal constructor(private val owner: KClass<*>? = null) {
    private val declared = ArrayList<DefinitionLevel>(2)

    /**
     * Whether the world has read this definition from a constructed instance, so every level of its class ran: until
     * then a construction that failed part way could have left it short, and the next construction builds it again.
     */
    var complete = false
        private set

    /** Marks the definition [complete]: a world does this as it takes in the first instance of the class. */
    fun complete() {
        if (complete) return
        complete = true
        if (owner != null) Definitions.keep(owner, this)
    }

    /** Each class's own changes, from the top of the hierarchy down. */
    val levels: List<DefinitionLevel> get() = declared

    internal fun add(level: DefinitionLevel) {
        declared += level
    }

    override fun toString() = "Definition(${declared.joinToString(" / ")})"

    companion object {
        /** A definition of one level, as a vanilla definition class declares it. */
        fun of(block: DefinitionScope.() -> Unit): Definition = Definition().also { it.add(DefinitionScope().apply(block).level()) }
    }
}

/** One class's changes to what it inherits: entries added, removed and replaced, in the order written. */
class DefinitionLevel internal constructor(val changes: List<DefinitionChange>) {
    override fun toString() = changes.joinToString(", ")
}

sealed class DefinitionChange {
    /** `+ X::class`: an entry added. */
    class Add(val entry: DefinitionEntry) : DefinitionChange() {
        override fun toString() = "+ $entry"
    }

    /** `- X::class`: an inherited entry removed. */
    class Remove(val type: KClass<*>, val key: String?) : DefinitionChange() {
        override fun toString() = "- ${type.simpleName}${key?.let { "(\"$it\")" } ?: ""}"
    }

    /** `replace(X::class(...))`: an inherited entry overridden. */
    class Replace(val entry: DefinitionEntry) : DefinitionChange() {
        override fun toString() = "replace($entry)"
    }
}

/** A placement value and whether it is measured from the world rather than the parent. */
class Placed<T>(val value: T, val absolute: Boolean) {
    override fun toString() = if (absolute) "absolute($value)" else "$value"
}

/** A placement value measured from the world: `at absolute(Vector3(0f, 40f, 0f))`. */
class Absolute<T>(val value: T)

/**
 * One entry of a definition: a type, the values it is constructed with, its key, its own entries, and where it is
 * placed. Whether a single text is the key or a parameter depends on whether the type takes parameters, which the
 * world resolving the definition knows: [parameters] holds what was written, [key] only a key written as `key = `.
 */
open class DefinitionEntry internal constructor(val type: KClass<*>, val parameters: List<Any?>, val key: String?) {
    internal val nested = ArrayList<DefinitionEntry>(0)

    /**
     * What is set on the component once it is made, as `+ PointLight::class with { intensity = 8.0 }` gives it: the
     * values of a component with property delegates and no constructor parameters, as the engine's own are.
     */
    var settings: ((Any) -> Unit)? = null
        internal set

    /** The entries this one holds, as `+ RobotArm::class("left") { + ArmController::class }` gives it. */
    val entries: List<DefinitionEntry> get() = nested

    var position: Placed<Vector3>? = null
        internal set
    var rotation: Placed<Euler>? = null
        internal set
    var scale: Placed<Vector3>? = null
        internal set

    override fun toString() = buildString {
        append(type.simpleName)
        if (parameters.isNotEmpty() || key != null) {
            append('(')
            append((parameters.map { if (it is String) "\"$it\"" else "$it" } + listOfNotNull(key?.let { "key = \"$it\"" })).joinToString())
            append(')')
        }
        if (nested.isNotEmpty()) append(nested.joinToString(prefix = " { ", postfix = " }") { "+ $it" })
        if (settings != null) append(" with { ... }")
        position?.let { append(" at $it") }
        rotation?.let { append(" rotated $it") }
        scale?.let { append(" scaled $it") }
    }
}

/** An entry of type [T], which `with` sets values on. */
class Entry<T : Any> internal constructor(type: KClass<T>, parameters: List<Any?>, key: String?) : DefinitionEntry(type, parameters, key)

/** The language of `define { }`. */
class DefinitionScope internal constructor() {
    private val changes = ArrayList<DefinitionChange>()

    internal fun level() = DefinitionLevel(changes.toList())

    /** `X::class(params) { entries }`: an entry with the values it is constructed with, its key and its own entries. */
    operator fun <T : Any> KClass<T>.invoke(vararg parameters: Any?, key: String? = null, entries: (DefinitionScope.() -> Unit)? = null): Entry<T> =
        Entry(this, parameters.toList(), key).also { entry ->
            if (entries != null) {
                val inner = DefinitionScope().apply(entries)
                for (change in inner.changes) {
                    require(change is DefinitionChange.Add) { "an entry's own entries are added, not removed or replaced: $change" }
                    entry.nested += change.entry
                }
            }
        }

    /** Adds [this] type as an entry. */
    operator fun <T : Any> KClass<T>.unaryPlus(): Entry<T> = +this()

    /** Adds the entry. */
    operator fun <E : DefinitionEntry> E.unaryPlus(): E = also { changes += DefinitionChange.Add(it) }

    /**
     * Sets values on the component once it is made: `+ PointLight::class with { intensity = 8.0 }`. Each instance's
     * component is made and then given them, so they are the component's own, as an inspector edits them.
     */
    infix fun <T : Any> Entry<T>.with(settings: T.() -> Unit): Entry<T> = also {
        @Suppress("UNCHECKED_CAST")
        it.settings = { made -> (made as T).settings() }
    }

    /** Removes the inherited entry of [this] type. */
    operator fun KClass<*>.unaryMinus() {
        changes += DefinitionChange.Remove(this, null)
    }

    /** Removes the inherited entry: `- RobotArm::class("left")`. */
    operator fun DefinitionEntry.unaryMinus() {
        changes += DefinitionChange.Remove(type, key ?: (parameters.singleOrNull() as? String))
    }

    /** Overrides the inherited entry of the same type and key with [entry]. */
    fun replace(entry: DefinitionEntry) {
        changes += DefinitionChange.Replace(entry)
    }

    /** Overrides the inherited entry of [type] with one of no parameters. */
    fun replace(type: KClass<*>) = replace(type())

    /** A placement value measured from the world rather than the parent. */
    fun <T> absolute(value: T) = Absolute(value)

    infix fun <E : DefinitionEntry> E.at(position: Vector3) = also { it.position = Placed(position, false) }
    infix fun <E : DefinitionEntry> E.at(position: Absolute<Vector3>) = also { it.position = Placed(position.value, true) }
    infix fun <E : DefinitionEntry> E.rotated(rotation: Euler) = also { it.rotation = Placed(rotation, false) }
    infix fun <E : DefinitionEntry> E.rotated(rotation: Absolute<Euler>) = also { it.rotation = Placed(rotation.value, true) }
    infix fun <E : DefinitionEntry> E.scaled(scale: Float) = also { it.scale = Placed(Vector3(scale, scale, scale), false) }
    infix fun <E : DefinitionEntry> E.scaled(scale: Absolute<Float>) = also { it.scale = Placed(scale.value.let { s -> Vector3(s, s, s) }, true) }
    /** Scaled along each axis of the entry's own frame: as a post is made tall and thin. */
    infix fun <E : DefinitionEntry> E.scaled(scale: Vector3) = also { it.scale = Placed(scale, false) }
    @kotlin.jvm.JvmName("scaledAbsoluteAlongAxes")
    infix fun <E : DefinitionEntry> E.scaled(scale: Absolute<Vector3>) = also { it.scale = Placed(scale.value, true) }
}

/**
 * The definitions of Direct classes, kept per class. A class's levels run as its first instance is constructed,
 * parent first, each into the same [Definition]; every later construction returns it without running a block.
 * Classes are constructed on the game's one simulation thread.
 */
internal object Definitions {
    @Volatile
    private var byClass: Map<KClass<*>, Definition> = emptyMap()

    /** Keeps [definition] as [type]'s, now that a world has read it whole. */
    fun keep(type: KClass<*>, definition: Definition) {
        byClass = byClass + (type to definition)
    }

    /** The definition of [owner]'s class, once a world has read it whole. */
    fun known(owner: Any): Definition? = byClass[owner::class]?.takeIf { it.complete }

    /**
     * Runs [block] as the next level of the definition [owner]'s construction is building; [first] starts it anew,
     * in place of any a failed construction left short.
     */
    fun extend(owner: Any, first: Boolean, block: DefinitionScope.() -> Unit): Definition {
        val type = owner::class
        val held = byClass[type]
        val definition = (if (first) null else held) ?: Definition(type).also { byClass = byClass + (type to it) }
        definition.add(DefinitionScope().apply(block).level())
        return definition
    }
}
