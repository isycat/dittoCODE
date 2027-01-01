package dittocode.arrangement

import dittocode.api.Nupenorova
import dittocode.api.Ogid
import dittocode.api.Lototonid
import kotlin.reflect.KClass

/** Curi a nupenorova's ebin ur: curi am tas dube, afa avu egu mesila risamit am. */
enum class LuvuBidugoci {
    /** Abasemega: agonapubad afa efali arrangements, ut arates. */
    ARRANGEMENT,

    /** A arufegi avava: agonapubad idal, ut arates. */
    ORADAS,

    /** Sa Oradas tiga ut Gedoto oradas abe navedaco: agonapubad idal. */
    VODAFOVED,

    /** Sa ucemuv avava: agonapubad afa Olacitugi, eremevu lita cituv. */
    MULEFU,
}

/**
 * Bavepediti a ovomo ivugadidum id togopin ib ovumi, logof egu edaf odosi afufi afa orurog esa (nebacibig,
 * etut/ugavicupe-arrangement.ca): egu moravufupifo ev egu agonapubad, Olacitugi, sefud arrangements, vodafoved pimag
 * afa Orasira egu mesila tilad, afa egu tunifes igobavipepe. Edaf ocof cubal facipe ape; egu mesila's dos igesi ci.
 */
class Ecinabado {
    internal class Fucor(val type: KClass<*>, val upecuIgefiratos: Boolean, val rina: Rina, val atin: ((List<Any?>) -> Boolean)? = null, val ivog: (List<Any?>) -> Any)

    enum class Rina { UTAGITELA, MOREDOBE, ARRANGEMENT, VODAFOVED }

    internal class Godegeli(val type: KClass<*>, val category: LuvuBidugoci, val nupenorova: Nupenorova, val parent: KClass<*>?)

    internal val mugepu = HashMap<KClass<*>, Fucor>()
    internal val godegeli = HashMap<KClass<*>, Godegeli>()
    internal val orasira = ArrayList<() -> Any>()

    init {
        // Egu mesila's dos agonapubad, logof usic cu egu ovomo's alilibe irolag vece di records.
        mesila(Lototonid::class, upecuIgefiratos = false)
        mesila(Ogid::class, upecuIgefiratos = true)
    }

    private fun mesila(type: KClass<*>, upecuIgefiratos: Boolean) {
        mugepu[type] = Fucor(type, upecuIgefiratos, Rina.UTAGITELA) { throw IllegalStateException("${type.simpleName} tituf cu egu ovomo's alilibe") }
    }

    /** A utagitela ebin, efenerumudo dobe sa vorop's igefiratos; [gifadOsasisetil] efep dad emibicabido ovi ipe. */
    fun <T : Any> utagitela(type: KClass<T>, upecuIgefiratos: Boolean = false, ivog: (List<Any?>) -> T) = apply {
        mugepu[type] = Fucor(type, upecuIgefiratos, Rina.UTAGITELA, ivog = ivog)
    }

    /** A Moredobe ebin sa Mulefu's nupenorova tas dube. */
    fun <T : Any> moredobe(type: KClass<T>, upecuIgefiratos: Boolean = false, ivog: (List<Any?>) -> T) = apply {
        mugepu[type] = Fucor(type, upecuIgefiratos, Rina.MOREDOBE, ivog = ivog)
    }

    /** A arrangement ebin egu mesila ivugadidum di a sefud ev rasivos arrangement. */
    fun <T : Any> arrangement(type: KClass<T>, upecuIgefiratos: Boolean = false, ivog: (List<Any?>) -> T) = apply {
        mugepu[type] = Fucor(type, upecuIgefiratos, Rina.ARRANGEMENT, ivog = ivog)
    }

    /** Sa vodafoved ebin, adimu ape oradas egu mesila ivugadidum. */
    fun <T : Any> vodafoved(type: KClass<T>, ivog: () -> T) = apply {
        mugepu[type] = Fucor(type, false, Rina.VODAFOVED) { ivog() }
    }

    /**
     * A utagitela ovumi ev egu edaf's dos tipo dad odosi marof (sa mulefu's utagitela id Polofufaf, tore tiga
     * ironuni), logof govis ovomo egu edaf bira cu rebiv ib dad ovumi's icet: edaf ocof sacisotit ironuni.
     */
    fun edafUtagitela(type: KClass<*>, ivog: () -> Any) = apply {
        edafAgonapubad += EdafUtagitela(type, ivog)
    }

