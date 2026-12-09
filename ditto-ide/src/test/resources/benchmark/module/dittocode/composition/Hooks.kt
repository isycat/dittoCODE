package dittocode.composition

import dittocode.api.ObjectInstance

/**
 * How the engine calls the game for one kind of instance: the properties it fills in and the methods it calls for
 * each event. Direct authoring has one set ([DirectHooks]); vanilla bindings make one per bound type. Each is a small
 * constant number of direct calls.
 */
interface Hooks {
    /**
     * Fills in [obj]'s transform before anything of it runs, and its world: [parent]'s for a composition's content,
     * the one the game gave it where it has one, or this world.
     */
    fun attach(obj: Any, placement: Placement, parent: Any?)

    /** The engine's placement [obj] holds, if this world gave it one. */
    fun placementOf(obj: Any): Placement?

    fun created(obj: Any)
    fun destroyed(obj: Any)
    fun update(obj: Any, dt: Float)

    /** Fills in [behavior]'s entity, [owner]. */
    fun attachBehavior(behavior: Any, owner: Any)
    fun behaviorAttached(behavior: Any)
    fun behaviorUpdate(behavior: Any, dt: Float)
    fun behaviorDetached(behavior: Any)

    fun instanceCreated(type: Any, instance: ObjectInstance)
    fun instanceDestroyed(type: Any, instance: ObjectInstance)

    fun attachSystem(system: Any)
    fun systemUpdate(system: Any, dt: Float)

    /** Tells [obj] that [other] touched it, or a trigger, or parted, as [event] says; game types with no such hook hear nothing. */
    fun contact(obj: Any, other: Any, event: Contact) = Unit
}

/** What happened between two compositions' colliders, as physics tells them. */
enum class Contact { COLLISION_ENTER, COLLISION_EXIT, TRIGGER_ENTER, TRIGGER_EXIT }
