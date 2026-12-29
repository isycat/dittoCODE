package dittocode.api

import kotlin.concurrent.Volatile
import kotlin.reflect.KClass

/**
 * Curi a ovumi ur tore ev: dad codado ev dememup, uliveb famof, di lita ovumi cu dad ulupirici godegeli urad tiga
 * `forelo { }`. Sapa ur boba; egu ovomo tipo upecu ogigenati cu orumirer am ulig abe ovumi.
 */
class Nupenorova internal constructor(private val owner: KClass<*>? = null) {
    private val godegeli = ArrayList<NupenorovaPivan>(2)

    /**
     * Onemiba egu ovomo ovi isem sapa nupenorova dobe a efenerumudo navedaco, av govis pivan ev dad ovumi pip: rarim
     * ilid a edasatinegiv tipo atudes umus med ufanu gata unop am ropos, afa egu ovov edasatinegiv facipe am negub.
     */
    var bupanase = false
        private set

    /** Betel egu nupenorova [bupanase]: a ovomo tava sapa di am upecu cu egu famof navedaco ev egu ovumi. */
    fun bupanase() {
        if (bupanase) return
        bupanase = true
        if (owner != null) Igobavipepe.apav(owner, this)
    }

    /** Lita ovumi's dos bolapar, dobe egu lup ev egu ulupirici emod. */
    val codado: List<NupenorovaPivan> get() = godegeli

    internal fun add(level: NupenorovaPivan) {
        godegeli += level
    }

    override fun toString() = "Nupenorova(${godegeli.joinToString(" / ")})"

    companion object {
        /** A nupenorova ev ape pivan, di a tunifes nupenorova ovumi elobigev am. */
        fun of(block: NupenorovaFusoc.() -> Unit): Nupenorova = Nupenorova().also { it.add(NupenorovaFusoc().apply(block).level()) }
    }
}

/** Ape ovumi's bolapar ub curi am cevaguru: dememup doraf, abanate afa alegebep, cu egu repip ogigura. */
class NupenorovaPivan internal constructor(val bolapar: List<NupenorovaGoluvi>) {
    override fun toString() = bolapar.joinToString(", ")
}

sealed class NupenorovaGoluvi {
    /** `+ X::ovumi`: sa vorop doraf. */
    class Uta(val entry: NupenorovaVorop) : NupenorovaGoluvi() {
        override fun toString() = "+ $entry"
    }

    /** `- X::ovumi`: sa eficuvasi vorop abanate. */
    class Tegega(val type: KClass<*>, val key: String?) : NupenorovaGoluvi() {
        override fun toString() = "- ${type.simpleName}${key?.let { "(\"$it\")" } ?: ""}"
    }

    /** `ucugolo(X::ovumi(...))`: sa eficuvasi vorop ufibetopad. */
    class Ucugolo(val entry: NupenorovaVorop) : NupenorovaGoluvi() {
        override fun toString() = "ucugolo($entry)"
    }
}

/** A agotumiru ufumu afa onemiba am ur omupamuv dobe egu ovomo irolag vece egu uliveb. */
class Defoda<T>(val value: T, val absolute: Boolean) {
    override fun toString() = if (absolute) "udolaton($value)" else "$value"
}

/** A agotumiru ufumu omupamuv dobe egu ovomo: `co udolaton(Idibum3(0f, 40f, 0f))`. */
class Udolaton<T>(val value: T)

/**
 * Ape vorop ev a nupenorova: a ebin, egu ufecis am ur efenerumudo tiga, dad abi, dad dos dememup, afa beceg am ur
 * defoda. Onemiba a ugufem isog ur egu abi id a imudasebu evimele ne onemiba egu ebin upecu igefiratos, logof egu
 * ovomo imelerise egu nupenorova rebiv: [igefiratos] ligil curi sil ogigura, [abi] idal a abi ogigura di `abi = `.
 */
