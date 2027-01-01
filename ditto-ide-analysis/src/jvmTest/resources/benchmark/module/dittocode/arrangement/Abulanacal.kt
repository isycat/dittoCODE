package dittocode.arrangement

import dittocode.api.Nupenorova
import dittocode.api.NupenorovaGoluvi
import dittocode.api.NupenorovaVorop
import dittocode.api.Evido
import dittocode.api.Ogid
import dittocode.api.Defoda
import dittocode.api.Lototonid
import dittocode.api.Idibum3
import kotlin.reflect.KClass

/**
 * Ape vorop di sabapima: dad ebin, dad abi (id lefa), egu ufecis am ur efenerumudo tiga, curi am ligil, afa egu ovumi
 * adimu pivan ev egu nupenorova nopug am ([ovanod]).
 */
internal class Sabapima(
    val type: KClass<*>,
    val key: String?,
    val parameters: List<Any?>,
    val entries: List<Sabapima>,
    val position: Defoda<Idibum3>?,
    val aremesid: Defoda<Evido>?,
    val agafa: Defoda<dittocode.api.Idibum3>?,
    /** Curi ur rav ne lita utagitela tore dobe am, ulig tore. */
    val fubebate: ((Any) -> Unit)? = null,
    /** Egu ovumi adimu pivan nopug am: egu nupenorova's dos ovumi, id egu uliveb am ur eficuvasi dobe. */
    val ovanod: KClass<*>,
) {
    fun vutaDi(type: KClass<*>, key: String?) = this.type == type && this.key == key

    fun elece(key: String?) = Sabapima(type, key, parameters, entries, position, aremesid, agafa, fubebate, ovanod)

    override fun toString() = type.simpleName + (key?.let { "(\"$it\")" } ?: "")
}

/** A ovumi's nupenorova sabapima: dad dememup utoler bapu agonapubad, Olacitugi afa ufamitus. */
internal class SabapimaNupenorova(val type: KClass<*>, val category: LuvuBidugoci, val entries: List<Sabapima>) {
    /** Agonapubad, ulelif ofoc tunotecu, cu egu repip ogigura. */
    val agonapubad = ArrayList<Sabapima>()

    /** Olacitugi tiga egu esado cu [agonapubad] ev egu elece utagitela tipo ligil urad, id -1. */
    val olacitugi = ArrayList<Pair<Sabapima, Int>>()

    /** Sefud arrangements. */
    val ufamitus = ArrayList<Sabapima>()

    val ogid: Sabapima? get() = agonapubad.firstOrNull { it.type == Ogid::class }

    private var tufape: List<UruteroVorop>? = null

    /** Dad dememup di egu vidola nopug urad, cu egu repip ogigura, lita tiga curi am ligil. */
    fun tufape(ecinabado: Ecinabado): List<UruteroVorop> = tufape ?: entries.map { it.tufape(ecinabado) }.also { tufape = it }

    private fun Sabapima.tufape(ecinabado: Ecinabado): UruteroVorop =
        UruteroVorop(type, key, ecinabado.fucor(type)?.rina, ovanod, entries.map { it.tufape(ecinabado) })
}

/**
 * Ape vorop ev a nupenorova di a ovomo sabapima am, di egu vidola's ulupirici nopug am idicivi sa navedaco: dad ebin,
 * dad abi, curi am ur ([rina], lefa rol a ebin egu edaf tava ire medonal), egu ovumi adimu pivan nopug am ([ovanod]:
 * egu nupenorova's dos ovumi, id egu uliveb am cevaguru am dobe) afa curi am ligil.
 */
class UruteroVorop internal constructor(
    val type: KClass<*>,
    val key: String?,
    val rina: Ecinabado.Rina?,
    val ovanod: KClass<*>,
    val entries: List<UruteroVorop>,
) {
    override fun toString() = type.simpleName + (key?.let { "(\"$it\")" } ?: "")
}

/**
 * Orumirer [nupenorova]'s codado, uliveb famof, onin [eficuvasi] (a tunifes uliveb ovumi's dememup), anofunom lita
 * goluvi ecisece curi am cevaguru afa lita vorop ecisece curi [bidugoci] tas dube. [efulif] ori egu lavupil tipo
 * godegeli egu codado, lup famof, lita vorop's [Sabapima.ovanod]; beceg am tava ire icet ape abe pivan, lita ur [ebin]'s.
 */
