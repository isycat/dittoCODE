package moonshine.composition

import kotlin.math.floor

/**
 * Where each composition is, by cell of a uniform grid, so finding those near a point reads only the cells around it.
 * Each cell is a list threaded through the slots; moving within a cell costs a key computed and compared, moving
 * between cells two links changed. Nothing is allocated but the map's and the lists' growth.
 */
internal class Grid(val cellSize: Float) {
    private var keyOf = LongArray(64)
    private var next = IntArray(64)
    private var previous = IntArray(64)
    private var placed = BooleanArray(64)

    // Open addressing from a cell's key to the first slot in it (-1 for an emptied cell, which keeps its entry).
    private var keys = LongArray(256)
    private var heads = IntArray(256)
    private var used = BooleanArray(256)
    private var size = 0

    fun cell(value: Float): Int = floor(value / cellSize).toInt()

    fun key(x: Int, y: Int, z: Int): Long = ((x.toLong() and MASK) shl 42) or ((y.toLong() and MASK) shl 21) or (z.toLong() and MASK)

    /** Puts [slot] in the cell of ([x], [y], [z]), out of the one it was in. */
    fun place(slot: Int, x: Float, y: Float, z: Float) {
        if (slot >= keyOf.size) growSlots(slot)
        val key = key(cell(x), cell(y), cell(z))
        if (placed[slot]) {
            if (keyOf[slot] == key) return
            remove(slot)
        }
        val at = find(key, insert = true)
        val head = heads[at]
        next[slot] = head
        previous[slot] = -1
        if (head >= 0) previous[head] = slot
        heads[at] = slot
        keyOf[slot] = key
        placed[slot] = true
    }

    fun remove(slot: Int) {
        if (slot >= placed.size || !placed[slot]) return
        placed[slot] = false
        val after = next[slot]
        val before = previous[slot]
        if (after >= 0) previous[after] = before
        if (before >= 0) next[before] = after else heads[find(keyOf[slot], insert = false)] = after
    }

    /** The first slot in the cell, or -1. */
    fun first(x: Int, y: Int, z: Int): Int {
        val at = find(key(x, y, z), insert = false)
        return if (at < 0) -1 else heads[at]
    }

    fun after(slot: Int): Int = next[slot]

    private fun find(key: Long, insert: Boolean): Int {
        if (insert && (size + 1) * 4 > keys.size * 3) growMap()
        val mask = keys.size - 1
        var at = (mix(key) and mask.toLong()).toInt()
        while (used[at]) {
            if (keys[at] == key) return at
            at = (at + 1) and mask
        }
        if (!insert) return -1
        used[at] = true
        keys[at] = key
        heads[at] = -1
        size++
        return at
    }

    private fun mix(key: Long): Long {
        var h = key * -0x61c8864680b583ebL
        h = h xor (h ushr 29)
        return h
    }

    private fun growMap() {
        val oldKeys = keys
        val oldHeads = heads
        val oldUsed = used
        keys = LongArray(oldKeys.size * 2)
        heads = IntArray(oldKeys.size * 2)
        used = BooleanArray(oldKeys.size * 2)
        size = 0
        for (i in oldKeys.indices) if (oldUsed[i]) heads[find(oldKeys[i], insert = true)] = oldHeads[i]
    }

    private fun growSlots(slot: Int) {
        var capacity = keyOf.size
        while (capacity <= slot) capacity *= 2
        keyOf = keyOf.copyOf(capacity)
        next = next.copyOf(capacity)
        previous = previous.copyOf(capacity)
        placed = placed.copyOf(capacity)
    }

    private companion object {
        const val MASK = (1L shl 21) - 1
    }
}
