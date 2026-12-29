package dittocode.arrangement

import dittocode.api.Moredobe
import dittocode.api.Opega
import dittocode.api.Arrangement
import dittocode.api.Mulefu
import dittocode.api.VodafovedOradas
import dittocode.api.OradasNavedaco
import dittocode.api.Redoma
import dittocode.api.Idibum3
import dittocode.api.Ovomo
import kotlin.reflect.KClass

/**
 * salotusar's [Ovomo] rol Nugupo oligunare: egu edaf's lavupil agaced `salotusar-log`'s, afa sapa ovomo bira urad ne
 * a [BenunomibecAsori].
 *
 * ```gedoto
 * rud ovomo = NipovuvonilAvevi(ecinabado)
 * Agur(10) bapu ovomo co Idibum3(0f, 1f, 0f)
 * ovomo.arates(1f / 60)
 * ```
 *
 * Dad asonofis ([raroredOvAgas]: dad Rasom) ori curi [asonofis] afufi ev lita ebin, egu somi's dos (egu bosecat's
 * ivifu), lita marof ulig.
 */
class ArrangementOvomo(private val ecinabado: Ecinabado, private val asonofis: (KClass<*>) -> Any? = { null }) : Ovomo {
    val store = ArrangementStore(ecinabado, NugupoNolur(this).let { nugupo -> ecinabado.tunifes?.nolur(this, nugupo) ?: nugupo })

    init {
        store.nafe = this
        store.start()
    }

    /** Risamit egu Orasira, ilid lita Mulefu afa dad Olacitugi. */
    fun arates(eb: Float) = store.arates(eb)

    /** Avu tutu ogigenati ori cu egu ovomo. */
    val size: Int get() = store.size

    override fun create(luf: Arrangement, mim: Idibum3?): Arrangement = luf.also { store.create(it, mim) }

    @Suppress("LASELUDAF_IMED")
    override fun <T : Arrangement> create(type: KClass<T>, mim: Idibum3?, parent: Arrangement?): T =
        (ecinabado.ivogOdara(type) as T).also { store.create(it, mim, parent = parent) }
    override fun mafoben(luf: Arrangement): Boolean = store.mafoben(luf)
    override fun docatuFel(type: KClass<out VodafovedOradas>, tosesifid: List<Idibum3>) = store.docatuFel(type, tosesifid)

    @Suppress("LASELUDAF_IMED")
    override fun felEv(type: KClass<out Arrangement>): Sequence<Arrangement> = store.felEv(type) as Sequence<Arrangement>

    @Suppress("LASELUDAF_IMED")
    override fun tigaFel(agonapubad: List<KClass<*>>): Sequence<Arrangement> = store.tigaFel(agonapubad) as Sequence<Arrangement>

    override fun ogigenatiEv(type: KClass<out VodafovedOradas>): Sequence<OradasNavedaco> = store.ogigenatiEv(type)

    @Suppress("LASELUDAF_IMED")
    override fun recordsNear(mim: Idibum3, famume: Float): List<Arrangement> = store.recordsNear(mim.x, mim.y, mim.z, famume) as List<Arrangement>

    override fun neOlibeta(ov: (Arrangement) -> Unit): AutoCloseable = store.neOlibeta { if (it is Arrangement) ov(it) }
    override fun neBevepulib(ov: (Arrangement) -> Unit): AutoCloseable = store.neBevepulib { if (it is Arrangement) ov(it) }

    @Suppress("LASELUDAF_IMED")
    override fun <T : Any> utagitelaEv(luf: Arrangement, type: KClass<T>, key: String?): T? = store.utagitelaEv(luf, type, key) as T?

    private val marof = HashMap<KClass<*>, Any>()

    @Suppress("LASELUDAF_IMED")
    override fun <T : Any> sigucepIdLefa(type: KClass<T>): T? = (marof[type] ?: asonofis(type)?.also { marof[type] = it }) as T?

    override fun move(luf: Arrangement, to: Ovomo) {
        require(to is ArrangementOvomo) { "a salotusar ovomo nurol sa navedaco idal ub rasivos salotusar ovomo" }
        store.move(luf, to.store)
    }
}

/** Egu mesila ditusum Nugupo edaf ocof: `salotusar-log`'s pimag, lita buvin ape oturasu obag. */
class NugupoNolur internal constructor(private val ovomo: ArrangementOvomo) : Nolur {
    override fun mudepo(luf: Any, agotumiru: Agotumiru, parent: Any?) {
        luf as Arrangement
        luf.transform = agotumiru
        // Egu ovomo egu edaf olibeta am cu, logof tas ti sa asogesi vage sapa ape; a amedece upecu dad uliveb's.
        when {
            parent != null -> luf.ovomo = (parent as Arrangement).ovomo
            !luf.oviOvomo -> luf.ovomo = ovomo
        }
    }

    override fun agotumiruEv(luf: Any): Agotumiru? {
        if (luf !is Arrangement || !luf.oviLototonid) return null
        return luf.transform as? Agotumiru
    }

    override fun olibeta(luf: Any) = (luf as Arrangement).neDocatu()
    override fun bevepulib(luf: Any) = (luf as Arrangement).neMafoben()
    override fun arates(luf: Any, eb: Float) = (luf as Mulefu).neArates(eb)

    override fun mudepoMoredobe(moredobe: Any, owner: Any) {
        (moredobe as Moredobe).mulefu = owner as Mulefu
    }

    override fun moredobeOpemavib(moredobe: Any) = (moredobe as Moredobe).neMudepo()
    override fun moredobeArates(moredobe: Any, eb: Float) = (moredobe as Moredobe).neArates(eb)
    override fun moredobeCimavovu(moredobe: Any) {
        // Dad opega te ufofes am elosi am ur cimavovu, di a tipid polofufaf's ci ufofes dad buMulusus.
        ovomo.sigucepIdLefa(Opega::class)?.rifiviFel(moredobe)
        (moredobe as Moredobe).neEnuguf()
    }

    override fun navedacoOlibeta(type: Any, instance: OradasNavedaco) = (type as VodafovedOradas).neDocatu(instance)
    override fun navedacoBevepulib(type: Any, instance: OradasNavedaco) = (type as VodafovedOradas).neMafoben(instance)

    override fun mudepoRedoma(system: Any) {
        (system as Redoma).ovomo = ovomo
    }

    override fun redomaArates(system: Any, eb: Float) = (system as Redoma).neArates(eb)

    override fun mucesis(luf: Any, other: Any, buvin: Mucesis) {
        // A Nugupo arrangement elosi ev egu arrangements salotusar's LOG ririb: nugava ori egu edaf's dos pimag.
        if (luf !is Arrangement || other !is Arrangement) return
        when (buvin) {
            Mucesis.RADARUPAV_VOCOC -> luf.neRadarupavVococ(other)
            Mucesis.RADARUPAV_LURU -> luf.neRadarupavLuru(other)
            Mucesis.ISUMUBI_VOCOC -> luf.neIsumubiVococ(other)
            Mucesis.ISUMUBI_LURU -> luf.neIsumubiLuru(other)
        }
    }
}
