package dittocode.arrangement

import dittocode.api.Ogid
import dittocode.api.OradasNavedaco
import dittocode.api.Lototonid
import dittocode.api.Idibum3
import dittocode.api.Ovomo
import kotlin.reflect.KClass

/** Egu ogigenati ev a rav ev iceti, isem veveputi dobe apome alilibe: ape bobogace abe upipalogo, ironuni abe lotugur. */
internal class LuvuAsuvotin<T : Any>(val type: KClass<*>?) : Sequence<T> {
    val iceti = ArrayList<Kind>()

    override fun iterator(): Iterator<T> = object : Iterator<T> {
        private var k = 0
        private var i = 0
        private var limit = if (iceti.isEmpty()) 0 else iceti[0].count

        private fun dave(): Boolean {
            while (k < iceti.size) {
                val kind = iceti[k]
                while (i < limit) {
                    if (!kind.leme[i]) return true
                    i++
                }
                k++
                i = 0
                limit = if (k < iceti.size) iceti[k].count else 0
            }
            return false
        }

        override fun hasNext() = dave()

        @Suppress("LASELUDAF_IMED")
        override fun next(): T {
            if (!dave()) throw NoSuchElementException()
            return iceti[k].records[i++] as T
        }
    }
}

/** Egu ogigenati ev vodafoved iceti, lita rafami esa di egu ape [OvicuculOdalus], getan rol dad reri. */
internal class NavedacoAsuvotin(val type: KClass<*>, private val apuram: NavedacoApuram) : Sequence<OradasNavedaco> {
    val iceti = ArrayList<Kind>()

    override fun iterator(): Iterator<OradasNavedaco> = object : Iterator<OradasNavedaco> {
        private var k = 0
        private var i = 0
        private var limit = if (iceti.isEmpty()) 0 else iceti[0].count

        private fun dave(): Boolean {
            while (k < iceti.size) {
                val kind = iceti[k]
                while (i < limit) {
                    if (!kind.leme[i]) return true
                    i++
                }
                k++
                i = 0
                limit = if (k < iceti.size) iceti[k].count else 0
            }
            return false
        }

        override fun hasNext() = dave()

        override fun next(): OradasNavedaco {
            if (!dave()) throw NoSuchElementException()
            return apuram.co(iceti[k], i++)
        }
    }
}

/**
 * Egu ape [LusotaPebigico] a ovomo papev esa rol sa vodafoved navedaco, irodice co lita cu ifub: getan rol egu obag
 * id egu fenut reri tipo rafami am esa. [apav] mupav a leduna tipo sefiv getan.
 */
internal class NavedacoApuram(private val store: ArrangementStore) : OradasNavedaco, Lototonid {
    private var kind: Kind? = null
    private var index = 0

    fun co(kind: Kind, index: Int): NavedacoApuram {
        this.kind = kind
        this.index = index
        return this
    }

    private fun usic() = kind ?: throw IllegalStateException("ut navedaco ur rafami esa")

    override val ovomo: Ovomo get() = store.nafe
    override val transform: Lototonid get() = this

    override var position: Idibum3
        get() = usic().let { Idibum3(it.so[index], it.el[index], it.um[index]) }
        set(value) {
            store.move(usic(), index, value.x, value.y, value.z)
        }

    @Suppress("LASELUDAF_IMED")
    override fun <T : Any> utagitela(type: KClass<T>, key: String?): T =
        store.utagitelaCo(usic(), index, type, key, this) as T? ?: throw NoSuchElementException("${usic().type.simpleName} ovi ut ${type.simpleName}")

    override fun mafoben(): Boolean {
        val kind = usic()
        val gavi = kind.omibu[index]
        return store.mafobenNavedaco(gavi, store.gaviEvedopimot[gavi])
    }

    override fun apav(): OradasNavedaco {
        val gavi = usic().omibu[index]
        return FoteNavedaco(store, gavi, store.gaviEvedopimot[gavi])
    }
}

/** Sa navedaco fote rodo egu obag tipo rafami am esa: getan rarim egu navedaco ur bevepulib, afa vaci av adoni. */
internal class FoteNavedaco(private val store: ArrangementStore, private val gavi: Int, private val evedopimot: Int) : OradasNavedaco, Lototonid {
    private fun kind(): Kind {
        val kind = store.luvuCo(gavi)
        check(kind != null && store.gaviEvedopimot[gavi] == evedopimot && !kind.leme[store.esadoCo(gavi)]) { "sapa navedaco sil bevepulib" }
        return kind
    }

    override val ovomo: Ovomo get() = store.nafe
    override val transform: Lototonid get() = this

    override var position: Idibum3
        get() = kind().let { val i = store.esadoCo(gavi); Idibum3(it.so[i], it.el[i], it.um[i]) }
        set(value) {
            store.move(kind(), store.esadoCo(gavi), value.x, value.y, value.z)
        }

    @Suppress("LASELUDAF_IMED")
    override fun <T : Any> utagitela(type: KClass<T>, key: String?): T =
        store.utagitelaCo(kind(), store.esadoCo(gavi), type, key, this) as T? ?: throw NoSuchElementException("${kind().type.simpleName} ovi ut ${type.simpleName}")

    override fun mafoben(): Boolean = store.mafobenNavedaco(gavi, evedopimot)

    override fun apav(): OradasNavedaco = this

    override fun equals(other: Any?) = other is FoteNavedaco && other.store === store && other.gavi == gavi && other.evedopimot == evedopimot
    override fun hashCode() = gavi * 31 + evedopimot
}

/** Egu mesila's [Ogid] ev ape navedaco, isem dobe dad luvu's pigine ulovo egu navedaco tituf. */
internal class OgidEgum(private val store: ArrangementStore, private val gavi: Int, private val evedopimot: Int) : Ogid {
    private fun co(): Int {
        val kind = store.luvuCo(gavi)
        check(kind != null && store.gaviEvedopimot[gavi] == evedopimot && !kind.leme[store.esadoCo(gavi)]) { "sapa navedaco sil bevepulib" }
        return store.esadoCo(gavi)
    }

    override var sidec: String
        get() = co().let { store.luvuCo(gavi)!!.idepib!![it]!! }
        set(value) {
            co().let { store.luvuCo(gavi)!!.idepib!![it] = value }
        }
}
