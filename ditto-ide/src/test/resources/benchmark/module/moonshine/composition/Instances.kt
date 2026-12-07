package moonshine.composition

import moonshine.api.Mesh
import moonshine.api.ObjectInstance
import moonshine.api.Transform
import moonshine.api.Vector3
import moonshine.api.World
import kotlin.reflect.KClass

/** The instances of a set of kinds, read straight from their columns: one iterator per iteration, nothing per element. */
internal class KindSequence<T : Any>(val type: KClass<*>?) : Sequence<T> {
    val kinds = ArrayList<Kind>()

    override fun iterator(): Iterator<T> = object : Iterator<T> {
        private var k = 0
        private var i = 0
        private var limit = if (kinds.isEmpty()) 0 else kinds[0].count

        private fun seek(): Boolean {
            while (k < kinds.size) {
                val kind = kinds[k]
                while (i < limit) {
                    if (!kind.dead[i]) return true
                    i++
                }
                k++
                i = 0
                limit = if (k < kinds.size) kinds[k].count else 0
            }
            return false
        }

        override fun hasNext() = seek()

        @Suppress("UNCHECKED_CAST")
        override fun next(): T {
            if (!seek()) throw NoSuchElementException()
            return kinds[k].objects[i++] as T
        }
    }
}

/** The instances of instanced kinds, each handed out as the one [InstanceCursor], valid for its step. */
internal class InstanceSequence(val type: KClass<*>, private val cursor: InstanceCursor) : Sequence<ObjectInstance> {
    val kinds = ArrayList<Kind>()

    override fun iterator(): Iterator<ObjectInstance> = object : Iterator<ObjectInstance> {
        private var k = 0
        private var i = 0
        private var limit = if (kinds.isEmpty()) 0 else kinds[0].count

        private fun seek(): Boolean {
            while (k < kinds.size) {
                val kind = kinds[k]
                while (i < limit) {
                    if (!kind.dead[i]) return true
                    i++
                }
                k++
                i = 0
                limit = if (k < kinds.size) kinds[k].count else 0
            }
            return false
        }

        override fun hasNext() = seek()

        override fun next(): ObjectInstance {
            if (!seek()) throw NoSuchElementException()
            return cursor.at(kinds[k], i++)
        }
    }
}

/**
 * The one [ObjectInstance] a world hands out for an instanced instance, pointed at each in turn: valid for the call
 * or the query step that handed it out. [keep] gives a handle that stays valid.
 */
internal class InstanceCursor(private val store: CompositionStore) : ObjectInstance, Transform {
    private var kind: Kind? = null
    private var index = 0

    fun at(kind: Kind, index: Int): InstanceCursor {
        this.kind = kind
        this.index = index
        return this
    }

    private fun live() = kind ?: throw IllegalStateException("no instance is handed out")

    override val world: World get() = store.face
    override val transform: Transform get() = this

    override var position: Vector3
        get() = live().let { Vector3(it.px[index], it.py[index], it.pz[index]) }
        set(value) {
            store.move(live(), index, value.x, value.y, value.z)
        }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> component(type: KClass<T>, key: String?): T =
        store.componentAt(live(), index, type, key, this) as T? ?: throw NoSuchElementException("${live().type.simpleName} has no ${type.simpleName}")

    override fun destroy(): Boolean {
        val kind = live()
        val slot = kind.slots[index]
        return store.destroyInstance(slot, store.slotGeneration[slot])
    }

    override fun keep(): ObjectInstance {
        val slot = live().slots[index]
        return KeptInstance(store, slot, store.slotGeneration[slot])
    }
}

/** An instance kept past the call that handed it out: valid until the instance is destroyed, and says so after. */
internal class KeptInstance(private val store: CompositionStore, private val slot: Int, private val generation: Int) : ObjectInstance, Transform {
    private fun kind(): Kind {
        val kind = store.kindAt(slot)
        check(kind != null && store.slotGeneration[slot] == generation && !kind.dead[store.indexAt(slot)]) { "this instance was destroyed" }
        return kind
    }

    override val world: World get() = store.face
    override val transform: Transform get() = this

    override var position: Vector3
        get() = kind().let { val i = store.indexAt(slot); Vector3(it.px[i], it.py[i], it.pz[i]) }
        set(value) {
            store.move(kind(), store.indexAt(slot), value.x, value.y, value.z)
        }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> component(type: KClass<T>, key: String?): T =
        store.componentAt(kind(), store.indexAt(slot), type, key, this) as T? ?: throw NoSuchElementException("${kind().type.simpleName} has no ${type.simpleName}")

    override fun destroy(): Boolean = store.destroyInstance(slot, generation)

    override fun keep(): ObjectInstance = this

    override fun equals(other: Any?) = other is KeptInstance && other.store === store && other.slot == slot && other.generation == generation
    override fun hashCode() = slot * 31 + generation
}

/** The engine's [Mesh] of one instance, read from its kind's column while the instance lives. */
internal class MeshView(private val store: CompositionStore, private val slot: Int, private val generation: Int) : Mesh {
    private fun at(): Int {
        val kind = store.kindAt(slot)
        check(kind != null && store.slotGeneration[slot] == generation && !kind.dead[store.indexAt(slot)]) { "this instance was destroyed" }
        return store.indexAt(slot)
    }

    override var model: String
        get() = at().let { store.kindAt(slot)!!.models!![it]!! }
        set(value) {
            at().let { store.kindAt(slot)!!.models!![it] = value }
        }
}
