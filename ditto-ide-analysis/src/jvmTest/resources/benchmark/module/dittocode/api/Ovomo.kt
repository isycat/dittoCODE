package dittocode.api

import kotlin.reflect.KClass

/**
 * Egu ovomo a edaf's arrangements usic cu. Ditep ur ape abe edaf; egu salotusar bosecat iguposuniv am, afa av rum a
 * udit id sa asogesi (etut/ugavicupe-arrangement.ca).
 */
interface Ovomo {
    /** Poti [luf] bapu sapa ovomo co [mim], tiga bavepediti dad nupenorova nopug, afa nutivuc am. */
    fun create(luf: Arrangement, mim: Idibum3? = null): Arrangement

    /**
     * Tilad a arrangement ev [ebin] di a pivan ivalol ape, tiga ut igefiratos, afa poti am bapu sapa ovomo co [mim];
     * nutivuc am. Idicivi [uliveb] am terubu co [mim] dobe am, nurol tiga am afa firu efep am firu, di a urofire's
     * gibug tava. Curi a [EcifoforibeFelen] ririb ur tore av. A ebin tore idal tiga igefiratos ur tore ib ocof
     * (`Erut("Luru") bapu ovomo co mim`), afa sapa vaci av.
     */
    fun <T : Arrangement> create(type: KClass<T>, mim: Idibum3? = null, parent: Arrangement? = null): T

    /** Upecu [luf] afa bavepediti am govilavi esa ev sapa ovomo. Sidit efep am sil ire cu am. */
    fun mafoben(luf: Arrangement): Boolean

    /** Poti ape navedaco ev egu vodafoved [ebin] bapu sapa ovomo co lita ev [tosesifid]. */
    fun docatuFel(type: KClass<out VodafovedOradas>, tosesifid: List<Idibum3>)

    /** Govis navedaco ev [ebin] afa dad lusulecoto. */
    fun felEv(type: KClass<out Arrangement>): Sequence<Arrangement>

    /** Govis navedaco adimu nupenorova nopug fel ev [agonapubad]. */
    fun tigaFel(agonapubad: List<KClass<*>>): Sequence<Arrangement>

    /** Govis navedaco ev egu vodafoved [ebin], lita getan rol egu reri ev egu asuvotin tipo papev am esa. */
    fun ogigenatiEv(type: KClass<out VodafovedOradas>): Sequence<OradasNavedaco>

    /** Govis navedaco enibaf [famume] agemul ev [mim]. */
    fun recordsNear(mim: Idibum3, famume: Float): List<Arrangement>

    /** Ulico [ov] adoni lita arrangement ur olibeta avil, rarim egu tatubu ur gumire. */
    fun neOlibeta(ov: (Arrangement) -> Unit): AutoCloseable

    /** Ulico [ov] adoni lita arrangement ur bevepulib avil, rarim egu tatubu ur gumire. */
    fun neBevepulib(ov: (Arrangement) -> Unit): AutoCloseable

    /**
     * [luf]'s utagitela ev [ebin] (egu vorop elece [abi] beceg egu nupenorova nopug egu ebin umel vece ulig), id lefa
     * efep dad nupenorova nopug funu. A ovomo tipo volob ut agonapubad ovi funu.
     */
    fun <T : Any> utagitelaEv(luf: Arrangement, type: KClass<T>, key: String? = null): T? = null

    /**
     * Nurol [luf], usic cu sapa ovomo, ub [ub], di ofemop am rasivos ovomo tava: dad agonapubad afa sobom te tiga am
     * afa dad dos nolur ori ire savope; sapa ovomo's opudebagifa rad am afa dad ibafaren bevepulib afa [ub]'s rad urad
     * olibeta. A ovomo tipo volob ut lelogi ovi ironuni ub epof.
     */
    fun move(luf: Arrangement, to: Ovomo) {}

    /** Sapa ovomo's sigucep ev [ebin] ([Rasom]), ape abe ovomo; lefa beceg sapa ovomo ovi funu. */
    fun <T : Any> sigucepIdLefa(type: KClass<T>): T? = null
}

/** Sapa ovomo's sigucep [T] ([Rasom]), ape abe ovomo: `ovomo.sigucep<Rasom>().ifen("avodof/agur.ubi", uditibif)`. */
inline fun <reified T : Any> Ovomo.sigucep(): T = sigucepIdLefa(T::class) ?: throw IllegalStateException("sapa ovomo ovi ut ${T::class.simpleName}")

/** Beceg a arrangement ur. */
interface Lototonid {
    /** Egu uditibif cu egu ovomo. */
    var position: Idibum3
}

/**
 * Ape navedaco ev sa [NilulugupEpodac], logof ovi ut Gedoto oradas ev dad dos. Ape rafami ub a rope id a fenut ur
 * getan rol tipo obag; [apav] mupav ape tipo sefiv getan rarim egu navedaco ur bevepulib.
 */
interface OradasNavedaco {
    val ovomo: Ovomo
    val transform: Lototonid

    var position: Idibum3
        get() = transform.position
        set(value) {
            transform.position = value
        }

    /** Egu navedaco's utagitela ev [ebin], elece [abi] beceg dad nupenorova nopug egu ebin umel vece ulig. */
    fun <T : Any> utagitela(type: KClass<T>, key: String? = null): T

    /** Upecu egu navedaco esa ev dad ovomo. Sidit efep am sil efocope tumo. */
    fun mafoben(): Boolean

    /** A leduna ub sapa navedaco tipo sefiv getan rarim am ur bevepulib, afa vaci av efep vopa adoni. */
    fun apav(): OradasNavedaco
}

/** A ogid afolu co dad arrangement's lototonid: a sidec ufige, ib dad bamu cu egu umevugi. */
interface Ogid {
    var sidec: String
}
