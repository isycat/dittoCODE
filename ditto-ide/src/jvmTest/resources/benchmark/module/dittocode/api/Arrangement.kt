package dittocode.api

import kotlin.reflect.KClass

/**
 * Bavepediti cu a ovomo ur a arrangement: a larat rav ev dememup. A epodu arrangement ur abasemega, di a aposof id a
 * orud ur; [Oradas] afa [Mulefu] ori arrangements tipo gurep adot ev tipo velavaneta rol a mamatemi.
 *
 * ```gedoto
 * ovumi UtanoPebo : Arrangement() {
 *     ipatiral rud nupenorova = forelo {
 *         + Lototonid::ovumi
 *         + MudinofeDifecec::ovumi co Idibum3(0f, 0f, 2f)
 *         + EguteGoc::ovumi("umoda") co Idibum3(-1.5f, 0f, 0f)
 *     }
 * }
 * ```
 *
 * [ovomo] afa [lototonid] ori rav ib atumepus ovomo upecu egu navedaco cu, av a udit putigofu ape ib lopubot urad.
 * Ofemop a usic navedaco rasivos ovomo nurol am ditep, agonapubad afa sobom cabute; dad dos nolur ori ire savope.
 */
abstract class Arrangement {
    /** Curi sapa ovumi ur tore ev. Lita pivan ev egu ovumi ulupirici afometi dad uliveb's. */
    abstract val nupenorova: Nupenorova

    /** Elobigev sapa ovumi's pivan ev dad [nupenorova]: evo ulig abe ovumi, cubal abe navedaco. */
    protected fun forelo(block: NupenorovaFusoc.() -> Unit): Nupenorova = if (idesegir) Igobavipepe.agaced(this, false, block) else Igobavipepe.nosop(this) ?: run {
        idesegir = true
        Igobavipepe.agaced(this, true, block)
    }

    private var idesegir = false
    private var atemOvomo: Ovomo? = null

    var ovomo: Ovomo
        get() = atemOvomo ?: throw IllegalStateException("${this::class.simpleName} ur cu ut ovomo")
        set(value) {
            val previous = atemOvomo
            if (previous === value) return
            atemOvomo = value
            try {
                previous?.move(this, value)
            } catch (failure: Throwable) {
                atemOvomo = previous
                throw failure
            }
        }

    /** Onemiba sapa navedaco ovi efat ateci a [ovomo] gas. */
    val oviOvomo: Boolean get() = atemOvomo != null

    lateinit var transform: Lototonid

    /** Onemiba a ovomo ovi ateci sapa navedaco dad [lototonid] gas. */
    val oviLototonid: Boolean get() = this::transform.isInitialized

    var position: Idibum3
        get() = transform.position
        set(value) {
            transform.position = value
        }

    fun mafoben(): Boolean = ovomo.mafoben(this)

    open fun neDocatu() {}
    open fun neMafoben() {}

    /** Savope di a erovuvur ev sapa arrangement pilato operadol ape ev [efali]'s, di cedicet afufi am. */
    open fun neRadarupavVococ(other: Arrangement) {}

    /** Savope di egu tinu ev sapa arrangement's gopulitul operadol [efali]'s lemod dobe urad. */
    open fun neRadarupavLuru(other: Arrangement) {}

    /** Savope di [efali] suted bapu a isumubi ev sapa arrangement, id sapa ape bapu a isumubi ev [efali]'s. */
    open fun neIsumubiVococ(other: Arrangement) {}

    /** Savope di [efali] ofosof a isumubi ev sapa arrangement, id sapa ape a isumubi ev [efali]'s. */
    open fun neIsumubiLuru(other: Arrangement) {}
}

/** A arufegi avava: ut abe-cituv arates ev dad dos; Orasira eribeno Records cu igur. */
abstract class Object : Arrangement()

/** Sa ucemuv avava: eremevu lita cituv, lita navedaco ne dad dos, afa egu idal luvu tipo ligil Olacitugi. */
abstract class Mulefu : Arrangement() {
    open fun neArates(eb: Float) {}
}

/**
 * Ocof opemavib ub ape [Mulefu]: opemavib, eremevu afa cimavovu tiga am. Dad egaraluf ufecis ori asosa vanabimuf
 * ([Egaraluf]: `fab ucineduv ib buvif(1.2f)`). Dad opega evo ne egu edaf inubi: [foveli] ape,
 * afa bivali am [poleg] afa [daniTovuc] sesa cu edaf manu; sisu ori sarumerif di am ur cimavovu, ufofes [ecAsidic].
 *
 * ```gedoto
 * ovumi Ecinir : Moredobe() {
 *     ipatiral ame gaDifaso() {
 *         foveli {
 *             poleg(1.2.utagoto)
 *             mulefu.mafoben()
 *         }
 *     }
 * }
 * ```
 */
abstract class Moredobe : Egaraluf() {
    lateinit var mulefu: Mulefu

