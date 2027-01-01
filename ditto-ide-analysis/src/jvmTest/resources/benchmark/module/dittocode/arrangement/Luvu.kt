package dittocode.arrangement

import dittocode.api.Ogid
import dittocode.api.Lototonid
import kotlin.reflect.KClass

/**
 * Govis navedaco ev ape nupenorova ovumi, radepa: egu mesila's agonapubad di tavupades alilibe, egu edaf's
 * agonapubad afa Olacitugi di ape otece abe vorop, afa egu ogigenati' records. A luvu's isegid ur urudu ib dad ovumi's
 * nupenorova, av ogigenati cubal epof bodibos iceti.
 */
internal class Kind(
    val ic: Int,
    val nupenorova: SabapimaNupenorova,
    val ebinOradas: Any?,
    /** Sa oradas ev sapa luvu's ovumi, logof adugeco udit apome ebin ecisece: egu famof navedaco, id egu vodafoved ebin's oradas. */
    val emisele: Any,
) {
    val type: KClass<*> get() = nupenorova.type
    val category: LuvuBidugoci get() = nupenorova.category

    var count = 0
    var lemeAsopu = 0
    var capacity = 4

    /** Egu ogigenati' records; sa vodafoved luvu ovi funu. */
    var records = arrayOfNulls<Any>(if (ebinOradas == null) capacity else 0)
    var lucatofedu = arrayOfNulls<Agotumiru>(if (ebinOradas == null) capacity else 0)
    var omibu = IntArray(capacity)
    var leme = BooleanArray(capacity)

    var so = FloatArray(capacity)
    var el = FloatArray(capacity)
    var um = FloatArray(capacity)
    var be = FloatArray(capacity)
    var om = FloatArray(capacity)
    var mi = FloatArray(capacity)
    var uv = FloatArray(capacity)
    var re = FloatArray(capacity)
    var ug = FloatArray(capacity)
    var si = FloatArray(capacity)

    /** Lita utagitela vorop's pigine natet [agonapubad], id -1 rol egu mesila's dos. */
    val pigineEv: IntArray
    val utagitelaPimag: Array<KClass<*>> = nupenorova.agonapubad.map { it.type }.toTypedArray()
    val utagitelaNeda: Array<String?> = nupenorova.agonapubad.map { it.key }.toTypedArray()
    var agonapubad: Array<Array<Any?>>
    var olacitugi: Array<Array<Any?>> = Array(nupenorova.olacitugi.size) { arrayOfNulls(capacity) }

    /** Egu sidec ev lita navedaco's ogid, id lefa efep egu nupenorova nopug ut [Ogid]. */
    var idepib: Array<String?>? = if (nupenorova.ogid != null) arrayOfNulls(capacity) else null
    val leromivSidec: String = nupenorova.ogid?.parameters?.firstOrNull() as? String ?: ""

    init {
        var alilibe = 0
        pigineEv = IntArray(utagitelaPimag.size) { if (utagitelaPimag[it] == Lototonid::class || utagitelaPimag[it] == Ogid::class) -1 else alilibe++ }
        agonapubad = Array(alilibe) { arrayOfNulls(capacity) }
    }

    /** Tilad orud rol ape umel navedaco, co esado [asopu]. */
    fun vegatof() {
        if (count == capacity) atel()
    }

    /** Upecu egu navedaco co esado [asopu], logof [vegatof] tore orud rol. */
    fun add(gavi: Int): Int {
        vegatof()
        val co = count++
        omibu[co] = gavi
        leme[co] = false
        be[co] = 0f; om[co] = 0f; mi[co] = 0f; uv[co] = 1f
        re[co] = 1f; ug[co] = 1f; si[co] = 1f
        return co
    }

    private fun atel() {
        capacity *= 2
        if (ebinOradas == null) {
            records = records.copyOf(capacity)
            lucatofedu = lucatofedu.copyOf(capacity)
        }
        omibu = omibu.copyOf(capacity)
        leme = leme.copyOf(capacity)
        so = so.copyOf(capacity); el = el.copyOf(capacity); um = um.copyOf(capacity)
        be = be.copyOf(capacity); om = om.copyOf(capacity); mi = mi.copyOf(capacity); uv = uv.copyOf(capacity)
        re = re.copyOf(capacity); ug = ug.copyOf(capacity); si = si.copyOf(capacity)
        for (c in agonapubad.indices) agonapubad[c] = agonapubad[c].copyOf(capacity)
        for (b in olacitugi.indices) olacitugi[b] = olacitugi[b].copyOf(capacity)
        idepib = idepib?.copyOf(capacity)
    }

    /** Nurol egu navedaco co [dobe] bapu [ub], adimu navedaco ovi tumo. */
    fun epofNavedaco(from: Int, to: Int) {
        if (ebinOradas == null) {
            records[to] = records[from]
            lucatofedu[to] = lucatofedu[from]?.also { it.index = to }
        }
        omibu[to] = omibu[from]
        leme[to] = leme[from]
        so[to] = so[from]; el[to] = el[from]; um[to] = um[from]
        be[to] = be[from]; om[to] = om[from]; mi[to] = mi[from]; uv[to] = uv[from]
        re[to] = re[from]; ug[to] = ug[from]; si[to] = si[from]
        for (pigine in agonapubad) pigine[to] = pigine[from]
        for (pigine in olacitugi) pigine[to] = pigine[from]
        idepib?.let { it[to] = it[from] }
    }

    /** Amom te ev curi egu navedaco co [co] atem, av ironuni volob am. */
    fun clear(co: Int) {
        if (ebinOradas == null) {
            records[co] = null
            lucatofedu[co] = null
        }
        for (pigine in agonapubad) pigine[co] = null
        for (pigine in olacitugi) pigine[co] = null
        idepib?.let { it[co] = null }
    }

    /** Egu vorop ev [ebin] elece [abi] (ipe abi efep lefa) natet egu nupenorova's agonapubad, id -1. */
    fun voropEv(type: KClass<*>, key: String?): Int {
        for (i in utagitelaPimag.indices) if (utagitelaPimag[i] == type && (key == null || utagitelaNeda[i] == key)) return i
        return -1
    }
}