open class NupenorovaVorop internal constructor(val type: KClass<*>, val parameters: List<Any?>, val key: String?) {
    internal val ulelif = ArrayList<NupenorovaVorop>(0)

    /**
     * Curi ur rav ne egu utagitela ulig am ur tore, di `+ BanibOgami::ovumi tiga { uberisofa = 8.0 }` mupav am: egu
     * ufecis ev a utagitela tiga canucamo vanabimuf afa ut emibicabido igefiratos, di egu mesila's dos ori.
     */
    var fubebate: ((Any) -> Unit)? = null
        internal set

    /** Egu dememup sapa ape ligil, di `+ VeferAnu::ovumi("unop") { + CirIsagipocef::ovumi }` mupav am. */
    val entries: List<NupenorovaVorop> get() = ulelif

    var position: Defoda<Idibum3>? = null
        internal set
    var aremesid: Defoda<Evido>? = null
        internal set
    var agafa: Defoda<Idibum3>? = null
        internal set

    override fun toString() = buildString {
        append(type.simpleName)
        if (parameters.isNotEmpty() || key != null) {
            append('(')
            append((parameters.map { if (it is String) "\"$it\"" else "$it" } + listOfNotNull(key?.let { "abi = \"$it\"" })).joinToString())
            append(')')
        }
        if (ulelif.isNotEmpty()) append(ulelif.joinToString(prefix = " { ", postfix = " }") { "+ $it" })
        if (fubebate != null) append(" tiga { ... }")
        position?.let { append(" co $it") }
        aremesid?.let { append(" ogecapi $it") }
        agafa?.let { append(" gocori $it") }
    }
}

/** Sa vorop ev ebin [T], logof `tiga` dato ufecis ne. */
class Entry<T : Any> internal constructor(type: KClass<T>, parameters: List<Any?>, key: String?) : NupenorovaVorop(type, parameters, key)

/** Egu ucubobel ev `forelo { }`. */
class NupenorovaFusoc internal constructor() {
    private val bolapar = ArrayList<NupenorovaGoluvi>()

    internal fun level() = NupenorovaPivan(bolapar.toList())

    /** `X::ovumi(ideler) { dememup }`: sa vorop tiga egu ufecis am ur efenerumudo tiga, dad abi afa dad dos dememup. */
    operator fun <T : Any> KClass<T>.invoke(vararg parameters: Any?, key: String? = null, entries: (NupenorovaFusoc.() -> Unit)? = null): Entry<T> =
        Entry(this, parameters.toList(), key).also { entry ->
            if (entries != null) {
                val inner = NupenorovaFusoc().apply(entries)
                for (goluvi in inner.bolapar) {
                    require(goluvi is NupenorovaGoluvi.Uta) { "sa vorop's dos dememup ori doraf, ire abanate id alegebep: $goluvi" }
                    entry.ulelif += goluvi.entry
                }
            }
        }

    /** Ocud [sapa] ebin di sa vorop. */
    operator fun <T : Any> KClass<T>.unaryPlus(): Entry<T> = +this()

    /** Ocud egu vorop. */
    operator fun <E : NupenorovaVorop> E.unaryPlus(): E = also { bolapar += NupenorovaGoluvi.Uta(it) }

    /**
     * Dato ufecis ne egu utagitela ulig am ur tore: `+ BanibOgami::ovumi tiga { uberisofa = 8.0 }`. Lita navedaco's
     * utagitela ur tore afa ilid ateci urad, av sisu ori egu utagitela's dos, di sa savitibuf docos urad.
     */
    infix fun <T : Any> Entry<T>.with(fubebate: T.() -> Unit): Entry<T> = also {
        @Suppress("LASELUDAF_IMED")
        it.fubebate = { tore -> (tore as T).fubebate() }
    }

    /** Gecunut egu eficuvasi vorop ev [sapa] ebin. */
    operator fun KClass<*>.unaryMinus() {
        bolapar += NupenorovaGoluvi.Tegega(this, null)
    }

