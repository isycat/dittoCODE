package moonshine.composition

import moonshine.api.Mesh
import moonshine.api.Transform
import kotlin.reflect.KClass

/**
 * Every instance of one definition class, packed: the engine's components as primitive columns, the game's
 * components and Behaviors as one array per entry, and the instances' objects. A kind's layout is fixed by its class's
 * definition, so instances never move between kinds.
 */
internal class Kind(
    val id: Int,
    val definition: ResolvedDefinition,
    val typeObject: Any?,
    /** An object of this kind's class, which queries test their type against: the first instance, or the instanced type's object. */
    val witness: Any,
) {
    val type: KClass<*> get() = definition.type
    val category: KindCategory get() = definition.category

    var count = 0
    var deadCount = 0
    var capacity = 4

    /** The instances' objects; an instanced kind has none. */
    var objects = arrayOfNulls<Any>(if (typeObject == null) capacity else 0)
    var placements = arrayOfNulls<Placement>(if (typeObject == null) capacity else 0)
    var slots = IntArray(capacity)
    var dead = BooleanArray(capacity)

    var px = FloatArray(capacity)
    var py = FloatArray(capacity)
    var pz = FloatArray(capacity)
    var qx = FloatArray(capacity)
    var qy = FloatArray(capacity)
    var qz = FloatArray(capacity)
    var qw = FloatArray(capacity)
    var sx = FloatArray(capacity)
    var sy = FloatArray(capacity)
    var sz = FloatArray(capacity)

    /** Each component entry's column among [components], or -1 for the engine's own. */
    val columnOf: IntArray
    val componentTypes: Array<KClass<*>> = definition.components.map { it.type }.toTypedArray()
    val componentKeys: Array<String?> = definition.components.map { it.key }.toTypedArray()
    var components: Array<Array<Any?>>
    var behaviors: Array<Array<Any?>> = Array(definition.behaviors.size) { arrayOfNulls(capacity) }

    /** The model of each instance's mesh, or null when the definition lists no [Mesh]. */
    var models: Array<String?>? = if (definition.mesh != null) arrayOfNulls(capacity) else null
    val defaultModel: String = definition.mesh?.parameters?.firstOrNull() as? String ?: ""

    init {
        var columns = 0
        columnOf = IntArray(componentTypes.size) { if (componentTypes[it] == Transform::class || componentTypes[it] == Mesh::class) -1 else columns++ }
        components = Array(columns) { arrayOfNulls(capacity) }
    }

    /** Makes room for one more instance, at index [count]. */
    fun reserve() {
        if (count == capacity) grow()
    }

    /** Takes the instance at index [count], which [reserve] made room for. */
    fun add(slot: Int): Int {
        reserve()
        val at = count++
        slots[at] = slot
        dead[at] = false
        qx[at] = 0f; qy[at] = 0f; qz[at] = 0f; qw[at] = 1f
        sx[at] = 1f; sy[at] = 1f; sz[at] = 1f
        return at
    }

    private fun grow() {
        capacity *= 2
        if (typeObject == null) {
            objects = objects.copyOf(capacity)
            placements = placements.copyOf(capacity)
        }
        slots = slots.copyOf(capacity)
        dead = dead.copyOf(capacity)
        px = px.copyOf(capacity); py = py.copyOf(capacity); pz = pz.copyOf(capacity)
        qx = qx.copyOf(capacity); qy = qy.copyOf(capacity); qz = qz.copyOf(capacity); qw = qw.copyOf(capacity)
        sx = sx.copyOf(capacity); sy = sy.copyOf(capacity); sz = sz.copyOf(capacity)
        for (c in components.indices) components[c] = components[c].copyOf(capacity)
        for (b in behaviors.indices) behaviors[b] = behaviors[b].copyOf(capacity)
        models = models?.copyOf(capacity)
    }

    /** Moves the instance at [from] into [to], whose instance has gone. */
    fun moveInstance(from: Int, to: Int) {
        if (typeObject == null) {
            objects[to] = objects[from]
            placements[to] = placements[from]?.also { it.index = to }
        }
        slots[to] = slots[from]
        dead[to] = dead[from]
        px[to] = px[from]; py[to] = py[from]; pz[to] = pz[from]
        qx[to] = qx[from]; qy[to] = qy[from]; qz[to] = qz[from]; qw[to] = qw[from]
        sx[to] = sx[from]; sy[to] = sy[from]; sz[to] = sz[from]
        for (column in components) column[to] = column[from]
        for (column in behaviors) column[to] = column[from]
        models?.let { it[to] = it[from] }
    }

    /** Lets go of what the instance at [at] held, so nothing keeps it. */
    fun clear(at: Int) {
        if (typeObject == null) {
            objects[at] = null
            placements[at] = null
        }
        for (column in components) column[at] = null
        for (column in behaviors) column[at] = null
        models?.let { it[at] = null }
    }

    /** The entry of [type] keyed [key] (any key when null) among the definition's components, or -1. */
    fun entryOf(type: KClass<*>, key: String?): Int {
        for (i in componentTypes.indices) if (componentTypes[i] == type && (key == null || componentKeys[i] == key)) return i
        return -1
    }
}