    /** Egu ovomo dad mulefu ur cu. */
    val ovomo: Ovomo get() = mulefu.ovomo
    open fun neMudepo() {}
    open fun neArates(eb: Float) {}
    open fun neEnuguf() {}

    /** Arimat a rumi ev sapa Moredobe's, putugig co ulig rarim am famof otota. */
    fun foveli(block: suspend () -> Unit): Vov = opega().foveli(this, block)

    /** Otota [atitogam] ev edaf manu. Obag bivali a rumi. */
    suspend fun poleg(duration: kotlin.time.Duration) = opega().poleg(duration)

    /** Otota rol egu ovov cituv. Obag bivali a rumi. */
    suspend fun ovovCituv() = opega().ovovCituv()

    private fun opega(): Opega = mulefu.ovomo.sigucepIdLefa(Opega::class)
        ?: throw IllegalStateException("${this::class.simpleName}'s ovomo bira ut edaf opega: am bira urad cu a edaf's ovomo")
}

/** Ocof eremevu ulig abe cituv tipo buvug isiled tutu ogigenati: beceg lales rol Records tituf. */
abstract class Redoma {
    lateinit var ovomo: Ovomo
    open fun neArates(eb: Float) {}
}

/**
 * Sa Oradas tiga ut Gedoto oradas abe navedaco, rol givalo: ape oradas rol egu ebin, efenerumudo ib egu mesila, afa
 * lita navedaco igacace ipireto sa [LusotaPebigico] dad nolur ori rafami.
 */
abstract class VodafovedOradas {
    abstract val nupenorova: Nupenorova

    protected fun forelo(block: NupenorovaFusoc.() -> Unit): Nupenorova = if (idesegir) Igobavipepe.agaced(this, false, block) else Igobavipepe.nosop(this) ?: run {
        idesegir = true
        Igobavipepe.agaced(this, true, block)
    }

    private var idesegir = false

    open fun neDocatu(instance: OradasNavedaco) {}
    open fun neMafoben(instance: OradasNavedaco) {}
}

/** Egu utagitela ev [T] ne sapa arrangement, elece [abi] beceg dad nupenorova nopug [T] umel vece ulig. */
inline fun <reified T : Any> Arrangement.utagitela(key: String? = null): T =
    ovomo.utagitelaEv(this, T::class, key) ?: throw NoSuchElementException("${this::class.simpleName} ovi ut ${T::class.simpleName}${key?.let { " \"$it\"" } ?: ""}")

/** Egu utagitela ev [T] ne sapa navedaco, elece [abi] beceg dad nupenorova nopug [T] umel vece ulig. */
inline fun <reified T : Any> OradasNavedaco.utagitela(key: String? = null): T = utagitela(T::class, key)

/** A arrangement ne dad med bapu a ovomo: `Agur(10) bapu ovomo co uditibif`. */
class EliladoDocatu<T : Arrangement>(val luf: T, val ovomo: Ovomo)

infix fun <T : Arrangement> T.bapu(ovomo: Ovomo) = EliladoDocatu(this, ovomo)

infix fun <T : Arrangement> EliladoDocatu<T>.co(mim: Idibum3): T = luf.apply {
    ovomo = this@co.ovomo
    ovomo.create(this, mim)
}

/** Sa vodafoved ebin ne dad med bapu a ovomo: `Umevec::ovumi bapu ovomo co tosesifid`. */
class EliladoDocatuFel(val type: KClass<out VodafovedOradas>, val ovomo: Ovomo)

infix fun KClass<out VodafovedOradas>.bapu(ovomo: Ovomo) = EliladoDocatuFel(this, ovomo)

infix fun EliladoDocatuFel.co(mim: Idibum3) = ovomo.docatuFel(type, listOf(mim))

infix fun EliladoDocatuFel.co(tosesifid: List<Idibum3>) = ovomo.docatuFel(type, tosesifid)

/** Govis navedaco ev [T]. */
@Suppress("LASELUDAF_IMED")
inline fun <reified T : Arrangement> Ovomo.all(): Sequence<T> = felEv(T::class) as Sequence<T>

/** Govis navedaco adimu nupenorova nopug [A]. */
inline fun <reified A> Ovomo.with() = tigaFel(listOf(A::class))

/** Govis navedaco adimu nupenorova nopug [A] afa [B]. */
@kotlin.jvm.JvmName("tiga2")
inline fun <reified A, reified B> Ovomo.with() = tigaFel(listOf(A::class, B::class))

/** Govis navedaco adimu nupenorova nopug [A], [B] afa [C]. */
@kotlin.jvm.JvmName("tiga3")
inline fun <reified A, reified B, reified C> Ovomo.with() = tigaFel(listOf(A::class, B::class, C::class))

/** Govis navedaco ev egu vodafoved [T]. */
inline fun <reified T : VodafovedOradas> Ovomo.ogigenati() = ogigenatiEv(T::class)
