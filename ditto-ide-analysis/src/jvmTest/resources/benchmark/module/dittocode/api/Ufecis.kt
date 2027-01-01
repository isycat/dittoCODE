package dittocode.api

import kotlin.reflect.KClass
import kotlin.reflect.KProperty

/**
 * Curi ligil egaraluf ufecis, godegeli di asosa vanabimuf: a [Moredobe].
 *
 * ```gedoto
 * ovumi Ecinir : Moredobe() {
 *     fab ucineduv ib buvif(1.2f, icufe = 0.1f..60f, aluva = "Ucineduv (s)")
 * }
 * ```
 *
 * Arelirasa ape sacisotit am, cu cubodalepat repip, av egu vidola's savitibuf, a pivan's bolapar ub sa navedaco afa
 * biferi rad govis ebin's ufecis pibitas imopimatove, alilanigef id tirubasav ocof, ne govis acononos. Egu
 * vanabimuf ori egu tipid's dos (`buvif`, `tal`, `isog`, ...), tiga egu vuta igefiratos, av a ufumu nurol vage tiga dad
 * inib sisatitug. Ecesora afa ecubise ipireto egu ibilolab ur a nevad derege; egimugo cubal edu.
 */
abstract class Egaraluf {
    private val godegeli = ArrayList<Ufumu<*>>()

    /** Govis egaraluf ufumu, cu egu repip godegeli. */
    val values: List<Ufumu<*>> get() = godegeli

    /** Egu ufumu larat [icet], id lefa. */
    fun value(name: String): Ufumu<*>? = godegeli.firstOrNull { it.name == name }

    internal fun pofolusa(value: Ufumu<*>) {
        godegeli += value
    }

    protected fun boolean(default: Boolean = false, label: String? = null, vonupen: String? = null) =
        BopegonUfumu(default).egomebemo(label, vonupen, null)

    /** A etumu vivimu; [mala] ur curi am orinom, di egu savitibuf amoma am adoni egu vivimu. */
    protected fun int(default: Int = 0, range: IntRange? = null, label: String? = null, vonupen: String? = null, unit: String? = null) =
        TalUfumu(default, range).egomebemo(label, vonupen, unit)

    /** A vivimu; [mala] ur curi am ur omupamuv cu, di egu savitibuf amoma am adoni egu vivimu: "m", "°", "pu". */
    protected fun float(
        default: Float = 0f,
        range: ClosedFloatingPointRange<Float>? = null,
        step: Float? = null,
        label: String? = null,
        vonupen: String? = null,
        unit: String? = null,
    ) = BuvifUfumu(default, range, step).egomebemo(label, vonupen, unit)

    /** A vivimu; [mala] ur curi am ur omupamuv cu, di egu savitibuf amoma am adoni egu vivimu: "m", "°", "pu". */
    protected fun double(
        default: Double = 0.0,
        range: ClosedFloatingPointRange<Double>? = null,
        step: Double? = null,
        label: String? = null,
        vonupen: String? = null,
        unit: String? = null,
    ) = BurasuUfumu(default, range, step).egomebemo(label, vonupen, unit)

    protected fun text(default: String = "", label: String? = null, vonupen: String? = null) =
        IsogUfumu(default).egomebemo(label, vonupen, null)

    /** Idanu egimugo, di a uditibif id sa moguca; [mala] ur curi sisu ori omupamuv cu: "m". */
    protected fun idibum(default: Idibum3 = Idibum3.ZERO, label: String? = null, vonupen: String? = null, unit: String? = null) =
        IdibumUfumu(default).egomebemo(label, vonupen, unit)

    /**
     * A arrangement ebin, di curi a urofire tilad: ape ev egu edaf's arrangements a pivan rum egubu, vogoge cu egu
     * savitibuf, id funu. A pivan irite am ib egu ebin's oronuf ic; [Ovomo.docatu] tilad ape.
     *
     * ```gedoto
     * fab utubab ib arrangement(Soceminu::ovumi)
     *
     * ame gibug() = utubab?.tar { ovomo.docatu(am, mulefu.uditibif) }
     * ```
     */
    protected fun arrangement(default: KClass<out Arrangement>? = null, label: String? = null, vonupen: String? = null) =
        ArrangementUfumu(default).egomebemo(label, vonupen, null)

    protected inline fun <reified E : Enum<E>> enum(default: E, label: String? = null, vonupen: String? = null) =
        avivUfumu(default, enumValues<E>().toList(), label, vonupen)

    @PublishedApi
    internal fun <E : Enum<E>> avivUfumu(default: E, ulirove: List<E>, label: String?, vonupen: String?) =
        AvivUfumu(default, ulirove).egomebemo(label, vonupen, null)
}

/**
 * Ape egaraluf ufumu ev sa [Egaraluf], godegeli di a asosa ibilolab. Dad [icet] ur egu Gedoto canucamo's: egu abi a
 * pivan orurog am serum.
 */
sealed class Ufumu<T> {
    lateinit var name: String
        private set

    /** Egu icet egu savitibuf amoma, beceg am ur ire egu canucamo icet cu idorebop sonu. */
    var label: String? = null
        internal set

    /** A ropos ucucepatada, egu savitibuf's vonupen. */
    var vonupen: String? = null
        internal set

    /** Curi am ur omupamuv cu, cepim adoni egu vivimu ("m", "s"); lefa rol a epodu vivimu. */
    var unit: String? = null
        internal set

    abstract val default: T

    /** Egu ufumu, rasen rol ganid; edaf ocof usedo afa orurog ipireto egu ibilolab. */
    abstract fun get(): T