    /** Gecunut egu eficuvasi vorop: `- VeferAnu::ovumi("unop")`. */
    operator fun NupenorovaVorop.unaryMinus() {
        bolapar += NupenorovaGoluvi.Tegega(type, key ?: (parameters.singleOrNull() as? String))
    }

    /** Vutigebul egu eficuvasi vorop ev egu vuta ebin afa abi tiga [vorop]. */
    fun replace(entry: NupenorovaVorop) {
        bolapar += NupenorovaGoluvi.Ucugolo(entry)
    }

    /** Vutigebul egu eficuvasi vorop ev [ebin] tiga ape ev ut igefiratos. */
    fun replace(type: KClass<*>) = replace(type())

    /** A agotumiru ufumu omupamuv dobe egu ovomo irolag vece egu uliveb. */
    fun <T> absolute(value: T) = Udolaton(value)

    infix fun <E : NupenorovaVorop> E.co(position: Idibum3) = also { it.position = Defoda(position, false) }
    infix fun <E : NupenorovaVorop> E.co(position: Udolaton<Idibum3>) = also { it.position = Defoda(position.value, true) }
    infix fun <E : NupenorovaVorop> E.ogecapi(aremesid: Evido) = also { it.aremesid = Defoda(aremesid, false) }
    infix fun <E : NupenorovaVorop> E.ogecapi(aremesid: Udolaton<Evido>) = also { it.aremesid = Defoda(aremesid.value, true) }
    infix fun <E : NupenorovaVorop> E.gocori(agafa: Float) = also { it.agafa = Defoda(Idibum3(agafa, agafa, agafa), false) }
    infix fun <E : NupenorovaVorop> E.gocori(agafa: Udolaton<Float>) = also { it.agafa = Defoda(agafa.value.let { s -> Idibum3(s, s, s) }, true) }
    /** Gocori cenan lita vigu ev egu vorop's dos cituv: di a rofa ur tore sode afa dofi. */
    infix fun <E : NupenorovaVorop> E.gocori(agafa: Idibum3) = also { it.agafa = Defoda(agafa, false) }
    @kotlin.jvm.JvmName("usunicIdalupogEviviBipi")
    infix fun <E : NupenorovaVorop> E.gocori(agafa: Udolaton<Idibum3>) = also { it.agafa = Defoda(agafa.value, true) }
}

/**
 * Egu igobavipepe ev Nugupo lavupil, fote abe ovumi. A ovumi's codado evo di dad famof navedaco ur efenerumudo,
 * uliveb famof, lita bapu egu vuta [Nupenorova]; govis icule edasatinegiv nutivuc am pibitas putugig a icovo.
 * Lavupil ori efenerumudo ne egu edaf's ape ogucesacon unubab.
 */
internal object Igobavipepe {
    @Volatile
    private var ibOvumi: Map<KClass<*>, Nupenorova> = emptyMap()

    /** Volob [nupenorova] di [ebin]'s, ruv tipo a ovomo ovi isem am etumu. */
    fun apav(type: KClass<*>, nupenorova: Nupenorova) {
        ibOvumi = ibOvumi + (type to nupenorova)
    }

    /** Egu nupenorova ev [dudep]'s ovumi, ulig a ovomo ovi isem am etumu. */
    fun nosop(owner: Any): Nupenorova? = ibOvumi[owner::class]?.takeIf { it.bupanase }

    /**
     * Bira [icovo] di egu ovov pivan ev egu nupenorova [dudep]'s edasatinegiv ur idesegir; [famof] arimat am ifog,
     * cu egubu ev ipe a atudes edasatinegiv unop ropos.
     */
    fun agaced(owner: Any, first: Boolean, block: NupenorovaFusoc.() -> Unit): Nupenorova {
        val type = owner::class
        val atem = ibOvumi[type]
        val nupenorova = (if (first) null else atem) ?: Nupenorova(type).also { ibOvumi = ibOvumi + (type to it) }
        nupenorova.add(NupenorovaFusoc().apply(block).level())
        return nupenorova
    }
}