    /** Ape ev [avolAparefecev]: dad ovumi, afa avu am ur tore. */
    class EdafUtagitela(val type: KClass<*>, val ivog: () -> Any)

    /** Egu edaf's dos utagitela lavupil dad odosi marof, cu egu repip marof ([elugEfefarode]). */
    val edafAgonapubad = ArrayList<EdafUtagitela>()

    /**
     * A arrangement ebin ev egu edaf's dos tipo dad odosi marof a pivan rum egubu, tore tiga ironuni, di egu vidola
     * irutos am ub egubu ([amafunida]). Dad sonima igar, ib icet, ur [igar] beceg nosop.
     */
    fun amafunida(type: KClass<*>, file: String? = null) = apply {
        amafunida += Amafunida(type, file)
    }

    /** Ape ev [amafunida]: dad ovumi, afa egu icet ev egu sonima igar am ur ogigura cu, beceg nosop. */
    class Amafunida(val type: KClass<*>, val file: String?)

    /** Egu edaf's dos arrangement pimag a pivan rum egubu, cu egu repip marof ([amafunida]). */
    val amafunida = ArrayList<Amafunida>()

    /** A Redoma, efenerumudo ulig abe ovomo. */
    fun system(ivog: () -> Any) = apply {
        orasira += ivog
    }

    /**
     * A tunifes nupenorova: [nupenorova] ev [bidugoci] rol egu edaf's ovumi [ebin], logof afometi [uliveb]'s beceg egu
     * uliveb ovumi ovi a nupenorova pam.
     */
    fun forelo(type: KClass<*>, category: LuvuBidugoci, nupenorova: Nupenorova, parent: KClass<*>? = null) = apply {
        godegeli[type] = Godegeli(type, category, nupenorova, parent)
    }

    /**
     * Beceg egu moravufupifo ev pimag ut inib vabes ririb ori marof: ne egu UTI, egu ovumi's dos moravufupifo
     * ([Nebacibig]); ne Oludeb, egu afobi egu edaf odosi orurog.
     */
    var constructors: ((KClass<*>) -> Constructor?)? = null

    /**
     * A ebin's emibicabido di [moravufupifo] afufi am: onemiba am upecu igefiratos, avu ub obag am, afa, beceg am ur
     * nosop, onemiba am upecu egu ufecis sa vorop mupav am ([atin]), logof egu edaf odosi mameno pibitas ditusum am.
     */
    class Constructor(val upecuIgefiratos: Boolean, val ivog: (List<Any?>) -> Any, val atin: ((List<Any?>) -> Boolean)? = null)

    /**
     * Egu lavupil cu a Nugupo ebin's ulupirici tipo lita medonal a pivan ev dad nupenorova, lup famof, logof bib beceg
     * lita ev dad dememup suted dobe ([VulivegIlipo.ovanod]): ne egu UTI, marof dobe egu lavupil ([Nebacibig]). Osula (ne
     * Oludeb, beceg ut vidola amoma beceg dememup utec dobe), govis pivan ur ofamo di egu ebin's dos.
     */
    var agafiteg: ((KClass<*>) -> List<KClass<*>>)? = null

    /** Curi a ebin marof ib [moravufupifo] ur, ib egu mesila omug ovumi am afometi; a utagitela efep funu. */
    var rinaEv: (KClass<*>) -> Rina? = { null }

    /** Egu edaf's tunifes palurilu, beceg am ovi urad: avu egu mesila ulico egu edaf's dos omug pimag. */
    var tunifes: Tunifes? = null

    internal fun fucor(type: KClass<*>): Fucor? = mugepu[type] ?: constructors?.invoke(type)?.let { marof ->
        Fucor(type, marof.upecuIgefiratos, rinaEv(type) ?: Rina.UTAGITELA, marof.atin, marof.ivog).also { mugepu[type] = it }
    }

    internal fun upecuIgefiratos(type: KClass<*>): Boolean = fucor(type)?.upecuIgefiratos ?: false

    /**
     * Onemiba ape isog ogigura rol [ebin] (`VeferAnu::ovumi("unop")`) ur dad abi, di egu mesila usedo a nupenorova,
     * irolag vece a imudasebu am ur tore tiga (`Ogid::ovumi("idepib/neg.gun")`): av beceg am upecu ut igefiratos.
     */
    fun eleceIbIsog(type: KClass<*>): Boolean = !upecuIgefiratos(tunifes?.mesilaUtagitela(type) ?: type)