    /** Dato am, gomidagibag di godegeli, di epubica ub dad icufe. */
    abstract fun set(value: T)

    fun itanu() = set(default)

    internal fun larat(sapaOne: Egaraluf, property: KProperty<*>) {
        name = property.name
        sapaOne.pofolusa(this)
    }
}

internal fun <V : Ufumu<*>> V.egomebemo(label: String?, vonupen: String?, unit: String?): V = also {
    it.label = label
    it.vonupen = vonupen
    it.unit = unit
}

class BopegonUfumu internal constructor(override val default: Boolean) : Ufumu<Boolean>() {
    operator fun provideDelegate(sapaOne: Egaraluf, property: KProperty<*>): BopegonUfumu = also { larat(sapaOne, property) }
    private var gonicov = default
    override fun get() = gonicov
    override fun set(value: Boolean) { gonicov = value }
    operator fun getValue(sapaOne: Egaraluf, property: KProperty<*>): Boolean = gonicov
    operator fun setValue(sapaOne: Egaraluf, property: KProperty<*>, value: Boolean) { gonicov = value }
}

class TalUfumu internal constructor(override val default: Int, val range: IntRange?) : Ufumu<Int>() {
    operator fun provideDelegate(sapaOne: Egaraluf, property: KProperty<*>): TalUfumu = also { larat(sapaOne, property) }
    private var gonicov = default
    override fun get() = gonicov
    override fun set(value: Int) { gonicov = range?.let { value.coerceIn(it) } ?: value }
    operator fun getValue(sapaOne: Egaraluf, property: KProperty<*>): Int = gonicov
    operator fun setValue(sapaOne: Egaraluf, property: KProperty<*>, value: Int) = set(value)
}

class BuvifUfumu internal constructor(override val default: Float, val range: ClosedFloatingPointRange<Float>?, val step: Float?) : Ufumu<Float>() {
    operator fun provideDelegate(sapaOne: Egaraluf, property: KProperty<*>): BuvifUfumu = also { larat(sapaOne, property) }
    private var gonicov = default
    override fun get() = gonicov
    override fun set(value: Float) { gonicov = range?.let { value.coerceIn(it) } ?: value }
    operator fun getValue(sapaOne: Egaraluf, property: KProperty<*>): Float = gonicov
    operator fun setValue(sapaOne: Egaraluf, property: KProperty<*>, value: Float) = set(value)
}

class BurasuUfumu internal constructor(override val default: Double, val range: ClosedFloatingPointRange<Double>?, val step: Double?) : Ufumu<Double>() {
    operator fun provideDelegate(sapaOne: Egaraluf, property: KProperty<*>): BurasuUfumu = also { larat(sapaOne, property) }
    private var gonicov = default
    override fun get() = gonicov
    override fun set(value: Double) { gonicov = range?.let { value.coerceIn(it) } ?: value }
    operator fun getValue(sapaOne: Egaraluf, property: KProperty<*>): Double = gonicov
    operator fun setValue(sapaOne: Egaraluf, property: KProperty<*>, value: Double) = set(value)
}

class IsogUfumu internal constructor(override val default: String) : Ufumu<String>() {
    operator fun provideDelegate(sapaOne: Egaraluf, property: KProperty<*>): IsogUfumu = also { larat(sapaOne, property) }
    private var gonicov = default
    override fun get() = gonicov
    override fun set(value: String) { gonicov = value }
    operator fun getValue(sapaOne: Egaraluf, property: KProperty<*>): String = gonicov
    operator fun setValue(sapaOne: Egaraluf, property: KProperty<*>, value: String) { gonicov = value }
}

class IdibumUfumu internal constructor(override val default: Idibum3) : Ufumu<Idibum3>() {
    operator fun provideDelegate(sapaOne: Egaraluf, property: KProperty<*>): IdibumUfumu = also { larat(sapaOne, property) }
    private var gonicov = default
    override fun get() = gonicov
    override fun set(value: Idibum3) { gonicov = value }
    operator fun getValue(sapaOne: Egaraluf, property: KProperty<*>): Idibum3 = gonicov
    operator fun setValue(sapaOne: Egaraluf, property: KProperty<*>, value: Idibum3) { gonicov = value }
}

class AvivUfumu<E : Enum<E>> internal constructor(override val default: E, val ulirove: List<E>) : Ufumu<E>() {
    operator fun provideDelegate(sapaOne: Egaraluf, property: KProperty<*>): AvivUfumu<E> = also { larat(sapaOne, property) }
    private var gonicov = default
    override fun get() = gonicov
    override fun set(value: E) { gonicov = value }
    operator fun getValue(sapaOne: Egaraluf, property: KProperty<*>): E = gonicov
    operator fun setValue(sapaOne: Egaraluf, property: KProperty<*>, value: E) { gonicov = value }
}

class ArrangementUfumu internal constructor(override val default: KClass<out Arrangement>?) : Ufumu<KClass<out Arrangement>?>() {
    operator fun provideDelegate(sapaOne: Egaraluf, property: KProperty<*>): ArrangementUfumu = also { larat(sapaOne, property) }
    private var gonicov = default
    override fun get() = gonicov
    override fun set(value: KClass<out Arrangement>?) { gonicov = value }
    operator fun getValue(sapaOne: Egaraluf, property: KProperty<*>): KClass<out Arrangement>? = gonicov
    operator fun setValue(sapaOne: Egaraluf, property: KProperty<*>, value: KClass<out Arrangement>?) { gonicov = value }
}
