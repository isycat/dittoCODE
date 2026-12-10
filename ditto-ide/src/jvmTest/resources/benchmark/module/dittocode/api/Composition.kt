package dittocode.api

import kotlin.reflect.KClass

/**
 * Everything in a world is a composition: a named set of entries. A plain composition is structure, as a prefab or a
 * room is; [Object] and [Entity] are compositions that trade some of that generality for a strength.
 *
 * ```kotlin
 * class GuardPost : Composition() {
 *     override val definition = define {
 *         + Transform::class
 *         + ConcreteBarrier::class at Vector3(0f, 0f, 2f)
 *         + RobotDog::class("north") at Vector3(-1.5f, 0f, 0f)
 *     }
 * }
 * ```
 *
 * [world] and [transform] are set by whatever world takes the instance in, so a test attaches one by setting them.
 * Giving a live instance another world moves it there, components and state intact; its own hooks are not called.
 */
abstract class Composition {
    /** What this class is made of. Each level of the class hierarchy extends its parent's. */
    abstract val definition: Definition

    /** Declares this class's level of its [definition]: run once per class, never per instance. */
    protected fun define(block: DefinitionScope.() -> Unit): Definition = if (building) Definitions.extend(this, false, block) else Definitions.known(this) ?: run {
        building = true
        Definitions.extend(this, true, block)
    }

    private var building = false
    private var heldWorld: World? = null

    var world: World
        get() = heldWorld ?: throw IllegalStateException("${this::class.simpleName} is in no world")
        set(value) {
            val previous = heldWorld
            if (previous === value) return
            heldWorld = value
            try {
                previous?.move(this, value)
            } catch (failure: Throwable) {
                heldWorld = previous
                throw failure
            }
        }

    /** Whether this instance has been given a [world] yet. */
    val hasWorld: Boolean get() = heldWorld != null

    lateinit var transform: Transform

    /** Whether a world has given this instance its [transform] yet. */
    val hasTransform: Boolean get() = this::transform.isInitialized

    var position: Vector3
        get() = transform.position
        set(value) {
            transform.position = value
        }

    fun destroy(): Boolean = world.destroy(this)

    open fun onCreate() {}
    open fun onDestroy() {}

    /** Called as a collider of this composition begins touching one of [other]'s, as physics finds it. */
    open fun onCollisionEnter(other: Composition) {}

    /** Called as the last of this composition's colliders touching [other]'s parts from them. */
    open fun onCollisionExit(other: Composition) {}

    /** Called as [other] comes into a trigger of this composition, or this one into a trigger of [other]'s. */
    open fun onTriggerEnter(other: Composition) {}

    /** Called as [other] leaves a trigger of this composition, or this one a trigger of [other]'s. */
    open fun onTriggerExit(other: Composition) {}
}

/** A passive thing: no per-frame update of its own; Systems process Objects in bulk. */
abstract class Object : Composition()

/** An active thing: updated each frame, each instance on its own, and the only kind that holds Behaviors. */
abstract class Entity : Composition() {
    open fun onUpdate(dt: Float) {}
}

/**
 * Code attached to one [Entity]: attached, updated and detached with it. Its editable values are typed delegates
 * ([Editable]: `var lifetime by float(1.2f)`). Its tasks run on the game clock: [launch] one,
 * and inside it [delay] and [nextFrame] wait in game time; they are cancelled as it is detached, before [onDetach].
 *
 * ```kotlin
 * class Expiry : Behavior() {
 *     override fun onAttach() {
 *         launch {
 *             delay(1.2.seconds)
 *             entity.destroy()
 *         }
 *     }
 * }
 * ```
 */
abstract class Behavior : Editable() {
    lateinit var entity: Entity

    /** The world its entity is in. */
    val world: World get() = entity.world
    open fun onAttach() {}
    open fun onUpdate(dt: Float) {}
    open fun onDetach() {}

    /** Starts a task of this Behavior's, running at once until it first waits. */
    fun launch(block: suspend () -> Unit): Job = tasks().launch(this, block)

    /** Waits [duration] of game time. Call inside a task. */
    suspend fun delay(duration: kotlin.time.Duration) = tasks().delay(duration)

    /** Waits for the next frame. Call inside a task. */
    suspend fun nextFrame() = tasks().nextFrame()

    private fun tasks(): Tasks = entity.world.serviceOrNull(Tasks::class)
        ?: throw IllegalStateException("${this::class.simpleName}'s world runs no game tasks: it runs them in a game's world")
}

/** Code updated once per frame that works across many instances: where logic for Objects lives. */
abstract class System {
    lateinit var world: World
    open fun onUpdate(dt: Float) {}
}

/**
 * An Object with no Kotlin object per instance, for masses: one object for the type, constructed by the engine, and
 * each instance reached through an [ObjectInstance] its hooks are handed.
 */
abstract class InstancedObject {
    abstract val definition: Definition

    protected fun define(block: DefinitionScope.() -> Unit): Definition = if (building) Definitions.extend(this, false, block) else Definitions.known(this) ?: run {
        building = true
        Definitions.extend(this, true, block)
    }

    private var building = false

    open fun onCreate(instance: ObjectInstance) {}
    open fun onDestroy(instance: ObjectInstance) {}
}

/** The component of [T] on this composition, keyed [key] where its definition lists [T] more than once. */
inline fun <reified T : Any> Composition.component(key: String? = null): T =
    world.componentOf(this, T::class, key) ?: throw NoSuchElementException("${this::class.simpleName} has no ${T::class.simpleName}${key?.let { " \"$it\"" } ?: ""}")

/** The component of [T] on this instance, keyed [key] where its definition lists [T] more than once. */
inline fun <reified T : Any> ObjectInstance.component(key: String? = null): T = component(T::class, key)

/** A composition on its way into a world: `Coin(10) into world at position`. */
class PendingCreate<T : Composition>(val obj: T, val world: World)

infix fun <T : Composition> T.into(world: World) = PendingCreate(this, world)

infix fun <T : Composition> PendingCreate<T>.at(pos: Vector3): T = obj.apply {
    world = this@at.world
    world.create(this, pos)
}

/** An instanced type on its way into a world: `Debris::class into world at positions`. */
class PendingCreateAll(val type: KClass<out InstancedObject>, val world: World)

infix fun KClass<out InstancedObject>.into(world: World) = PendingCreateAll(this, world)

infix fun PendingCreateAll.at(pos: Vector3) = world.createAll(type, listOf(pos))

infix fun PendingCreateAll.at(positions: List<Vector3>) = world.createAll(type, positions)

/** Every instance of [T]. */
@Suppress("UNCHECKED_CAST")
inline fun <reified T : Composition> World.all(): Sequence<T> = allOf(T::class) as Sequence<T>

/** Every instance whose definition lists [A]. */
inline fun <reified A> World.with() = withAll(listOf(A::class))

/** Every instance whose definition lists [A] and [B]. */
@kotlin.jvm.JvmName("with2")
inline fun <reified A, reified B> World.with() = withAll(listOf(A::class, B::class))

/** Every instance whose definition lists [A], [B] and [C]. */
@kotlin.jvm.JvmName("with3")
inline fun <reified A, reified B, reified C> World.with() = withAll(listOf(A::class, B::class, C::class))

/** Every instance of the instanced [T]. */
inline fun <reified T : InstancedObject> World.instances() = instancesOf(T::class)
