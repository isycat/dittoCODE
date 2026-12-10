package dittocode.api

import kotlin.reflect.KClass
import kotlin.reflect.KProperty

/**
 * What holds editable values, declared as typed delegates: a [Behavior].
 *
 * ```kotlin
 * class Expiry : Behavior() {
 *     var lifetime by float(1.2f, range = 0.1f..60f, label = "Lifetime (s)")
 * }
 * ```
 *
 * Declaring one registers it, in declaration order, so the editor's inspector, a level's changes to an instance and
 * agents see every type's values without annotations, reflection or generated code, on every platform. The
 * delegates are the scene's own (`float`, `int`, `text`, ...), with the same parameters, so a value moves over with its
 * line unchanged. Reading and writing through the delegate is a field access; numbers never box.
 */
abstract class Editable {
    private val declared = ArrayList<Value<*>>()

    /** Every editable value, in the order declared. */
    val values: List<Value<*>> get() = declared

    /** The value named [name], or null. */
    fun value(name: String): Value<*>? = declared.firstOrNull { it.name == name }

    internal fun register(value: Value<*>) {
        declared += value
    }

    protected fun boolean(default: Boolean = false, label: String? = null, tooltip: String? = null) =
        BooleanValue(default).described(label, tooltip, null)

    /** A whole number; [unit] is what it counts, as the inspector shows it after the number. */
    protected fun int(default: Int = 0, range: IntRange? = null, label: String? = null, tooltip: String? = null, unit: String? = null) =
        IntValue(default, range).described(label, tooltip, unit)

    /** A number; [unit] is what it is measured in, as the inspector shows it after the number: "m", "°", "lx". */
    protected fun float(
        default: Float = 0f,
        range: ClosedFloatingPointRange<Float>? = null,
        step: Float? = null,
        label: String? = null,
        tooltip: String? = null,
        unit: String? = null,
    ) = FloatValue(default, range, step).described(label, tooltip, unit)

    /** A number; [unit] is what it is measured in, as the inspector shows it after the number: "m", "°", "lx". */
    protected fun double(
        default: Double = 0.0,
        range: ClosedFloatingPointRange<Double>? = null,
        step: Double? = null,
        label: String? = null,
        tooltip: String? = null,
        unit: String? = null,
    ) = DoubleValue(default, range, step).described(label, tooltip, unit)

    protected fun text(default: String = "", label: String? = null, tooltip: String? = null) =
        TextValue(default).described(label, tooltip, null)

    /** Three numbers, as a position or an offset; [unit] is what they are measured in: "m". */
    protected fun vector(default: Vector3 = Vector3.ZERO, label: String? = null, tooltip: String? = null, unit: String? = null) =
        VectorValue(default).described(label, tooltip, unit)

    /**
     * A composition type, as what a spawner makes: one of the game's compositions a level can place, chosen in the
     * inspector, or none. A level saves it by the type's stable id; [World.create] makes one.
     *
     * ```kotlin
     * var spawns by composition(Snowball::class)
     *
     * fun spawn() = spawns?.let { world.create(it, entity.position) }
     * ```
     */
    protected fun composition(default: KClass<out Composition>? = null, label: String? = null, tooltip: String? = null) =
        CompositionValue(default).described(label, tooltip, null)

    protected inline fun <reified E : Enum<E>> enum(default: E, label: String? = null, tooltip: String? = null) =
        enumValue(default, enumValues<E>().toList(), label, tooltip)

    @PublishedApi
    internal fun <E : Enum<E>> enumValue(default: E, choices: List<E>, label: String?, tooltip: String?) =
        EnumValue(default, choices).described(label, tooltip, null)
}

/**
 * One editable value of an [Editable], declared as a typed delegate. Its [name] is the Kotlin property's: the key a
 * level writes it under.
 */
sealed class Value<T> {
    lateinit var name: String
        private set

    /** The name the inspector shows, where it is not the property name in sentence case. */
    var label: String? = null
        internal set

    /** A short description, the inspector's tooltip. */
    var tooltip: String? = null
        internal set

    /** What it is measured in, shown after the number ("m", "s"); null for a plain number. */
    var unit: String? = null
        internal set

    abstract val default: T

    /** The value, boxed for tools; game code reads and writes through the delegate. */
    abstract fun get(): T

    /** Sets it, constrained as declared, as clamped to its range. */
    abstract fun set(value: T)

    fun reset() = set(default)

    internal fun named(thisRef: Editable, property: KProperty<*>) {
        name = property.name
        thisRef.register(this)
    }
}

