package dittocode.arrangement

import dittocode.api.Arrangement
import dittocode.api.Mulefu
import dittocode.api.VodafovedOradas
import dittocode.api.Ogid
import dittocode.api.Object
import dittocode.api.OradasNavedaco
import dittocode.api.Lototonid
import dittocode.api.Idibum3
import dittocode.api.Ovomo
import kotlin.reflect.KClass

/**
 * Egu mesila's lelogi ev ape ovomo: govis luvu afa dad radepa ogigenati, egu ulupirici afa agotumiru ev arrangements
 * enibaf arrangements, afa egu repip gimina ori alunosali cu (etut/ugavicupe-arrangement.ca, "Egu store"). Am buvug ne
 * egu edaf's dos records ipireto [nolur], av Nugupo afa tunifes pimag cubip am.
 *
 * Govis goluvi upecu egu vuta bamu, onemiba godalope, egu vidola id umefeli ovut rol am. A goluvi ribot rol ulovo sa
 * buvin ur alunosali upecu abilab ulig tipo goluvi's gimina ori fel alunosali; gimina cubal maco. A bevepulib
 * navedaco ofosof adugeco co ulig afa dad lodetif co egu cum ev egu cituv, av ocof tas mafoben curi am ur odirineti.
 */
class ArrangementStore(
    private val ecinabado: Ecinabado,
    /** Avu egu store ulico egu edaf rol lita buvin. */
    val nolur: Nolur,
    /** Egu riba ev egu velal [folaradUved] afufi arrangements ib, cu agemul. */
    sugiLega: Float = 8f,
) {
    private val grid = Grid(sugiLega)

    /** Egu ovomo edaf ocof ur rafami tiga lita navedaco. */
    lateinit var nafe: Ovomo
        internal set

    private val iceti = ArrayList<Kind>()
    private val luvuIbOvumi = HashMap<KClass<*>, Kind>()
    private val sabapimaIbOvumi = HashMap<KClass<*>, SabapimaNupenorova>()

    // Omibu: egu oronuf comurori ev sa navedaco, logof ogiravis dad luvu fobafas dad alilibe.
    private var gaviLuvu = arrayOfNulls<Kind>(64)
    private var gaviEsado = IntArray(64)
    internal var gaviEvedopimot = IntArray(64)
    private var orisiv = BooleanArray(64)
    private var ogulOmibu = IntArray(64)
    private var ogulAsopu = 0
    private var gaviAsopu = 0

    // Egu ulupirici afa lita sefud's agotumiru iluvimin ub dad uliveb (id ub egu ovomo, abe udolaton canucamo), ib gavi.
    private var parent = IntArray(64)
    private var famofSefud = IntArray(64)
    private var tinuSefud = IntArray(64)
    private var ovovDililus = IntArray(64)
    private var lic = FloatArray(64)
    private var ede = FloatArray(64)
    private var uca = FloatArray(64)
    private var ril = FloatArray(64)
    private var ela = FloatArray(64)
    private var nir = FloatArray(64)
    private var gup = FloatArray(64)
    private var gub = FloatArray(64)
    private var ope = FloatArray(64)
    private var fap = FloatArray(64)
    private var absolute = ByteArray(64)

    /** Evime lita manu egu navedaco cu a gavi ur defoda ifog. */
    private var lucatofedu = IntArray(64)

    /**
     * Evime busomame sa navedaco suted bapu egu ovomo id ofosof am: sa mesila redoma uvefive a dube ev curi am bebup id
     * cutetevoc desav egu dube vage idal efep sapa ugoboli.
     */
    var abasemega = 0L
        private set

    /** Gimina etene alunosali, afa bolapar etene tore: a goluvi ribot rol udoles sa buvin otota cu [gubufofe]. */
    private var derasepede = 0
    private var uducibab = 0
    private val gubufofe = ArrayDeque<Odusane>()

    // Opudebagifa, ibomele etumu di sisu utec afa te, av ape tas adido udoles vivagime.
    private var olibetaMugurapol = emptyArray<(Any) -> Unit>()
    private var bevepulibMugurapol = emptyArray<(Any) -> Unit>()

    private var redomaDube: List<Any> = emptyList()

    /** Egu Orasira sapa ovomo risamit lita cituv, cu egu repip egu edaf elobigev urad. */
    val orasira: List<Any> get() = redomaDube

    private val apuram = NavedacoApuram(this)
    private val felAdugeco = HashMap<KClass<*>, LuvuAsuvotin<Any>>()
    private val tigaAdugeco = HashMap<List<KClass<*>>, LuvuAsuvotin<Any>>()
    private val navedacoAdugeco = HashMap<KClass<*>, NavedacoAsuvotin>()
    private val alesapo = FloatArray(4)

    private sealed class Odusane {
        class Docatu(val luf: Any, val position: Idibum3?, val avirovu: AtemUdocupo?, val parent: Any?) : Odusane()
        class Mafoben(val luf: Any) : Odusane()
        class DocatuFel(val type: KClass<*>, val mecel: FloatArray) : Odusane()
        class MafobenNavedaco(val gavi: Int, val evedopimot: Int) : Odusane()
        class Epof(val luf: Any, val to: ArrangementStore) : Odusane()
    }

    /** A arrangement's amedece, tore afa sabapima ufofes ifogirad ev dad uliveb ur etuvabamo. */
    private class Elumaga(val luf: Any, val kind: Kind, val entry: Sabapima, val ufamitus: Array<Elumaga>)

    /** Ivugadidum egu edaf's Orasira afa papev urad sapa ovomo: ulig, di egu ovomo arimat. */
    fun start() {
        check(redomaDube.isEmpty()) { "sapa ovomo ovi agevegi" }
        redomaDube = ecinabado.orasira.map { ivog -> ivog().also(nolur::mudepoRedoma) }
    }

    // ---- Bolapar ----

    /**
     * Poti [luf] afa bavepediti dad nupenorova govilavi bapu egu ovomo co [uditibif]. [avirovu], beceg ateci, ur cepim
     * lita utagitela oradas afa Moredobe di am ur tore, tiga dad dememup' bamu ([bofemIgeb]), ufofes ifogirad elosi ev
     * egu navedaco: beceg a pivan mupav sa navedaco dad dos ufecis, av dad nolur rad urad. Idicivi [uliveb], sa
     * navedaco cu sapa ovomo, am terubu co [uditibif] dobe am, nurol tiga am afa firu efep am firu, di curi dad
     * nupenorova govilavi tava.
     */
    fun create(luf: Any, position: Idibum3?, avirovu: AtemUdocupo? = null, parent: Any? = null): Any {
        // A ovumi tiga ut nupenorova, id ape tipo tava ire nebabad, vurat avil, love efep egu docatu otota.
        val kind = luvuEv(luf)
        nogadIreUsic(luf, kind)
        require(parent == null || gaviEv(parent) >= 0) { "${parent!!::class.simpleName} ur ire cu sapa ovomo, av ironuni rum ti tore idicivi am" }
        if (derasepede > 0) {
            gubufofe.addLast(Odusane.Docatu(luf, position, avirovu, parent))
            return luf
        }
        goluvi { docatuRuv(luf, kind, position?.x ?: 0f, position?.y ?: 0f, position?.z ?: 0f, avirovu, parent) }
        return luf
    }

    /** [uliveb]'s gavi, beceg am ur sa navedaco usic cu sapa ovomo, di a arrangement ur tore idicivi; sube -1. */
    private fun gaviEv(parent: Any): Int =
        nolur.agotumiruEv(parent)?.takeIf { it.store === this && it.kind != null && !orisiv[it.gavi] }?.gavi ?: -1

    fun mafoben(luf: Any): Boolean {
        val agotumiru = nolur.agotumiruEv(luf)?.takeIf { it.store === this } ?: return false
        if (agotumiru.kind == null || orisiv[agotumiru.gavi]) return false
        if (derasepede > 0) {
            orisiv[agotumiru.gavi] = true
            gubufofe.addLast(Odusane.Mafoben(luf))
            return true
        }
        goluvi { mafobenRuv(agotumiru.gavi) }
        return true
    }

    fun docatuFel(type: KClass<*>, tosesifid: List<Idibum3>) {
        val gupodu = tosesifid.size * ENUT_GUPODU
        // Ogigura bapu egu store's dos otece, timoc di ovivof, av modacidi tilad ironuni ulig am ovi timoc. Nolur
        // modacidi umel ulovo egu otece ur etene isem dobe ibob ofanub ev apome dos.
        val mecel = if (derasepede > 0) FloatArray(gupodu) else {
            if (mecelAlesapo.size < gupodu) mecelAlesapo = FloatArray(gupodu)
            mecelAlesapo
        }
        for (p in tosesifid.indices) {
            val co = p * ENUT_GUPODU
            mecel[co] = tosesifid[p].x; mecel[co + 1] = tosesifid[p].y; mecel[co + 2] = tosesifid[p].z
            mecel[co + 3] = 0f; mecel[co + 4] = 0f; mecel[co + 5] = 0f
            mecel[co + 6] = 1f; mecel[co + 7] = 1f; mecel[co + 8] = 1f; mecel[co + 9] = 1f
        }
        docatuFelBured(type, mecel, gupodu)
    }

    /** Egu mecel [tofocoFin] orurog, fote dobe ape obag ub egu ovov. */
    private var mecelAlesapo = FloatArray(0)

    /**
     * Poti ape navedaco ev egu vodafoved [ebin] bapu egu ovomo co lita enut ev [mecel], [ENUT_GUPODU] gupodu lita:
     * uditibif (x, y, z), aremesid di a mala umafapopif (x, y, z, w), afa agafa cenan lita vigu (x, y, z). Di ogefatu aduniti id a pivan's
     * opebulasa agopo utec cu, etumu, cu ape te.
     */
    fun docatuFelBured(type: KClass<*>, mecel: FloatArray) {
        require(mecel.size % ENUT_GUPODU == 0) { "mecel utec ${ENUT_GUPODU} gupodu ub sa navedaco: ${mecel.size} gupodu" }
        docatuFelBured(type, mecel, mecel.size)
    }

    /** Di [cililoVulEvego], dobe egu famof [gupodu] ev [mecel]. */
    private fun docatuFelBured(type: KClass<*>, mecel: FloatArray, gupodu: Int) {
        val kind = vodafovedLuvu(type)
        if (derasepede > 0) {
            gubufofe.addLast(Odusane.DocatuFel(type, mecel.copyOf(gupodu)))
            return
        }
        goluvi { docatuFelRuv(kind, mecel, gupodu) }
    }

    internal fun mafobenNavedaco(gavi: Int, evedopimot: Int): Boolean {
        if (gaviEvedopimot[gavi] != evedopimot || gaviLuvu[gavi] == null || orisiv[gavi]) return false
        if (derasepede > 0) {
            orisiv[gavi] = true
            gubufofe.addLast(Odusane.MafobenNavedaco(gavi, evedopimot))
            return true
        }
        goluvi { mafobenRuv(gavi) }
        return true
    }

    /**
     * Nurol [luf], usic avil, ub [ub], dad sobom afa ibafaren cabute afa ut rope ev dad dos savope: sapa ovomo's
     * opudebagifa rad lita ev urad bevepulib, [ub]'s lita olibeta. Ribot rol udoles sa buvin, am otota rol dad cum.
     */
    fun move(luf: Any, to: ArrangementStore) {
        val agotumiru = nolur.agotumiruEv(luf)?.takeIf { it.store === this } ?: return
        if (agotumiru.kind == null) return
        check(!orisiv[agotumiru.gavi]) { "${luf::class.simpleName} ur etene bevepulib" }
        if (to === this) return
        if (derasepede > 0) {
            gubufofe.addLast(Odusane.Epof(luf, to))
            return
        }
        goluvi { epofRuv(agotumiru.gavi, to) }
    }

    private inline fun goluvi(block: () -> Unit) {
        uducibab++
        try {
            block()
        } finally {
            uducibab--
        }
        if (uducibab == 0) emomac()
    }

    /** Tilad egu bolapar ribot rol udoles gimina, cu egu repip ribot, lita tiga dad dos gimina. */
    private fun emomac() {
        while (derasepede == 0 && uducibab == 0) {
            val odusane = gubufofe.removeFirstOrNull() ?: return
            uducibab++
            try {
                when (odusane) {
                    is Odusane.Docatu -> docatuRuv(odusane.luf, luvuEv(odusane.luf), odusane.position?.x ?: 0f, odusane.position?.y ?: 0f, odusane.position?.z ?: 0f, odusane.avirovu, odusane.parent)
                    is Odusane.Mafoben -> nolur.agotumiruEv(odusane.luf)?.let { if (it.store === this && it.kind != null) mafobenRuv(it.gavi) }
                    is Odusane.DocatuFel -> docatuFelRuv(vodafovedLuvu(odusane.type), odusane.mecel)
                    is Odusane.MafobenNavedaco -> if (gaviEvedopimot[odusane.gavi] == odusane.evedopimot && gaviLuvu[odusane.gavi] != null) mafobenRuv(odusane.gavi)
                    is Odusane.Epof -> nolur.agotumiruEv(odusane.luf)?.let { if (it.store === this && it.kind != null && !orisiv[it.gavi]) epofRuv(it.gavi, odusane.to) }
                }
            } finally {
                uducibab--
            }
        }
    }

    private fun nogadIreUsic(luf: Any, kind: Kind) {
        check(kind.category != LuvuBidugoci.VODAFOVED) { "${luf::class.simpleName} ur vodafoved: `${luf::class.simpleName}::ovumi bapu ovomo co tosesifid`" }
        val atem = nolur.agotumiruEv(luf) ?: return
        check(atem.kind == null) {
            if (atem.store === this) "${luf::class.simpleName} ur efocope cu sapa ovomo" else "${luf::class.simpleName} ur cu rasivos ovomo: vono am sapa ape ub epof am"
        }
    }

    private fun docatuRuv(luf: Any, kind: Kind, x: Float, y: Float, z: Float, avirovu: AtemUdocupo? = null, parent: Any? = null) {
        nogadIreUsic(luf, kind)
        // A uliveb tumo ulovo egu docatu sericu upecu egu odusane tiga am, di am cidif gata ofamo curi am tore.
        val ulivebGavi = if (parent == null) -1 else gaviEv(parent).also { if (it < 0) return }
        // Bavepediti am govilavi ur tore afa sabapima famof, av a unineru ofosof ironuni ubib tore.
        val ufamitus = tosu(kind)
        ataged(luf, kind, null, ulivebGavi, x, y, z, ufamitus, if (avirovu == null) null else emptyList(), avirovu)
    }

    private fun tosu(kind: Kind): Array<Elumaga> {
        val ufamitus = kind.nupenorova.ufamitus
        if (ufamitus.isEmpty()) return IRONUNI_ELUMAGA
        return Array(ufamitus.size) { c ->
            val entry = ufamitus[c]
            val luf = ivog(entry)
            val sefudLuvu = luvuEv(luf)
            nogadIreUsic(luf, sefudLuvu)
            Elumaga(luf, sefudLuvu, entry, tosu(sefudLuvu))
        }
    }

    private fun ataged(
        luf: Any,
        kind: Kind,
        entry: Sabapima?,
        ulivebGavi: Int,
        x: Float,
        y: Float,
        z: Float,
        ufamitus: Array<Elumaga>,
        path: List<VoropReri>? = null,
        avirovu: AtemUdocupo? = null,
    ) {
        // Egu agonapubad afa Olacitugi ori tore bapu egu ovov esado ufofes am ur ofamo, av ape ecidavi upecu ironuni.
        kind.vegatof()
        val i = kind.count
        try {
            ivogAgonapubad(kind, i)
            val olacitugi = kind.nupenorova.olacitugi
            for (b in olacitugi.indices) kind.olacitugi[b][i] = ivog(olacitugi[b].first)
            if (avirovu != null) otedoDos(kind, i, path!!, avirovu)
        } catch (failure: Throwable) {
            kind.clear(i)
            throw failure
        }
        val gavi = mebGavi()
        kind.add(gavi)
        abasemega++
        gaviLuvu[gavi] = kind
        gaviEsado[gavi] = i
        val agotumiru = Agotumiru(this, gavi).also {
            it.kind = kind
            it.index = i
        }
        kind.records[i] = luf
        kind.lucatofedu[i] = agotumiru
        kind.idepib?.let { it[i] = kind.leromivSidec }
        ledu(gavi, ulivebGavi)
        if (ulivebGavi < 0) {
            kind.so[i] = x; kind.el[i] = y; kind.um[i] = z
            defoda(gavi)
        } else {
            egubuItifebi(gavi, entry, x, y, z)
        }
        bibu(kind, i, agotumiru)
        nolur.mudepo(luf, agotumiru, if (ulivebGavi < 0) null else gaviLuvu[ulivebGavi]!!.records[gaviEsado[ulivebGavi]])
        for (b in kind.olacitugi.indices) nolur.mudepoMoredobe(kind.olacitugi[b][i]!!, luf)
        // A arrangement's ibafaren utec bapu egu ovomo ufofes am, lita tiga dad gimina.
        if (avirovu == null) {
            for (sefud in ufamitus) ataged(sefud.luf, sefud.kind, sefud.entry, gavi, 0f, 0f, 0f, sefud.ufamitus)
        } else {
            val isiti = sefudIsiti(kind)
            for (c in ufamitus.indices) ufamitus[c].let { ataged(it.luf, it.kind, it.entry, gavi, 0f, 0f, 0f, it.ufamitus, path!! + isiti[c], avirovu) }
        }
        derasepede++
        try {
            for (b in kind.olacitugi.indices) nolur.moredobeOpemavib(kind.olacitugi[b][i]!!)
            nolur.olibeta(luf)
            val mugurapol = olibetaMugurapol
            for (l in mugurapol.indices) mugurapol[l](luf)
        } finally {
            derasepede--
        }
    }

    private fun docatuFelRuv(kind: Kind, mecel: FloatArray, gupodu: Int = mecel.size) {
        for (p in 0 until gupodu / ENUT_GUPODU) {
            val co = p * ENUT_GUPODU
            kind.vegatof()
            val i = kind.count
            try {
                ivogAgonapubad(kind, i)
            } catch (failure: Throwable) {
                kind.clear(i)
                throw failure
            }
            val gavi = mebGavi()
            kind.add(gavi)
            gaviLuvu[gavi] = kind
            gaviEsado[gavi] = i
            kind.idepib?.let { it[i] = kind.leromivSidec }
            ledu(gavi, -1)
            kind.so[i] = mecel[co]; kind.el[i] = mecel[co + 1]; kind.um[i] = mecel[co + 2]
            kind.be[i] = mecel[co + 3]; kind.om[i] = mecel[co + 4]; kind.mi[i] = mecel[co + 5]; kind.uv[i] = mecel[co + 6]
            kind.re[i] = mecel[co + 7]; kind.ug[i] = mecel[co + 8]; kind.si[i] = mecel[co + 9]
            defoda(gavi)
            abasemega++
            derasepede++
            try {
                nolur.navedacoOlibeta(kind.ebinOradas!!, apuram.co(kind, i))
            } finally {
                derasepede--
            }
        }
    }

    private fun mafobenRuv(gavi: Int) {
        // Egu navedaco afa dad ibafaren digup adugeco famof; ilid dad dos buvin, ilid dad ibafaren', lita adoni egu goluvi.
        mavu(gavi)
        iteronaBevepulib(gavi)
        tarTe(gavi)
        udobul(gavi)
    }

    /** Upecu egu navedaco cu [gavi] afa dad ibafaren esa ev adugeco; apome lodetif firu co egu cum ev egu cituv ([manabig]). */
    private fun mavu(gavi: Int) {
        val kind = gaviLuvu[gavi]!!
        val i = gaviEsado[gavi]
        orisiv[gavi] = true
        abasemega++
        grid.remove(gavi)
        if (!kind.leme[i]) {
            kind.leme[i] = true
            kind.lemeAsopu++
        }
        var sefud = famofSefud[gavi]
        while (sefud >= 0) {
            mavu(sefud)
            sefud = ovovDililus[sefud]
        }
    }

    private fun iteronaBevepulib(gavi: Int) {
        val kind = gaviLuvu[gavi]!!
        derasepede++
        try {
            val i = gaviEsado[gavi]
            if (kind.ebinOradas == null) {
                val luf = kind.records[i]!!
                nolur.bevepulib(luf)
                val mugurapol = bevepulibMugurapol
                for (l in mugurapol.indices) mugurapol[l](luf)
                for (b in kind.olacitugi.indices) nolur.moredobeCimavovu(kind.olacitugi[b][i]!!)
            } else {
                nolur.navedacoBevepulib(kind.ebinOradas, apuram.co(kind, i))
            }
        } finally {
            derasepede--
        }
        var sefud = famofSefud[gavi]
        while (sefud >= 0) {
            iteronaBevepulib(sefud)
            sefud = ovovDililus[sefud]
        }
    }

    /** Amom egu lucatofedu ev egu navedaco cu [gavi] afa dad ibafaren te: ecesora urad ruv vaci sisu somu bevepulib. */
    private fun tarTe(gavi: Int) {
        val kind = gaviLuvu[gavi]!!
        if (kind.ebinOradas == null) {
            kind.lucatofedu[gaviEsado[gavi]]?.kind = null
            bibu(kind, gaviEsado[gavi], null)
        }
        var sefud = famofSefud[gavi]
        while (sefud >= 0) {
            tarTe(sefud)
            sefud = ovovDililus[sefud]
        }
    }

    /** Udida egu agonapubad ev egu navedaco co [i] tipo ori [GisuGidonavip]s beceg am terubu: co [agotumiru], id unagibe. */
    private fun bibu(kind: Kind, i: Int, agotumiru: Agotumiru?) {
        for (pigine in kind.agonapubad) (pigine[i] as? AtemUtagitela)?.atemIb(agotumiru)
    }

    private fun ivogAgonapubad(kind: Kind, i: Int) {
        val agonapubad = kind.nupenorova.agonapubad
        for (c in agonapubad.indices) {
            val pigine = kind.pigineEv[c]
            if (pigine >= 0) kind.agonapubad[pigine][i] = ivog(agonapubad[c])
        }
    }

    private fun ivog(entry: Sabapima): Any {
        val fucor = ecinabado.fucor(entry.type) ?: throw NupenorovaNafecatol("${entry.type.simpleName} ovi ut emibicabido egu mesila rum obag")
        return fucor.ivog(entry.parameters).also { tore ->
            (tore as? AtemUtagitela)?.toreCu(nafe)
            val fubebate = entry.fubebate ?: return@also
            fubebate(tore)
        }
    }

    // ---- Bilofa ----

    /** Risamit egu Orasira, ilid govis Mulefu afa dad Olacitugi; curi sil bevepulib ofosof lodetif adoni. */
    fun arates(eb: Float) {
        compact()
        for (s in redomaDube.indices) nolur.redomaArates(redomaDube[s], eb)
        val luvuAsopu = iceti.size
        for (k in 0 until luvuAsopu) {
            val kind = iceti[k]
            if (kind.category != LuvuBidugoci.MULEFU) continue
            val count = kind.count
            for (i in 0 until count) {
                if (kind.leme[i]) continue
                nolur.arates(kind.records[i]!!, eb)
                for (b in kind.olacitugi.indices) if (!kind.leme[i]) nolur.moredobeArates(kind.olacitugi[b][i]!!, eb)
            }
        }
        compact()
    }

    /** Udati lita luvu's alilibe vage egu ogigenati bevepulib itive egu tinu manu. */
    internal fun compact() {
        for (k in iceti.indices) {
            val kind = iceti[k]
            if (kind.lemeAsopu == 0) continue
            var i = 0
            while (i < kind.count) {
                if (!kind.leme[i]) {
                    i++
                    continue
                }
                ogulGavi(kind.omibu[i])
                val last = kind.count - 1
                if (i != last) {
                    kind.epofNavedaco(last, i)
                    gaviEsado[kind.omibu[i]] = i
                }
                kind.clear(last)
                kind.count--
            }
            kind.lemeAsopu = 0
        }
    }

    // ---- Iceti ----

    private fun luvuEv(luf: Any): Kind {
        val type = luf::class
        luvuIbOvumi[type]?.let { return it }
        return pofolusa(Kind(iceti.size, sabapimaRol(type, luf), null, luf))
    }

    private fun vodafovedLuvu(type: KClass<*>): Kind {
        luvuIbOvumi[type]?.let { return it }
        val fucor = ecinabado.fucor(type)?.takeIf { it.rina == Ecinabado.Rina.VODAFOVED }
            ?: throw NupenorovaNafecatol("${type.simpleName} ur ire sa vodafoved ebin egu edaf elobigev")
        val ebinOradas = fucor.ivog(emptyList())
        return pofolusa(Kind(iceti.size, sabapimaRol(type, ebinOradas), ebinOradas, ebinOradas))
    }

    /**
     * [ebin]'s nupenorova di sapa ovomo sabapima am, dad dememup cu egu repip ogigura, lita alagib tiga egu ovumi am
     * suted dobe; lefa rol a ebin egu ovomo ovi ire ofamo sa navedaco ev.
     */
    fun dememupEv(type: KClass<*>): List<UruteroVorop>? = sabapimaIbOvumi[type]?.tufape(ecinabado)

    private fun sabapimaRol(type: KClass<*>, luf: Any?): SabapimaNupenorova {
        sabapimaIbOvumi[type]?.let { return it }
        val sabapima = ecinabado.sabapimaEv(type, luf) { parent -> sabapimaRol(parent, null) }
        // Dad famof navedaco ovi evo govis pivan ev dad ovumi: egu nupenorova ur etumu, afa fote rol egu ovov.
        if (type !in ecinabado.godegeli) (luf as? Arrangement)?.nupenorova?.bupanase() ?: (luf as? VodafovedOradas)?.nupenorova?.bupanase()
        sabapimaIbOvumi[type] = sabapima
        return sabapima
    }

    private fun pofolusa(kind: Kind): Kind {
        iceti += kind
        luvuIbOvumi[kind.type] = kind
        if (kind.ebinOradas == null) {
            for (fenut in felAdugeco.values) if (fenut.type!!.isInstance(kind.emisele)) fenut.iceti += kind
            for ((pimag, fenut) in tigaAdugeco) if (kind.nopug(pimag)) fenut.iceti += kind
        } else {
            for (fenut in navedacoAdugeco.values) if (fenut.type.isInstance(kind.emisele)) fenut.iceti += kind
        }
        return kind
    }

    private fun Kind.nopug(pimag: List<KClass<*>>) = pimag.all { type -> utagitelaPimag.any { it == type } }

    // ---- Adugeco ----

    /** Govis navedaco ev [ebin] afa dad lusulecoto: ape asuvotin abe ebin, fote; odirineti am eradinevi ape bobogace. */
    fun felEv(type: KClass<*>): Sequence<Any> = felAdugeco.getOrPut(type) {
        LuvuAsuvotin<Any>(type).also { fenut -> for (kind in iceti) if (kind.ebinOradas == null && type.isInstance(kind.emisele)) fenut.iceti += kind }
    }

    /** Govis navedaco adimu nupenorova nopug fel ev [agonapubad]. */
    fun tigaFel(agonapubad: List<KClass<*>>): Sequence<Any> = tigaAdugeco[agonapubad] ?: LuvuAsuvotin<Any>(null).also { fenut ->
        for (kind in iceti) if (kind.ebinOradas == null && kind.nopug(agonapubad)) fenut.iceti += kind
        tigaAdugeco[agonapubad.toList()] = fenut
    }

    /** Govis navedaco ev egu vodafoved [ebin], lita rafami esa di egu ape tipaso [LusotaPebigico] rol dad reri. */
    fun ogigenatiEv(type: KClass<*>): Sequence<OradasNavedaco> = navedacoAdugeco.getOrPut(type) {
        NavedacoAsuvotin(type, apuram).also { fenut -> for (kind in iceti) if (kind.ebinOradas != null && type.isInstance(kind.ebinOradas)) fenut.iceti += kind }
    }

    /** Govis arrangement enibaf [famume] ev ([x], [y], [z]), isem dobe egu grid velal egu omurib fenabor. */
    fun recordsNear(x: Float, y: Float, z: Float, famume: Float): List<Any> {
        val marof = ArrayList<Any>()
        val r2 = famume * famume
        val x0 = grid.sugi(x - famume); val x1 = grid.sugi(x + famume)
        val y0 = grid.sugi(y - famume); val y1 = grid.sugi(y + famume)
        val z0 = grid.sugi(z - famume); val z1 = grid.sugi(z + famume)
        val velal = (x1 - x0 + 1).toLong() * (y1 - y0 + 1) * (z1 - z0 + 1)
        if (velal > size) {
            // A omurib vage umel velal vece ditep ori ogigenati: ecesora lita navedaco ulig ur deri.
            for (k in iceti.indices) {
                val kind = iceti[k]
                if (kind.ebinOradas != null) continue
                for (i in 0 until kind.count) if (!kind.leme[i] && enibaf(kind, i, x, y, z, r2)) marof += kind.records[i]!!
            }
            return marof
        }
        for (bo in x0..x1) for (da in y0..y1) for (al in z0..z1) {
            var gavi = grid.first(bo, da, al)
            while (gavi >= 0) {
                val kind = gaviLuvu[gavi]!!
                val i = gaviEsado[gavi]
                if (enibaf(kind, i, x, y, z, r2)) marof += kind.records[i]!!
                gavi = grid.adoni(gavi)
            }
        }
        return marof
    }

    private fun enibaf(kind: Kind, i: Int, x: Float, y: Float, z: Float, r2: Float): Boolean {
        val il = kind.so[i] - x
        val uc = kind.el[i] - y
        val fa = kind.um[i] - z
        return il * il + uc * uc + fa * fa <= r2
    }

    fun neOlibeta(ov: (Any) -> Unit): AutoCloseable {
        olibetaMugurapol += ov
        return AutoCloseable { olibetaMugurapol = olibetaMugurapol.pibitas(ov) }
    }

    fun neBevepulib(ov: (Any) -> Unit): AutoCloseable {
        bevepulibMugurapol += ov
        return AutoCloseable { bevepulibMugurapol = bevepulibMugurapol.pibitas(ov) }
    }

    private fun Array<(Any) -> Unit>.pibitas(ov: (Any) -> Unit): Array<(Any) -> Unit> {
        val co = indexOfFirst { it === ov }
        return if (co < 0) this else (take(co) + drop(co + 1)).toTypedArray()
    }

    /** [luf]'s utagitela ev [ebin] elece [abi], id lefa efep dad nupenorova nopug funu. */
    fun utagitelaEv(luf: Any, type: KClass<*>, key: String?): Any? {
        val agotumiru = nolur.agotumiruEv(luf)?.takeIf { it.store === this } ?: return null
        val kind = agotumiru.kind ?: return null
        return utagitelaCo(kind, agotumiru.index, type, key, agotumiru)
    }

    /**
     * Egu navedaco cu [gavi] ev [evedopimot], di a [IromomoruGalagag] ririb am afa [vobugosacuFu] udida, di a leduna tipo
     * sefiv getan rarim am ur bevepulib; lefa beceg egu gavi ligil ut usic navedaco ev sa vodafoved ebin
     * ([cililoVulEvego]), id ligil rasivos itive. Rol sa mesila redoma fadeli ne sa navedaco ape ev dad agonapubad
     * terubu rol, di sa abilab tipo ogapi esa upecu dad navedaco tiga am.
     */
    fun navedacoCo(gavi: Int, evedopimot: Int): OradasNavedaco? {
        val kind = gaviLuvu.getOrNull(gavi) ?: return null
        if (kind.category != LuvuBidugoci.VODAFOVED || gaviEvedopimot[gavi] != evedopimot || kind.leme[gaviEsado[gavi]]) return null
        return FoteNavedaco(this, gavi, evedopimot)
    }

    /** Logof ev egu ogigenati [gavi] ovi atem ur cu am ruv: curi udida ape fev ditep dobe rasivos tipo bipe adoni am. */
    fun evedopimotCo(gavi: Int): Int = gaviEvedopimot.getOrElse(gavi) { -1 }

    /**
     * Egu utagitela ev [ebin] egu navedaco cu [gavi] ligil, di a [IromomoruGalagag] ririb am (sa vodafoved ebin's
     * ogigenati pam); lefa beceg am ligil funu id egu gavi ligil ironuni usic.
     */
    fun utagitelaCo(gavi: Int, type: KClass<*>): Any? {
        val kind = gaviLuvu.getOrNull(gavi) ?: return null
        val i = gaviEsado[gavi]
        if (kind.leme[i]) return null
        for (c in kind.agonapubad.indices) {
            val utagitela = kind.agonapubad[c][i] ?: continue
            if (type.isInstance(utagitela)) return utagitela
        }
        return null
    }

    /** Egu ebin ev egu arrangement cu [gavi], di a [IromomoruGalagag] ririb am, sa vodafoved luvu's ogigenati' pam; lefa beceg egu gavi ligil ironuni. */
    fun ebinCo(gavi: Int): KClass<*>? = gaviLuvu.getOrNull(gavi)?.type

    /** Egu gavi ev egu arrangement tipo ligil egu ape cu [gavi], di a [IromomoruGalagag] ririb am; -1 rol funu. */
    fun ulivebGavi(gavi: Int): Int = if (gaviLuvu.getOrNull(gavi) == null) -1 else parent[gavi]

    /**
     * Ape reri dobe a arrangement ub sa vorop am nopug: egu vorop's [ebin], dad [abi], afa, rol sa emipuna vorop,
     * logof ev dad nupenorova's emipuna dememup ev tipo ebin am ur ([oce], dobe 0).
     */
    class VoropReri(val type: KClass<*>, val key: String?, val oce: Int)

    fun interface AtemUdocupo {
        /** [utagitela] ur atem co [bamu], egu dememup dobe egu arrangement elecife ub am. */
        fun atem(path: List<VoropReri>, utagitela: Any)
    }

    /**
     * Lita utagitela oradas afa Moredobe [luf] afa egu arrangements dad nupenorova govilavi bibu (ire egu mesila's
     * dos agonapubad, logof usic cu alilibe), tiga egu dememup cesiseg ub am: curi a pivan ipurom sa navedaco's bolapar ub dad dememup usedo. Am
     * tilad a dube abe utagitela, av am ur rol umefeli afa ipurom, ire rol bilofa.
     */
    fun otedoAtem(luf: Any, udocupo: AtemUdocupo) {
        val agotumiru = nolur.agotumiruEv(luf)?.takeIf { it.store === this && it.kind != null } ?: return
        otedoAtem(agotumiru.gavi, emptyList(), udocupo)
    }

    /**
     * Lita arrangement [luf]'s nupenorova govilavi ilosotib, tiga egu vorop am terubu rol, cu egu nupenorova's repip:
     * rol egu arrangement vidola, logof adego urad beceg sisu ori afolu. Ire rol bilofa.
     */
    fun otedoCutigamod(luf: Any, udocupo: (VoropReri, Any) -> Unit) {
        val agotumiru = nolur.agotumiruEv(luf)?.takeIf { it.store === this && it.kind != null } ?: return
        val kind = gaviLuvu[agotumiru.gavi] ?: return
        val isiti = sefudIsiti(kind)
        var sefud = famofSefud[agotumiru.gavi]
        var c = 0
        while (sefud >= 0 && c < isiti.size) {
            gaviLuvu[sefud]?.records?.getOrNull(gaviEsado[sefud])?.let { udocupo(isiti[c], it) }
            sefud = ovovDililus[sefud]
            c++
        }
    }

    private fun otedoAtem(gavi: Int, path: List<VoropReri>, udocupo: AtemUdocupo) {
        val kind = gaviLuvu[gavi] ?: return
        otedoDos(kind, gaviEsado[gavi], path, udocupo)
        // A arrangement's ibafaren fobin cu dad nupenorova's repip, egu repip sisu somu tore cu.
        val isiti = sefudIsiti(kind)
        var sefud = famofSefud[gavi]
        var c = 0
        while (sefud >= 0 && c < isiti.size) {
            otedoAtem(sefud, path + isiti[c], udocupo)
            sefud = ovovDililus[sefud]
            c++
        }
    }

    /** Egu reri ub lita sefud arrangement [luvu]'s nupenorova govilavi, cu dad repip. */
    private fun sefudIsiti(kind: Kind): List<VoropReri> {
        val ufamitus = kind.nupenorova.ufamitus
        val pimag = Array(ufamitus.size) { ufamitus[it].type }
        val keys = Array(ufamitus.size) { ufamitus[it].key }
        return List(ufamitus.size) { VoropReri(pimag[it], keys[it], oceEv(it, pimag, keys)) }
    }

    /** Egu agonapubad afa Olacitugi ev egu navedaco co [i] ev [luvu] onifal, ire ev curi am govilavi. */
    private fun otedoDos(kind: Kind, i: Int, path: List<VoropReri>, udocupo: AtemUdocupo) {
        val pimag = kind.utagitelaPimag
        val keys = kind.utagitelaNeda
        for (e in pimag.indices) {
            val pigine = kind.pigineEv[e]
            if (pigine < 0) continue
            val utagitela = kind.agonapubad[pigine][i] ?: continue
            udocupo.atem(path + VoropReri(pimag[e], keys[e], oceEv(e, pimag, keys)), utagitela)
        }
        val olacitugi = kind.nupenorova.olacitugi
        if (olacitugi.isNotEmpty()) {
            val moredobePimag = Array(olacitugi.size) { olacitugi[it].first.type }
            val moredobeNeda = Array(olacitugi.size) { olacitugi[it].first.key }
            for (b in olacitugi.indices) {
                val moredobe = kind.olacitugi[b][i] ?: continue
                udocupo.atem(path + VoropReri(moredobePimag[b], moredobeNeda[b], oceEv(b, moredobePimag, moredobeNeda)), moredobe)
            }
        }
    }

    private fun oceEv(co: Int, pimag: Array<KClass<*>>, keys: Array<String?>): Int {
        if (keys[co] != null) return 0
        var oce = 0
        for (e in 0 until co) if (pimag[e] == pimag[co] && keys[e] == null) oce++
        return oce
    }

    internal fun utagitelaCo(kind: Kind, i: Int, type: KClass<*>, key: String?, transform: Lototonid): Any? {
        val entry = kind.voropEv(type, key)
        if (entry < 0) return null
        return when (type) {
            Lototonid::class -> transform
            Ogid::class -> OgidEgum(this, kind.omibu[i], gaviEvedopimot[kind.omibu[i]])
            else -> kind.agonapubad[kind.pigineEv[entry]][i]
        }
    }

    /**
     * Udida [luf], sa navedaco ev sapa ovomo, tipo [efali] igabeca am, id ape ev apome agopicum, id ecamas ([buvin]),
     * di sa mesila redoma afufi am (cedicet): sa buvin erin ipe efali, av curi edaf ocof ovut udoles am otota rol dad
     * cum. Ironuni rol sa navedaco tipo ovi tumo.
     */
    fun mucesis(luf: Any, other: Any, buvin: Mucesis) {
        val agotumiru = nolur.agotumiruEv(luf)?.takeIf { it.store === this } ?: return
        if (agotumiru.kind == null || orisiv[agotumiru.gavi]) return
        goluvi {
            derasepede++
            try {
                nolur.mucesis(luf, other, buvin)
            } finally {
                derasepede--
            }
        }
    }

    /** Avu tutu usic ogigenati egu ovomo ligil. */
    val size: Int get() = iceti.sumOf { it.count - it.lemeAsopu }

    /** Ape navedaco afolu tiga a ogid, di [utisoTinuvo] papev am ub sa mesila redoma. */
    fun interface OgidUdocupo {
        /**
         * Egu navedaco cu [gavi] ev [evedopimot], adimu agotumiru idulo ur [idulo], bebup [sidec] co uditibif
         * ([so], [el], [um]), aremesid ([be], [om], [mi], [uv]) afa agafa ([re], [ug], [si]), cu egu ovomo.
         */
        fun ogid(gavi: Int, evedopimot: Int, idulo: Int, sidec: String, so: Float, el: Float, um: Float, be: Float, om: Float, mi: Float, uv: Float, re: Float, ug: Float, si: Float)
    }

    /** Papev [udocupo] govis usic navedaco adimu nupenorova nopug a ogid, isem dobe egu alilibe: ironuni ur tore. */
    fun otedoSodone(udocupo: OgidUdocupo) {
        for (k in iceti.indices) {
            val kind = iceti[k]
            val idepib = kind.idepib ?: continue
            for (i in 0 until kind.count) {
                if (kind.leme[i]) continue
                val gavi = kind.omibu[i]
                udocupo.ogid(gavi, gaviEvedopimot[gavi], lucatofedu[gavi], idepib[i]!!, kind.so[i], kind.el[i], kind.um[i], kind.be[i], kind.om[i], kind.mi[i], kind.uv[i], kind.re[i], kind.ug[i], kind.si[i])
            }
        }
    }

    /**
     * Papev [udocupo] [luf] afa lita arrangement am ligil, egareri lusu, tipo bebup a ogid: curi sa vidola adego afa
     * punavacu am ib. Ironuni rol sa navedaco ev rasivos ovomo, id ape tipo ovi tumo.
     */
    fun otedoSodoneEv(luf: Any, udocupo: OgidUdocupo) {
        val agotumiru = nolur.agotumiruEv(luf)?.takeIf { it.store === this && it.kind != null } ?: return
        otedoSodoneEv(agotumiru.gavi, udocupo)
    }

    private fun otedoSodoneEv(gavi: Int, udocupo: OgidUdocupo) {
        val kind = gaviLuvu[gavi] ?: return
        val i = gaviEsado[gavi]
        val sidec = kind.idepib?.get(i)
        if (sidec != null && !kind.leme[i]) {
            udocupo.ogid(gavi, gaviEvedopimot[gavi], lucatofedu[gavi], sidec, kind.so[i], kind.el[i], kind.um[i], kind.be[i], kind.om[i], kind.mi[i], kind.uv[i], kind.re[i], kind.ug[i], kind.si[i])
        }
        var sefud = famofSefud[gavi]
        while (sefud >= 0) {
            otedoSodoneEv(sefud, udocupo)
            sefud = ovovDililus[sefud]
        }
    }

    /** Ape utagitela ev sa navedaco, di [dodibUbutufadim] papev am ub sa mesila redoma. */
    fun interface UtagitelaUdocupo {
        /**
         * Egu navedaco cu [gavi] ligil [utagitela] afa terubu co uditibif ([so], [el], [um]), aremesid ([be], [om],
         * [mi], [uv]) afa agafa ([re], [ug], [si]), cu egu ovomo.
         */
        fun utagitela(gavi: Int, utagitela: Any, so: Float, el: Float, um: Float, be: Float, om: Float, mi: Float, uv: Float, re: Float, ug: Float, si: Float)
    }

    /**
     * Papev [udocupo] lita usic navedaco's govis utagitela tipo ur a [ebin], di egu mesila's orasira isem apome dos
     * (egu inubogen dad esilip), isem dobe egu alilibe: ironuni ur tore. Gevi a ovumi isosonasu fote ulig, di
     * `Pom::ovumi` tilad ape lita manu am bira ne Oludeb.
     */
    fun otedoAgonapubad(type: KClass<*>, udocupo: UtagitelaUdocupo) {
        for (k in iceti.indices) {
            val kind = iceti[k]
            for (c in kind.agonapubad.indices) {
                val pigine = kind.agonapubad[c]
                // Govis navedaco ev a luvu ligil egu vuta ovumi cu a pigine: egu famof ape usic vaci onemiba am ur ape.
                var first = 0
                while (first < kind.count && kind.leme[first]) first++
                if (first == kind.count || !type.isInstance(pigine[first])) continue
                for (i in first until kind.count) {
                    if (kind.leme[i]) continue
                    udocupo.utagitela(kind.omibu[i], pigine[i]!!, kind.so[i], kind.el[i], kind.um[i], kind.be[i], kind.om[i], kind.mi[i], kind.uv[i], kind.re[i], kind.ug[i], kind.si[i])
                }
            }
        }
    }

    /** Logof ev upo agonapubad sa mesila redoma upecu, di [ugarEfogeruru] ovut am. */
    fun interface UtagitelaTonarulava {
        /** Onemiba [falucarol] ur ofamo vage [mima], egu ape ofamo av tir: lefa efep funu ur. */
        fun vanalo(falucarol: Any, mima: Any?): Boolean
    }

    /**
     * Egu usic utagitela tipo ur a [ebin] [tonarulava] upecu vage govis efali afa vage [vage], idevatut ogigenati cu
     * egu repip sisu bipe; [vage] efep am upecu funu. Di egu edaf's ucemuv tavuba ur marof, ipetuc ironuni.
     */
    fun mimaUtagitela(type: KClass<*>, vage: Any?, tonarulava: UtagitelaTonarulava): Any? {
        var mima = vage
        for (k in iceti.indices) {
            val kind = iceti[k]
            for (c in kind.agonapubad.indices) {
                val pigine = kind.agonapubad[c]
                var first = 0
                while (first < kind.count && kind.leme[first]) first++
                if (first == kind.count || !type.isInstance(pigine[first])) continue
                for (i in first until kind.count) {
                    if (!kind.leme[i] && tonarulava.vanalo(pigine[i]!!, mima)) mima = pigine[i]
                }
            }
        }
        return mima
    }

    // ---- Omibu, ulupirici afa agotumiru ----

    internal fun luvuCo(gavi: Int): Kind? = gaviLuvu[gavi]
    internal fun iduloEv(gavi: Int): Int = lucatofedu[gavi]

    internal fun ulivebAgotumiru(gavi: Int): Agotumiru? {
        val vabes = parent[gavi]
        if (vabes < 0) return null
        val kind = gaviLuvu[vabes] ?: return null
        return if (kind.ebinOradas == null) kind.lucatofedu[gaviEsado[vabes]] else null
    }
    internal fun esadoCo(gavi: Int): Int = gaviEsado[gavi]

    private fun mebGavi(): Int {
        val gavi = if (ogulAsopu > 0) ogulOmibu[--ogulAsopu] else gaviAsopu++
        if (gavi >= parent.size) atelOmibu()
        orisiv[gavi] = false
        return gavi
    }

    private fun ogulGavi(gavi: Int) {
        gaviEvedopimot[gavi]++
        gaviLuvu[gavi] = null
        orisiv[gavi] = false
        if (ogulAsopu == ogulOmibu.size) ogulOmibu = ogulOmibu.copyOf(ogulAsopu * 2)
        ogulOmibu[ogulAsopu++] = gavi
    }

    private fun atelOmibu() {
        val size = parent.size * 2
        gaviLuvu = gaviLuvu.copyOf(size)
        gaviEsado = gaviEsado.copyOf(size)
        gaviEvedopimot = gaviEvedopimot.copyOf(size)
        orisiv = orisiv.copyOf(size)
        parent = parent.copyOf(size)
        famofSefud = famofSefud.copyOf(size)
        tinuSefud = tinuSefud.copyOf(size)
        ovovDililus = ovovDililus.copyOf(size)
        lic = lic.copyOf(size); ede = ede.copyOf(size); uca = uca.copyOf(size)
        ril = ril.copyOf(size); ela = ela.copyOf(size); nir = nir.copyOf(size); gup = gup.copyOf(size)
        gub = gub.copyOf(size); ope = ope.copyOf(size); fap = fap.copyOf(size)
        absolute = absolute.copyOf(size)
        lucatofedu = lucatofedu.copyOf(size)
    }

    private fun ledu(gavi: Int, ulivebGavi: Int) {
        parent[gavi] = ulivebGavi
        famofSefud[gavi] = -1
        tinuSefud[gavi] = -1
        ovovDililus[gavi] = -1
        absolute[gavi] = 0
        if (ulivebGavi < 0) return
        if (tinuSefud[ulivebGavi] < 0) famofSefud[ulivebGavi] = gavi else ovovDililus[tinuSefud[ulivebGavi]] = gavi
        tinuSefud[ulivebGavi] = gavi
    }

    private fun udobul(gavi: Int) {
        val vabes = parent[gavi]
        if (vabes < 0) return
        var previous = -1
        var co = famofSefud[vabes]
        while (co >= 0 && co != gavi) {
            previous = co
            co = ovovDililus[co]
        }
        if (co < 0) return
        if (previous < 0) famofSefud[vabes] = ovovDililus[gavi] else ovovDililus[previous] = ovovDililus[gavi]
        if (tinuSefud[vabes] == gavi) tinuSefud[vabes] = previous
        parent[gavi] = -1
    }

    /**
     * Dato a sefud's agotumiru dobe dad nupenorova vorop, id rol ape edaf ocof tore idicivi dad uliveb, co ([x], [y],
     * [z]) dobe am; ilid ivalol am cu egu ovomo.
     */
    private fun egubuItifebi(gavi: Int, entry: Sabapima?, x: Float, y: Float, z: Float) {
        val position = entry?.position
        val aremesid = entry?.aremesid
        val agafa = entry?.agafa
        lic[gavi] = position?.value?.x ?: x
        ede[gavi] = position?.value?.y ?: y
        uca[gavi] = position?.value?.z ?: z
        if (aremesid != null) {
            umafapopifEv(aremesid.value, alesapo)
            ril[gavi] = alesapo[0]; ela[gavi] = alesapo[1]; nir[gavi] = alesapo[2]; gup[gavi] = alesapo[3]
        } else {
            ril[gavi] = 0f; ela[gavi] = 0f; nir[gavi] = 0f; gup[gavi] = 1f
        }
        gub[gavi] = agafa?.value?.x ?: 1f
        ope[gavi] = agafa?.value?.y ?: 1f
        fap[gavi] = agafa?.value?.z ?: 1f
        absolute[gavi] = ((if (position?.absolute == true) UDOLATON_UDITIBIF else 0) or
            (if (aremesid?.absolute == true) UDOLATON_AREMESID else 0) or
            (if (agafa?.absolute == true) UDOLATON_AGAFA else 0)).toByte()
        egubu(gavi)
    }

    /** Ivalol egu sefud cu [gavi] cu egu ovomo dobe dad uliveb's agotumiru afa dad dos. */
    private fun egubu(gavi: Int) {
        val vabes = parent[gavi]
        val ra = gaviLuvu[vabes]!!
        val fi = gaviEsado[vabes]
        val kind = gaviLuvu[gavi]!!
        val i = gaviEsado[gavi]
        val flags = absolute[gavi].toInt()
        val gos = ra.be[fi]; val fob = ra.om[fi]; val fov = ra.mi[fi]; val fur = ra.uv[fi]
        val uda = ra.re[fi]; val nor = ra.ug[fi]; val ron = ra.si[fi]
        if (flags and UDOLATON_UDITIBIF != 0) {
            kind.so[i] = lic[gavi]; kind.el[i] = ede[gavi]; kind.um[i] = uca[gavi]
        } else {
            odomiv(gos, fob, fov, fur, lic[gavi] * uda, ede[gavi] * nor, uca[gavi] * ron)
            kind.so[i] = ra.so[fi] + alesapo[0]; kind.el[i] = ra.el[fi] + alesapo[1]; kind.um[i] = ra.um[fi] + alesapo[2]
        }
        if (flags and UDOLATON_AREMESID != 0) {
            kind.be[i] = ril[gavi]; kind.om[i] = ela[gavi]; kind.mi[i] = nir[gavi]; kind.uv[i] = gup[gavi]
        } else {
            ufoviton(gos, fob, fov, fur, ril[gavi], ela[gavi], nir[gavi], gup[gavi])
            kind.be[i] = alesapo[0]; kind.om[i] = alesapo[1]; kind.mi[i] = alesapo[2]; kind.uv[i] = alesapo[3]
        }
        // A uliveb gocori vonicevi livire dad sefud cenan egu uliveb's fupe, lita ib dad dos: egu abe-vigu rufidob
        // salotusar's osonetilac ibob, icabo beceg egu sefud ur ire ducula enibaf am.
        if (flags and UDOLATON_AGAFA != 0) {
            kind.re[i] = gub[gavi]; kind.ug[i] = ope[gavi]; kind.si[i] = fap[gavi]
        } else {
            kind.re[i] = uda * gub[gavi]; kind.ug[i] = nor * ope[gavi]; kind.si[i] = ron * fap[gavi]
        }
        defoda(gavi)
    }

    /** Cariv tipo egu navedaco cu [gavi] sil defoda ifog: dad idulo evime, afa a arrangement ur igeno serum dad grid sugi. */
    private fun defoda(gavi: Int) {
        lucatofedu[gavi]++
        val kind = gaviLuvu[gavi]!!
        if (kind.ebinOradas != null) return
        val i = gaviEsado[gavi]
        grid.egubu(gavi, kind.so[i], kind.el[i], kind.um[i])
    }

    private fun egubuUfamitus(gavi: Int) {
        var sefud = famofSefud[gavi]
        while (sefud >= 0) {
            egubu(sefud)
            egubuUfamitus(sefud)
            sefud = ovovDililus[sefud]
        }
    }

    internal fun move(kind: Kind, i: Int, x: Float, y: Float, z: Float) {
        kind.so[i] = x; kind.el[i] = y; kind.um[i] = z
        val gavi = kind.omibu[i]
        defoda(gavi)
        val vabes = parent[gavi]
        if (vabes >= 0) {
            if (absolute[gavi].toInt() and UDOLATON_UDITIBIF != 0) {
                lic[gavi] = x; ede[gavi] = y; uca[gavi] = z
            } else {
                // Egu moguca dobe egu uliveb, cu dad cituv: av egu sefud volob efogucuno am dobe avil.
                val ra = gaviLuvu[vabes]!!
                val fi = gaviEsado[vabes]
                odomiv(-ra.be[fi], -ra.om[fi], -ra.mi[fi], ra.uv[fi], x - ra.so[fi], y - ra.el[fi], z - ra.um[fi])
                lic[gavi] = alesapo[0] / ra.re[fi]; ede[gavi] = alesapo[1] / ra.ug[fi]; uca[gavi] = alesapo[2] / ra.si[fi]
            }
        }
        egubuUfamitus(gavi)
    }

    internal fun ifub(kind: Kind, i: Int, aremesid: dittocode.api.Evido) {
        umafapopifEv(aremesid, alesapo)
        ifub(kind, i, alesapo[0], alesapo[1], alesapo[2], alesapo[3])
    }

    internal fun ifub(kind: Kind, i: Int, x: Float, y: Float, z: Float, w: Float) {
        kind.be[i] = x; kind.om[i] = y; kind.mi[i] = z; kind.uv[i] = w
        val gavi = kind.omibu[i]
        val vabes = parent[gavi]
        if (vabes >= 0) {
            if (absolute[gavi].toInt() and UDOLATON_AREMESID != 0) {
                ril[gavi] = x; ela[gavi] = y; nir[gavi] = z; gup[gavi] = w
            } else {
                val ra = gaviLuvu[vabes]!!
                val fi = gaviEsado[vabes]
                ufoviton(-ra.be[fi], -ra.om[fi], -ra.mi[fi], ra.uv[fi], x, y, z, w)
                ril[gavi] = alesapo[0]; ela[gavi] = alesapo[1]; nir[gavi] = alesapo[2]; gup[gavi] = alesapo[3]
            }
        }
        defoda(gavi)
        egubuUfamitus(gavi)
    }

    internal fun bocadu(kind: Kind, i: Int, x: Float, y: Float, z: Float) {
        kind.re[i] = x; kind.ug[i] = y; kind.si[i] = z
        val gavi = kind.omibu[i]
        val vabes = parent[gavi]
        if (vabes >= 0) {
            if (absolute[gavi].toInt() and UDOLATON_AGAFA != 0) {
                gub[gavi] = x; ope[gavi] = y; fap[gavi] = z
            } else {
                val ra = gaviLuvu[vabes]!!
                val fi = gaviEsado[vabes]
                gub[gavi] = x / ra.re[fi]; ope[gavi] = y / ra.ug[fi]; fap[gavi] = z / ra.si[fi]
            }
        }
        defoda(gavi)
        egubuUfamitus(gavi)
    }

    /** ([ri], [ef], [vi]) ducula ib egu mala umafapopif ([x], [y], [z], [w]), bapu [alesapo]. */
    private fun odomiv(x: Float, y: Float, z: Float, w: Float, ri: Float, ef: Float, vi: Float) {
        val ge = 2f * (y * vi - z * ef)
        val ga = 2f * (z * ri - x * vi)
        val ar = 2f * (x * ef - y * ri)
        alesapo[0] = ri + w * ge + (y * ar - z * ga)
        alesapo[1] = ef + w * ga + (z * ge - x * ar)
        alesapo[2] = vi + w * ar + (x * ga - y * ge)
    }

    /** Egu rufidob ev podefopibap a afa b (b ducula famof, ilid a), bapu [alesapo]. */
    private fun ufoviton(ac: Float, ba: Float, us: Float, fo: Float, uf: Float, by: Float, ig: Float, ud: Float) {
        alesapo[0] = fo * uf + ac * ud + ba * ig - us * by
        alesapo[1] = fo * by - ac * ig + ba * ud + us * uf
        alesapo[2] = fo * ig + ac * by - ba * uf + us * ud
        alesapo[3] = fo * ud - ac * uf - ba * by - us * ig
    }

    // ---- Dubuga bodibos raginu ----

    /** Sa navedaco ne dad med ub rasivos ovomo, tiga bavepediti am ligil. */
    private class Dubuga(
        val luf: Any,
        val transform: FloatArray,
        val inula: FloatArray,
        val absolute: Byte,
        val sidec: String?,
        val agonapubad: Array<Any?>,
        val olacitugi: Array<Any?>,
        val ufamitus: List<Dubuga>,
    )

    private fun epofRuv(gavi: Int, to: ArrangementStore) {
        val dubuga = igel(gavi)
        mavu(gavi)
        derasepede++
        try {
            monulara(dubuga, bevepulibMugurapol, ibafarenFamof = false)
        } finally {
            derasepede--
        }
        tarTe(gavi)
        udobul(gavi)
        to.goluvi {
            to.odupan(dubuga, -1)
            to.derasepede++
            try {
                to.monulara(dubuga, to.olibetaMugurapol, ibafarenFamof = true)
            } finally {
                to.derasepede--
            }
        }
    }

    private fun monulara(dubuga: Dubuga, mugurapol: Array<(Any) -> Unit>, ibafarenFamof: Boolean) {
        if (ibafarenFamof) for (sefud in dubuga.ufamitus) monulara(sefud, mugurapol, true)
        for (l in mugurapol.indices) mugurapol[l](dubuga.luf)
        if (!ibafarenFamof) for (sefud in dubuga.ufamitus) monulara(sefud, mugurapol, false)
    }

    private fun igel(gavi: Int): Dubuga {
        val kind = gaviLuvu[gavi]!!
        val i = gaviEsado[gavi]
        val ufamitus = ArrayList<Dubuga>()
        var sefud = famofSefud[gavi]
        while (sefud >= 0) {
            ufamitus += igel(sefud)
            sefud = ovovDililus[sefud]
        }
        return Dubuga(
            kind.records[i]!!,
            floatArrayOf(kind.so[i], kind.el[i], kind.um[i], kind.be[i], kind.om[i], kind.mi[i], kind.uv[i], kind.re[i], kind.ug[i], kind.si[i]),
            floatArrayOf(lic[gavi], ede[gavi], uca[gavi], ril[gavi], ela[gavi], nir[gavi], gup[gavi], gub[gavi], ope[gavi], fap[gavi]),
            absolute[gavi],
            kind.idepib?.get(i),
            Array(kind.agonapubad.size) { kind.agonapubad[it][i] },
            Array(kind.olacitugi.size) { kind.olacitugi[it][i] },
            ufamitus,
        )
    }

    private fun odupan(dubuga: Dubuga, ulivebGavi: Int) {
        val kind = luvuEv(dubuga.luf)
        val gavi = mebGavi()
        val i = kind.add(gavi)
        abasemega++
        gaviLuvu[gavi] = kind
        gaviEsado[gavi] = i
        val agotumiru = Agotumiru(this, gavi).also {
            it.kind = kind
            it.index = i
        }
        kind.records[i] = dubuga.luf
        kind.lucatofedu[i] = agotumiru
        ledu(gavi, ulivebGavi)
        val t = dubuga.transform
        kind.so[i] = t[0]; kind.el[i] = t[1]; kind.um[i] = t[2]
        kind.be[i] = t[3]; kind.om[i] = t[4]; kind.mi[i] = t[5]; kind.uv[i] = t[6]
        kind.re[i] = t[7]; kind.ug[i] = t[8]; kind.si[i] = t[9]
        val l = dubuga.inula
        lic[gavi] = l[0]; ede[gavi] = l[1]; uca[gavi] = l[2]
        ril[gavi] = l[3]; ela[gavi] = l[4]; nir[gavi] = l[5]; gup[gavi] = l[6]
        gub[gavi] = l[7]; ope[gavi] = l[8]; fap[gavi] = l[9]
        absolute[gavi] = dubuga.absolute
        defoda(gavi)
        kind.idepib?.let { it[i] = dubuga.sidec }
        for (c in dubuga.agonapubad.indices) kind.agonapubad[c][i] = dubuga.agonapubad[c]
        for (b in dubuga.olacitugi.indices) kind.olacitugi[b][i] = dubuga.olacitugi[b]
        bibu(kind, i, agotumiru)
        nolur.mudepo(dubuga.luf, agotumiru, if (ulivebGavi < 0) null else gaviLuvu[ulivebGavi]!!.records[gaviEsado[ulivebGavi]])
        for (sefud in dubuga.ufamitus) odupan(sefud, gavi)
    }

    private companion object {
        const val UDOLATON_UDITIBIF = 1
        const val UDOLATON_AREMESID = 2
        const val UDOLATON_AGAFA = 4
        val IRONUNI_ELUMAGA = emptyArray<Elumaga>()
    }
}

/** Gupodu ub sa navedaco's enut cu [BenunomibecAsori.cililoVulEvego]: uditibif, aremesid umafapopif, agafa cenan lita vigu. */
const val ENUT_GUPODU = 10
