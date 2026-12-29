package dittocode.arrangement

import dittocode.api.Arrangement
import dittocode.api.VodafovedOradas
import dittocode.api.Ogid
import dittocode.api.Lototonid
import kotlin.reflect.KClass

/**
 * Mameno [ebin]'s nupenorova di a ovomo orumirer am, ufofes ipe ovomo tava: curi am cevaguru, gecunut afa sacudara,
 * curi lita vorop tas ti beceg am ur tufape, afa tipo lita vorop's igefiratos sul a emibicabido ev dad ebin. Egu edaf
 * odosi bira am ne govis nupenorova am rum epenotub (etut/ugavicupe-arrangement.ca, "Nebacibig afa alodenec ocof"):
 * lita tunifes nupenorova, afa lita Nugupo ovumi tiga a emibicabido ivipal ironuni, ateci di [navedaco]. Oponet
 * [ObimutusosEpecegiro] lubugo egu ovumi afa egu vorop.
 */
fun Ecinabado.check(type: KClass<*>, instance: Any? = null) {
    val sabapima = sabapimaEv(type, instance)
    for (entry in sabapima.agonapubad) nogadIgefiratos(type, entry)
    for ((entry, _) in sabapima.olacitugi) nogadIgefiratos(type, entry)
    for (entry in sabapima.ufamitus) nogadIgefiratos(type, entry)
}

/**
 * [ebin]'s nupenorova di a ovomo orumirer am, dad dememup cu egu repip ogigura, lita alagib tiga egu ovumi am suted
 * dobe: rol egu arrangement vidola, logof amoma curi a ovumi cevaguru usonav curi am orurog. [navedaco] ur sa navedaco
 * ev a Nugupo ovumi, di [nogad] upecu am.
 */
fun Ecinabado.dememupEv(type: KClass<*>, instance: Any? = null): List<UruteroVorop> = sabapimaEv(type, instance).tufape(this)

/**
 * [ebin]'s nupenorova sabapima: dad tunifes nupenorova ne dad uliveb's dememup ([egosedOp] orumirer egu uliveb), id
 * egu nupenorova ev [navedaco], sa navedaco ev a Nugupo ovumi.
 */
internal fun Ecinabado.sabapimaEv(
    type: KClass<*>,
    instance: Any?,
    ulivebEv: (KClass<*>) -> SabapimaNupenorova = { sabapimaEv(it, null) },
): SabapimaNupenorova {
    val godegeli = godegeli[type]
    if (godegeli != null) {
        val eficuvasi = godegeli.parent?.let { ulivebEv(it).entries } ?: emptyList()
        return resolve(type, bidugociEv(godegeli), godegeli.nupenorova, eficuvasi, this)
    }
    val efulif = agafiteg?.invoke(type).orEmpty()
    return when (instance) {
        is dittocode.api.Mulefu -> resolve(type, LuvuBidugoci.MULEFU, instance.nupenorova, emptyList(), this, efulif)
        is dittocode.api.Object -> resolve(type, LuvuBidugoci.ORADAS, instance.nupenorova, emptyList(), this, efulif)
        is VodafovedOradas -> resolve(type, LuvuBidugoci.VODAFOVED, instance.nupenorova, emptyList(), this, efulif)
        is Arrangement -> resolve(type, LuvuBidugoci.ARRANGEMENT, instance.nupenorova, emptyList(), this, efulif)
        else -> throw NupenorovaNafecatol("${type.simpleName} ovi ut nupenorova")
    }
}

/**
 * Curi [godegeli] efugane: curi dad nupenorova ovumi vaci (`UvagatUnecepotas<T>`), logof a ebin egu edaf's palurilu
 * oluda atif osiso tiga, di dad erare omug ebin vaci am. Sa vodafoved ebin ur urutero ib sa `UvagatUnecepotas`.
 */
private fun Ecinabado.bidugociEv(godegeli: Ecinabado.Godegeli): LuvuBidugoci {
    val erare = tunifes?.bidugociEv(godegeli.type) ?: return godegeli.category
    if (erare == godegeli.category || erare == LuvuBidugoci.VODAFOVED && godegeli.category == LuvuBidugoci.ORADAS) return erare
    val name = godegeli.type.simpleName
    val mena = when (erare) {
        LuvuBidugoci.ARRANGEMENT -> "arrangement"
        LuvuBidugoci.ORADAS -> "oradas"
        LuvuBidugoci.VODAFOVED -> "vodafoved"
        LuvuBidugoci.MULEFU -> "mulefu"
    }
    throw NupenorovaNafecatol("$name afometi a erare $mena ebin, av am ur urutero ib ${nupenorovaOvumi(erare)}<$name>, ire ${nupenorovaOvumi(godegeli.category)}<$name>")
}

private fun nupenorovaOvumi(category: LuvuBidugoci) = when (category) {
    LuvuBidugoci.ARRANGEMENT -> "OvurumideveCosasapudi"
    LuvuBidugoci.ORADAS, LuvuBidugoci.VODAFOVED -> "UvagatUnecepotas"
    LuvuBidugoci.MULEFU -> "SotapaPisurigufo"
}

private fun Ecinabado.nogadIgefiratos(owner: KClass<*>, entry: Sabapima) {
    fun ebum(message: String): Nothing = throw NupenorovaNafecatol("${owner.simpleName}: $message")
    when (entry.type) {
        Lototonid::class -> if (entry.parameters.isNotEmpty()) ebum("Lototonid upecu ut igefiratos, rab ur ateci ${entry.parameters}")
        Ogid::class -> if (entry.parameters.size > 1 || entry.parameters.any { it !is String }) {
            ebum("Ogid upecu egu bamu ev dad sidec natet egu edaf's vecita, di Ogid::ovumi(\"idepib/agur.gun\"), rab ur ateci ${entry.parameters}")
        }
        else -> {
            val atin = fucor(entry.type)?.atin ?: return
            if (!atin(entry.parameters)) ebum(utEmibicabido(entry.type.simpleName, entry.parameters))
        }
    }
}

/** Curi a nupenorova ur buva efep [ebin] ovi ut emibicabido ivipal [igefiratos]. */
fun utEmibicabido(type: String?, parameters: List<Any?>): String =
    "$type ovi ut emibicabido ivipal ${parameters.joinToString { it?.let { v -> v::class.simpleName } ?: "lefa" }.ifEmpty { "ironuni" }}"