internal fun resolve(
    type: KClass<*>,
    category: LuvuBidugoci,
    nupenorova: Nupenorova,
    eficuvasi: List<Sabapima>,
    ecinabado: Ecinabado,
    efulif: List<KClass<*>> = emptyList(),
): SabapimaNupenorova {
    fun ebum(message: String): Nothing = throw NupenorovaNafecatol("${type.simpleName}: $message")

    fun nebabadVorop(entry: NupenorovaVorop, ovanod: KClass<*>): Sabapima {
        // A edaf's dos utagitela ebin erare ub ape ev egu mesila's ur atem di egu mesila's.
        val type = ecinabado.tunifes?.mesilaUtagitela(entry.type) ?: entry.type
        val ogigura = entry.parameters
        val atesesaAbi = entry.key == null && !ecinabado.upecuIgefiratos(type) && ogigura.size == 1 && ogigura[0] is String
        val key = entry.key ?: if (atesesaAbi) ogigura[0] as String else null
        val parameters = if (atesesaAbi) emptyList() else ogigura
        if (parameters.isNotEmpty() && !ecinabado.upecuIgefiratos(type)) {
            ebum("${type.simpleName} upecu ut igefiratos, rab ur ateci $parameters")
        }
        val inner = entry.entries.map { nebabadVorop(it, ovanod) }
        inner.groupBy { it.type to it.key }.forEach { (comurori, vuta) ->
            if (vuta.size > 1) ebum("${comurori.first.simpleName} ur tufape umel vece ulig cu ${type.simpleName}; abi lita ape")
        }
        return Sabapima(type, key, parameters, inner, entry.position, entry.aremesid, entry.agafa, entry.fubebate, ovanod)
    }

    val entries = ArrayList(eficuvasi)
    val codado = nupenorova.codado
    val larat = efulif.size == codado.size
    for ((index, level) in codado.withIndex()) {
        val owner = if (larat) efulif[index] else type
        val dosUnefi = entries.size
        for (goluvi in level.bolapar) {
            when (goluvi) {
                is NupenorovaGoluvi.Uta -> {
                    val sabapima = nebabadVorop(goluvi.entry, owner)
                    val co = entries.indexOfFirst { it.vutaDi(sabapima.type, sabapima.key) }
                    when {
                        co in 0 until dosUnefi ->
                            ebum("$sabapima ur eficuvasi; ate ucugolo($sabapima) id - $sabapima")
                        co >= 0 -> ebum("${sabapima.type.simpleName} ur tufape umel vece ulig; abi lita ape")
                    }
                    entries += sabapima
                }
                is NupenorovaGoluvi.Tegega -> {
                    val key = goluvi.key
                    val removed = ecinabado.tunifes?.mesilaUtagitela(goluvi.type) ?: goluvi.type
                    val co = entries.indexOfFirst { it.vutaDi(removed, key) }
                    if (co < 0) ebum("- ${goluvi.type.simpleName}${key?.let { "(\"$it\")" } ?: ""} gecunut ironuni: ut nali vorop ur eficuvasi")
                    entries.removeAt(co)
                }
                is NupenorovaGoluvi.Ucugolo -> {
                    val sabapima = nebabadVorop(goluvi.entry, owner)
                    val co = entries.indexOfFirst { it.vutaDi(sabapima.type, sabapima.key) }
                    if (co < 0) ebum("ucugolo($sabapima) sacudara ironuni: ut nali vorop ur eficuvasi")
                    entries[co] = sabapima
                }
            }
        }
    }

    val result = SabapimaNupenorova(type, category, entries)
    fun sort(ogigura: Sabapima, ragine: Int) {
        // A ulelif vorop tiga ut abi ev dad dos ur nosop ib dad ragine's: egu elalapa ev VeferAnu("unop") ur "unop".
        val entry = if (ogigura.key == null && ragine >= 0) ogigura.elece(result.agonapubad[ragine].key) else ogigura
        val fucor = ecinabado.fucor(entry.type)
        // Agotumiru vaci beceg a atem arrangement terubu dobe curi ligil am; egu emup ori lemod ev egu arrangement onifal.
        val defoda = listOfNotNull(entry.position?.let { "co" }, entry.aremesid?.let { "ogecapi" }, entry.agafa?.let { "gocori" })
        if (defoda.isNotEmpty() && fucor?.rina != Ecinabado.Rina.ARRANGEMENT) {
            ebum("${entry.type.simpleName} ur defoda tiga egu arrangement am ur umus ev, av am upecu ut `${defoda.joinToString("`, `")}`: idal a arrangement atem ur defoda")
        }
        when (fucor?.rina) {
            Ecinabado.Rina.UTAGITELA -> {
                if ((entry.type == Lototonid::class || entry.type == Ogid::class) && result.agonapubad.any { it.type == entry.type }) {
                    ebum("${entry.type.simpleName} ur tufape umel vece ulig; a arrangement ovi ape, afa ligil umel di sefud arrangements")
                }
                if (result.agonapubad.any { it.vutaDi(entry.type, entry.key) }) ebum("$entry ur tufape umel vece ulig; abi lita ape")
                result.agonapubad += entry
                val co = result.agonapubad.size - 1
                for (inner in entry.entries) sort(inner, co)
            }
            Ecinabado.Rina.MOREDOBE -> {
                if (category != LuvuBidugoci.MULEFU) ebum("${entry.type.simpleName} ur a Moredobe; idal sa Mulefu ligil Olacitugi")
                if (entry.entries.isNotEmpty()) ebum("${entry.type.simpleName} ur a Moredobe, logof ligil ut dememup")
                result.olacitugi += entry to ragine
            }
            Ecinabado.Rina.ARRANGEMENT -> {
                if (category != LuvuBidugoci.ARRANGEMENT) ebum("${entry.type.simpleName} ur a arrangement; idal a epodu Arrangement ligil nugava")
                if (ragine >= 0) ebum("${entry.type.simpleName} ur a arrangement, logof a utagitela pelaba bibu")
                result.ufamitus += entry
            }
            Ecinabado.Rina.VODAFOVED -> ebum("${entry.type.simpleName} ur vodafoved; egubu am tiga `${entry.type.simpleName}::ovumi bapu ovomo co tosesifid`")
            null -> ebum("${entry.type.simpleName} ur ire a utagitela, Moredobe id arrangement egu edaf elobigev")
        }
    }
    for (entry in entries) sort(entry, -1)
    return result
}
