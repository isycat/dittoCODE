package moonshine.composition

import moonshine.api.Behavior
import moonshine.api.Tasks
import moonshine.api.Composition
import moonshine.api.Entity
import moonshine.api.InstancedObject
import moonshine.api.ObjectInstance
import moonshine.api.System
import moonshine.api.Vector3
import moonshine.api.World
import kotlin.reflect.KClass

/**
 * moonshine's [World] for Direct authoring: the game's classes extend `moonshine-api`'s, and this world runs them on
 * a [CompositionStore].
 *
 * ```kotlin
 * val world = CompositionWorld(catalogue)
 * Coin(10) into world at Vector3(0f, 1f, 0f)
 * world.update(1f / 60)
 * ```
 *
 * Its services ([serviceOrNull]: its Audio) are what [services] finds of each type, the host's own (the runtime's
 * sound), each found once.
 */
class CompositionWorld(private val catalogue: Catalogue, private val services: (KClass<*>) -> Any? = { null }) : World {
    val store = CompositionStore(catalogue, DirectHooks(this).let { direct -> catalogue.vanilla?.hooks(this, direct) ?: direct })

    init {
        store.face = this
        store.start()
    }

    /** Updates the Systems, then each Entity and its Behaviors. */
    fun update(dt: Float) = store.update(dt)

    /** How many instances are in the world. */
    val size: Int get() = store.size

    override fun create(obj: Composition, pos: Vector3?): Composition = obj.also { store.create(it, pos) }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Composition> create(type: KClass<T>, pos: Vector3?, parent: Composition?): T =
        (catalogue.makeAlone(type) as T).also { store.create(it, pos, parent = parent) }
    override fun destroy(obj: Composition): Boolean = store.destroy(obj)
    override fun createAll(type: KClass<out InstancedObject>, positions: List<Vector3>) = store.createAll(type, positions)

    @Suppress("UNCHECKED_CAST")
    override fun allOf(type: KClass<out Composition>): Sequence<Composition> = store.allOf(type) as Sequence<Composition>

    @Suppress("UNCHECKED_CAST")
    override fun withAll(components: List<KClass<*>>): Sequence<Composition> = store.withAll(components) as Sequence<Composition>

    override fun instancesOf(type: KClass<out InstancedObject>): Sequence<ObjectInstance> = store.instancesOf(type)

    @Suppress("UNCHECKED_CAST")
    override fun objectsNear(pos: Vector3, radius: Float): List<Composition> = store.objectsNear(pos.x, pos.y, pos.z, radius) as List<Composition>

    override fun onCreated(fn: (Composition) -> Unit): AutoCloseable = store.onCreated { if (it is Composition) fn(it) }
    override fun onDestroyed(fn: (Composition) -> Unit): AutoCloseable = store.onDestroyed { if (it is Composition) fn(it) }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> componentOf(obj: Composition, type: KClass<T>, key: String?): T? = store.componentOf(obj, type, key) as T?

    private val found = HashMap<KClass<*>, Any>()

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> serviceOrNull(type: KClass<T>): T? = (found[type] ?: services(type)?.also { found[type] = it }) as T?

    override fun move(obj: Composition, to: World) {
        require(to is CompositionWorld) { "a moonshine world moves an instance only to another moonshine world" }
        store.move(obj, to.store)
    }
}

/** The engine calling Direct game code: `moonshine-api`'s types, each event one virtual call. */
class DirectHooks internal constructor(private val world: CompositionWorld) : Hooks {
    override fun attach(obj: Any, placement: Placement, parent: Any?) {
        obj as Composition
        obj.transform = placement
        // The world the game created it in, which may be an adapter over this one; a content takes its parent's.
        when {
            parent != null -> obj.world = (parent as Composition).world
            !obj.hasWorld -> obj.world = world
        }
    }

    override fun placementOf(obj: Any): Placement? {
        if (obj !is Composition || !obj.hasTransform) return null
        return obj.transform as? Placement
    }

    override fun created(obj: Any) = (obj as Composition).onCreate()
    override fun destroyed(obj: Any) = (obj as Composition).onDestroy()
    override fun update(obj: Any, dt: Float) = (obj as Entity).onUpdate(dt)

    override fun attachBehavior(behavior: Any, owner: Any) {
        (behavior as Behavior).entity = owner as Entity
    }

    override fun behaviorAttached(behavior: Any) = (behavior as Behavior).onAttach()
    override fun behaviorUpdate(behavior: Any, dt: Float) = (behavior as Behavior).onUpdate(dt)
    override fun behaviorDetached(behavior: Any) {
        // Its tasks go before it hears it is detached, as a scene behaviour's do before its onDestroy.
        world.serviceOrNull(Tasks::class)?.cancelAll(behavior)
        (behavior as Behavior).onDetach()
    }

    override fun instanceCreated(type: Any, instance: ObjectInstance) = (type as InstancedObject).onCreate(instance)
    override fun instanceDestroyed(type: Any, instance: ObjectInstance) = (type as InstancedObject).onDestroy(instance)

    override fun attachSystem(system: Any) {
        (system as System).world = world
    }

    override fun systemUpdate(system: Any, dt: Float) = (system as System).onUpdate(dt)

    override fun contact(obj: Any, other: Any, event: Contact) {
        // A Direct composition hears of the compositions moonshine's API names: others are the game's own types.
        if (obj !is Composition || other !is Composition) return
        when (event) {
            Contact.COLLISION_ENTER -> obj.onCollisionEnter(other)
            Contact.COLLISION_EXIT -> obj.onCollisionExit(other)
            Contact.TRIGGER_ENTER -> obj.onTriggerEnter(other)
            Contact.TRIGGER_EXIT -> obj.onTriggerExit(other)
        }
    }
}