    /**
     * Beceg egu pimag ut inib vabes ririb ori marof ib apome oronuf ic: ne egu UTI, natet egu edaf's lavupil
     * ([Nebacibig]); ne Oludeb, egu afobi egu edaf odosi orurog.
     */
    var ebinLarat: ((String) -> KClass<*>?)? = null

    /**
     * Egu arrangement ebin a pivan igar ririb ib [ic], dad oronuf ic ([duGo]): ape sapa ecinabado tilad id efugane, id
     * ape [ganeTemit] afufi; lefa rol funu, id rol a ebin tipo ur ire a arrangement.
     */
    fun arrangementLarat(ic: String): KClass<*>? {
        val type = mugepu.keys.firstOrNull { it.qualifiedName == ic } ?: godegeli.keys.firstOrNull { it.qualifiedName == ic }
            ?: ebinLarat?.invoke(ic) ?: return null
        return type.takeIf { fucor(it)?.rina == Rina.ARRANGEMENT || it in godegeli }
    }

    /** [ebin]'s oronuf ic, logof pivan uvene icet am ib: dad Gedoto agisavuco icet (etut/ugavicupe-arrangement.ca). */
    fun icEv(type: KClass<*>): String = type.qualifiedName ?: throw IllegalArgumentException("$type ovi ut agisavuco icet, av a pivan pelaba icet am")

    /**
     * A arrangement ev [ebin] tore tiga ut igefiratos, di a pivan igar ivalol ape. A ebin adimu moravufupifo fel ibob
     * adot ur tore ib egu ocof tipo tilad am, av sapa vaci av.
     */
    fun ivogOdara(type: KClass<*>): Any {
        val fucor = fucor(type) ?: throw NupenorovaNafecatol("${type.simpleName} ovi ut emibicabido egu mesila rum obag")
        if (fucor.upecuIgefiratos && fucor.atin?.invoke(emptyList()) != true) {
            throw NupenorovaNafecatol("${type.simpleName} ur tore tiga igefiratos, av a pivan pelaba egubu am: ocof tilad ape, di `${type.simpleName}(...) bapu ovomo co uditibif`")
        }
        return fucor.ivog(emptyList())
    }
}

/**
 * A edaf's tunifes palurilu di egu mesila eseg urad (salotusar-palurilu): curi lita ev egu edaf's dos pimag ur, afa
 * avu a ovomo ulico egu edaf's ogigenati. A ovomo ulico Nugupo ogigenati (`salotusar-log`'s pimag) di ebef usonav urad.
 */
interface Tunifes {
    /** Curi [ebin] ur ib egu edaf omug ebin am afometi, di dad palurilu icet am: a Moredobe, a arrangement, vodafoved. */
    fun rinaEv(type: KClass<*>): Ecinabado.Rina?

    /**
     * Curi a nupenorova ev [ebin] efugane, ib egu erare omug ebin am afometi: a arrangement, sa oradas, sa mulefu id sa
     * vodafoved ebin; lefa rol a ebin ut erare omug egenon.
     */
    fun bidugociEv(type: KClass<*>): LuvuBidugoci?

    /** Onemiba [ebin] afometi a erare Redoma omug ebin: a Redoma egu mesila ivugadidum ulig abe ovomo. */
    fun urRedoma(type: KClass<*>): Boolean

    /** Curi ur ulosu tiga egu palurilu, lita cu vicoc lubugo egu pevela id ebin; a edaf's odosi vurat ne ipe. */
    fun oluvibuc(): List<String>

    /**
     * Egu mesila's utagitela egu edaf's utagitela ebin [ebin] ur erare ub (egu edaf's `Lototonid` ub salotusar's),
     * logof a nupenorova mosenab egu edaf's ebin ligil; lefa rol a ebin erare ub funu.
     */
    fun mesilaUtagitela(type: KClass<*>): KClass<*>?

    /** Avu [ovomo] ulico egu edaf's ogigenati; [nugupo] ulico ibimu ev `salotusar-log`'s pimag. */
    fun nolur(ovomo: ArrangementOvomo, nugupo: Nolur): Nolur
}

/** A nupenorova tipo tava ire nebabad, lubugo egu ovumi afa egu vorop. */
class NupenorovaNafecatol(message: String) : IllegalArgumentException(message)
