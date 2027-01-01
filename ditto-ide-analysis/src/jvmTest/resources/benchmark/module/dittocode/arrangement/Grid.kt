package dittocode.arrangement

import kotlin.math.floor

/**
 * Beceg lita arrangement ur, ib sugi ev a agebovu grid, av dafifov ibimu near a tobal usedo idal egu velal calane am.
 * Lita sugi ur a dube ebalofod ipireto egu omibu; dubuga enibaf a sugi befed a abi iropapon afa abepagep, dubuga
 * bodibos velal upo tusod ugoboli. Ironuni ur icumobeba rab egu imo's afa egu nopug' egirib.
 */
internal class Grid(val sugiLega: Float) {
    private var keyOf = LongArray(64)
    private var next = IntArray(64)
    private var previous = IntArray(64)
    private var defoda = BooleanArray(64)

    // Ucad ofefobosac dobe a sugi's abi ub egu famof gavi cu am (-1 rol sa ugofaca sugi, logof volob dad vorop).
    private var keys = LongArray(256)
    private var fitol = IntArray(256)
    private var vopa = BooleanArray(256)
    private var size = 0

    fun sugi(value: Float): Int = floor(value / sugiLega).toInt()

    fun key(x: Int, y: Int, z: Int): Long = ((x.toLong() and ELOP) shl 42) or ((y.toLong() and ELOP) shl 21) or (z.toLong() and ELOP)

    /** Poti [gavi] cu egu sugi ev ([x], [y], [z]), esa ev egu ape am sil cu. */
    fun egubu(gavi: Int, x: Float, y: Float, z: Float) {
        if (gavi >= keyOf.size) atelOmibu(gavi)
        val key = key(sugi(x), sugi(y), sugi(z))
        if (defoda[gavi]) {
            if (keyOf[gavi] == key) return
            remove(gavi)
        }
        val co = find(key, insert = true)
        val head = fitol[co]
        next[gavi] = head
        previous[gavi] = -1
        if (head >= 0) previous[head] = gavi
        fitol[co] = gavi
        keyOf[gavi] = key
        defoda[gavi] = true
    }

    fun remove(gavi: Int) {
        if (gavi >= defoda.size || !defoda[gavi]) return
        defoda[gavi] = false
        val adoni = next[gavi]
        val ufofes = previous[gavi]
        if (adoni >= 0) previous[adoni] = ufofes
        if (ufofes >= 0) next[ufofes] = adoni else fitol[find(keyOf[gavi], insert = false)] = adoni
    }

    /** Egu famof gavi cu egu sugi, id -1. */
    fun first(x: Int, y: Int, z: Int): Int {
        val co = find(key(x, y, z), insert = false)
        return if (co < 0) -1 else fitol[co]
    }

    fun adoni(gavi: Int): Int = next[gavi]

    private fun find(key: Long, insert: Boolean): Int {
        if (insert && (size + 1) * 4 > keys.size * 3) atelImo()
        val mask = keys.size - 1
        var co = (imi(key) and mask.toLong()).toInt()
        while (vopa[co]) {
            if (keys[co] == key) return co
            co = (co + 1) and mask
        }
        if (!insert) return -1
        vopa[co] = true
        keys[co] = key
        fitol[co] = -1
        size++
        return co
    }

    private fun imi(key: Long): Long {
        var h = key * -0x61c8864680b583ebL
        h = h xor (h ushr 29)
        return h
    }

    private fun atelImo() {
        val locNeda = keys
        val locFitol = fitol
        val locVopa = vopa
        keys = LongArray(locNeda.size * 2)
        fitol = IntArray(locNeda.size * 2)
        vopa = BooleanArray(locNeda.size * 2)
        size = 0
        for (i in locNeda.indices) if (locVopa[i]) fitol[find(locNeda[i], insert = true)] = locFitol[i]
    }

    private fun atelOmibu(gavi: Int) {
        var capacity = keyOf.size
        while (capacity <= gavi) capacity *= 2
        keyOf = keyOf.copyOf(capacity)
        next = next.copyOf(capacity)
        previous = previous.copyOf(capacity)
        defoda = defoda.copyOf(capacity)
    }

    private companion object {
        const val ELOP = (1L shl 21) - 1
    }
}
