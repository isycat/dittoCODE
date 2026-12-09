package dittocode.api

import kotlin.reflect.KClass

/**
 * The world a game's compositions live in. There is one per game; the dittocode runtime implements it, and so can a
 * test or an adapter (docs/universal-composition.md).
 */
interface World {
    /** Puts [obj] into this world at [pos], with everything its definition lists, and returns it. */
    fun create(obj: Composition, pos: Vector3? = null): Composition

    /**
     * Makes a composition of [type] as a level places one, with no parameters, and puts it into this world at [pos];
     * returns it. Beneath [parent] it stands at [pos] from it, moves with it and goes when it goes, as a spawner's
     * spawn does. What a [CompositionValue] names is made so. A type made only with parameters is made by code
     * (`Sign("Exit") into world at pos`), and this says so.
     */
    fun <T : Composition> create(type: KClass<T>, pos: Vector3? = null, parent: Composition? = null): T

    /** Takes [obj] and everything it contains out of this world. False when it was not in it. */
    fun destroy(obj: Composition): Boolean

    /** Puts one instance of the instanced [type] into this world at each of [positions]. */
    fun createAll(type: KClass<out InstancedObject>, positions: List<Vector3>)

    /** Every instance of [type] and its subclasses. */
    fun allOf(type: KClass<out Composition>): Sequence<Composition>

    /** Every instance whose definition lists all of [components]. */
    fun withAll(components: List<KClass<*>>): Sequence<Composition>

    /** Every instance of the instanced [type], each valid for the step of the sequence that hands it out. */
    fun instancesOf(type: KClass<out InstancedObject>): Sequence<ObjectInstance>

    /** Every instance within [radius] metres of [pos]. */
    fun objectsNear(pos: Vector3, radius: Float): List<Composition>

    /** Calls [fn] after each composition is created here, until the result is closed. */
    fun onCreated(fn: (Composition) -> Unit): AutoCloseable

    /** Calls [fn] after each composition is destroyed here, until the result is closed. */
    fun onDestroyed(fn: (Composition) -> Unit): AutoCloseable

    /**
     * [obj]'s component of [type] (the entry keyed [key] where the definition lists the type more than once), or null
     * when its definition lists none. A world that keeps no components has none.
     */
    fun <T : Any> componentOf(obj: Composition, type: KClass<T>, key: String? = null): T? = null

    /**
     * Moves [obj], live in this world, to [to], as giving it another world does: its components and state go with it
     * and its own hooks are not called; this world's subscribers see it and its contents destroyed and [to]'s see them
     * created. A world that keeps no record has nothing to move.
     */
    fun move(obj: Composition, to: World) {}

    /** This world's service of [type] ([Audio]), one per world; null where this world has none. */
    fun <T : Any> serviceOrNull(type: KClass<T>): T? = null
}

/** This world's service [T] ([Audio]), one per world: `world.service<Audio>().play("sounds/coin.wav", position)`. */
inline fun <reified T : Any> World.service(): T = serviceOrNull(T::class) ?: throw IllegalStateException("this world has no ${T::class.simpleName}")

/** Where a composition is. */
interface Transform {
    /** The position in the world. */
    var position: Vector3
}

/**
 * One instance of an [InstancedObject], which has no Kotlin object of its own. One handed to a hook or a query is
 * valid for that call; [keep] gives one that stays valid until the instance is destroyed.
 */
interface ObjectInstance {
    val world: World
    val transform: Transform

    var position: Vector3
        get() = transform.position
        set(value) {
            transform.position = value
        }

    /** The instance's component of [type], keyed [key] where its definition lists the type more than once. */
    fun <T : Any> component(type: KClass<T>, key: String? = null): T

    /** Takes the instance out of its world. False when it was already gone. */
    fun destroy(): Boolean

    /** A handle to this instance that stays valid until it is destroyed, and says so when used after. */
    fun keep(): ObjectInstance
}

/** A mesh drawn at its composition's transform: a model asset, by its path in the project. */
interface Mesh {
    var model: String
}
