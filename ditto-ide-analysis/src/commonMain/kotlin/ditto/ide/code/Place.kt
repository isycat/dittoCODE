package ditto.ide.code

import kotlin.jvm.JvmInline

/**
 * A place in text: its [line] and the [column] within it, both from 0, the column counted in UTF-16 units as Kotlin's
 * strings are. Places compare in reading order. Packed in one Long, so carets and spans cost nothing to make.
 */
@JvmInline
value class Place(private val packed: Long) : Comparable<Place> {
    constructor(line: Int, column: Int) : this((line.toLong() shl 32) or (column.toLong() and 0xFFFF_FFFFL))

    val line: Int get() = (packed ushr 32).toInt()
    val column: Int get() = packed.toInt()

    override fun compareTo(other: Place): Int = packed.compareTo(other.packed)

    override fun toString(): String = "${line + 1}:${column + 1}"

    companion object {
        val START = Place(0, 0)
    }
}