internal fun <V : Value<*>> V.described(label: String?, tooltip: String?, unit: String?): V = also {
    it.label = label
    it.tooltip = tooltip
    it.unit = unit
}

class BooleanValue internal constructor(override val default: Boolean) : Value<Boolean>() {
    operator fun provideDelegate(thisRef: Editable, property: KProperty<*>): BooleanValue = also { named(thisRef, property) }
    private var current = default
    override fun get() = current
    override fun set(value: Boolean) { current = value }
    operator fun getValue(thisRef: Editable, property: KProperty<*>): Boolean = current
    operator fun setValue(thisRef: Editable, property: KProperty<*>, value: Boolean) { current = value }
}

class IntValue internal constructor(override val default: Int, val range: IntRange?) : Value<Int>() {
    operator fun provideDelegate(thisRef: Editable, property: KProperty<*>): IntValue = also { named(thisRef, property) }
    private var current = default
    override fun get() = current
    override fun set(value: Int) { current = range?.let { value.coerceIn(it) } ?: value }
    operator fun getValue(thisRef: Editable, property: KProperty<*>): Int = current
    operator fun setValue(thisRef: Editable, property: KProperty<*>, value: Int) = set(value)
}

class FloatValue internal constructor(override val default: Float, val range: ClosedFloatingPointRange<Float>?, val step: Float?) : Value<Float>() {
    operator fun provideDelegate(thisRef: Editable, property: KProperty<*>): FloatValue = also { named(thisRef, property) }
    private var current = default
    override fun get() = current
    override fun set(value: Float) { current = range?.let { value.coerceIn(it) } ?: value }
    operator fun getValue(thisRef: Editable, property: KProperty<*>): Float = current
    operator fun setValue(thisRef: Editable, property: KProperty<*>, value: Float) = set(value)
}

class DoubleValue internal constructor(override val default: Double, val range: ClosedFloatingPointRange<Double>?, val step: Double?) : Value<Double>() {
    operator fun provideDelegate(thisRef: Editable, property: KProperty<*>): DoubleValue = also { named(thisRef, property) }
    private var current = default
    override fun get() = current
    override fun set(value: Double) { current = range?.let { value.coerceIn(it) } ?: value }
    operator fun getValue(thisRef: Editable, property: KProperty<*>): Double = current
    operator fun setValue(thisRef: Editable, property: KProperty<*>, value: Double) = set(value)
}

class TextValue internal constructor(override val default: String) : Value<String>() {
    operator fun provideDelegate(thisRef: Editable, property: KProperty<*>): TextValue = also { named(thisRef, property) }
    private var current = default
    override fun get() = current
    override fun set(value: String) { current = value }
    operator fun getValue(thisRef: Editable, property: KProperty<*>): String = current
    operator fun setValue(thisRef: Editable, property: KProperty<*>, value: String) { current = value }
}

class VectorValue internal constructor(override val default: Vector3) : Value<Vector3>() {
    operator fun provideDelegate(thisRef: Editable, property: KProperty<*>): VectorValue = also { named(thisRef, property) }
    private var current = default
    override fun get() = current
    override fun set(value: Vector3) { current = value }
    operator fun getValue(thisRef: Editable, property: KProperty<*>): Vector3 = current
    operator fun setValue(thisRef: Editable, property: KProperty<*>, value: Vector3) { current = value }
}

class EnumValue<E : Enum<E>> internal constructor(override val default: E, val choices: List<E>) : Value<E>() {
    operator fun provideDelegate(thisRef: Editable, property: KProperty<*>): EnumValue<E> = also { named(thisRef, property) }
    private var current = default
    override fun get() = current
    override fun set(value: E) { current = value }
    operator fun getValue(thisRef: Editable, property: KProperty<*>): E = current
    operator fun setValue(thisRef: Editable, property: KProperty<*>, value: E) { current = value }
}

class CompositionValue internal constructor(override val default: KClass<out Composition>?) : Value<KClass<out Composition>?>() {
    operator fun provideDelegate(thisRef: Editable, property: KProperty<*>): CompositionValue = also { named(thisRef, property) }
    private var current = default
    override fun get() = current
    override fun set(value: KClass<out Composition>?) { current = value }
    operator fun getValue(thisRef: Editable, property: KProperty<*>): KClass<out Composition>? = current
    operator fun setValue(thisRef: Editable, property: KProperty<*>, value: KClass<out Composition>?) { current = value }
}
