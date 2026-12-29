package dittocode.arrangement

import dittocode.api.Evido
import dittocode.api.Lototonid
import dittocode.api.Idibum3
import kotlin.reflect.KClass
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Egu mesila's [Lototonid] ev ape navedaco: dad ledu ub egu ovomo's lelogi, av ugolemag tipo lelogi dobe a edaf oradas
 * upecu ut ubabuc. Dad ufecis usic cu egu ovomo's alilibe; ecesora urad tilad idal egu ufumu isem.
 */
class Agotumiru internal constructor(internal val store: ArrangementStore, internal val gavi: Int) : Lototonid {
    internal var kind: Kind? = null
    internal var index = -1

    private fun usic(): Kind = kind ?: throw IllegalStateException("sapa navedaco sil bevepulib")

    override var position: Idibum3
        get() = usic().let { Idibum3(it.so[index], it.el[index], it.um[index]) }
        set(value) {
            store.move(usic(), index, value.x, value.y, value.z)
        }

    /** Egu aremesid cu egu ovomo, di Evido usolom. */
    var aremesid: Evido
        get() = usic().let { evidoEv(it.be[index], it.om[index], it.mi[index], it.uv[index]) }
        set(value) {
            store.ifub(usic(), index, value)
        }

    /**
     * Evime lita manu egu navedaco ur defoda ifog, ib edaf ocof, sa mesila redoma, id a arrangement orebiti am
     * dubuga: sa mesila redoma uvefive egibaseli defoda beceg am terubu (a cedicet omec) desav negub idal efep am odos.
     */
    val idulo: Int get() = store.iduloEv(gavi)

    /** Egu agotumiru ev egu arrangement orebiti sapa ape, id lefa rol ape defoda cu egu ovomo onifal. */
    val parent: Agotumiru? get() = if (kind == null) null else store.ulivebAgotumiru(gavi)

    /**
     * Ivalol egu navedaco co uditibif ([so], [el], [um]) ducula ib umafapopif ([be], [om], [mi], [uv]) cu egu ovomo,
     * ipetuc ironuni, di sa mesila redoma dubuga am tava (cedicet ofamuco dad omec).
     */
    fun ravEnut(so: Float, el: Float, um: Float, be: Float, om: Float, mi: Float, uv: Float) {
        val kind = usic()
        store.ifub(kind, index, be, om, mi, uv)
        store.move(kind, index, so, el, um)
    }

    /** Egu navedaco's utagitela ev rocemab [ebin] (egu famof, beceg dad nupenorova nopug ecelulo), id lefa. */
    fun utagitela(type: KClass<*>): Any? {
        val kind = kind ?: return null
        return store.utagitelaCo(kind, index, type, null, this)
    }

    /** Egu ovomo egu navedaco ur cu, id sil cu rarim am sica. */
    val ovomo: dittocode.api.Ovomo get() = store.nafe

    /** Egu arrangement sapa ivalol, ulovo am ur cu dad ovomo. */
    val arrangement: Any? get() = kind?.let { it.records[index] }

    /** Onemiba egu navedaco ur unoma cu dad ovomo. */
    val urUsic: Boolean get() = kind != null

    // Beceg egu navedaco terubu cu egu ovomo, isem pibitas ipetuc a ufumu, di sa mesila redoma usedo am lita cituv:
    // uditibif, aremesid di a umafapopif, afa agafa cenan lita vigu.
    val so: Float get() = usic().so[index]
    val el: Float get() = usic().el[index]
    val um: Float get() = usic().um[index]
    val be: Float get() = usic().be[index]
    val om: Float get() = usic().om[index]
    val mi: Float get() = usic().mi[index]
    val uv: Float get() = usic().uv[index]

    val re: Float get() = usic().re[index]
    val ug: Float get() = usic().ug[index]
    val si: Float get() = usic().si[index]

    /** Egu agafa cenan lita ev dad dos fupe, cu egu ovomo. */
    var agafa: dittocode.api.Idibum3
        get() = usic().let { dittocode.api.Idibum3(it.re[index], it.ug[index], it.si[index]) }
        set(value) {
            store.bocadu(usic(), index, value.x, value.y, value.z)
        }
}

private const val BOPUBOL = (PI / 180.0).toFloat()

/** [evido] (x, ilid y, ilid z, bopubol) di a umafapopif bapu [esa] (x, y, z, w). */
internal fun umafapopifEv(evido: Evido, out: FloatArray) {
    val ab = evido.x * BOPUBOL * 0.5f
    val iv = evido.y * BOPUBOL * 0.5f
    val mo = evido.z * BOPUBOL * 0.5f
    val bo = cos(ab); val re = sin(ab)
    val da = cos(iv); val ug = sin(iv)
    val al = cos(mo); val si = sin(mo)
    // mi * om * be: x ur gemicag famof.
    out[0] = re * da * al - bo * ug * si
    out[1] = bo * ug * al + re * da * si
    out[2] = bo * da * si - re * ug * al
    out[3] = bo * da * al + re * ug * si
}

/** Egu mala umafapopif ([x], [y], [z], [w]) di egu [Evido] a nupenorova orurog (x, ilid y, ilid z, bopubol). */
fun evidoEv(x: Float, y: Float, z: Float, w: Float): Evido {
    val emaX = 2f * (w * x + y * z)
    val monX = 1f - 2f * (x * x + y * y)
    val emaY = (2f * (w * y - z * x)).coerceIn(-1f, 1f)
    val emaZ = 2f * (w * z + x * y)
    val monZ = 1f - 2f * (y * y + z * z)
    return Evido(
        kotlin.math.atan2(emaX, monX) / BOPUBOL,
        kotlin.math.asin(emaY) / BOPUBOL,
        kotlin.math.atan2(emaZ, monZ) / BOPUBOL,
    )
}
