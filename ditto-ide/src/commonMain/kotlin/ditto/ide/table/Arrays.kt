package ditto.ide.table

/** Where an [IntArray] sorted ascending holds [key] between [from] and [to]: its index, or `-(insertion point) - 1` where it holds none (Java's `Arrays.binarySearch`). */
internal fun IntArray.search(key: Int, from: Int, to: Int): Int {
    var low = from
    var high = to - 1
    while (low <= high) {
        val middle = (low + high) ushr 1
        val value = this[middle]
        when {
            value < key -> low = middle + 1
            value > key -> high = middle - 1
            else -> return middle
        }
    }
    return -(low + 1)
}

/** Where a [LongArray] sorted ascending holds [key]: its index, or `-(insertion point) - 1` where it holds none (Java's `Arrays.binarySearch`). */
internal fun LongArray.search(key: Long): Int {
    var low = 0
    var high = size - 1
    while (low <= high) {
        val middle = (low + high) ushr 1
        val value = this[middle]
        when {
            value < key -> low = middle + 1
            value > key -> high = middle - 1
            else -> return middle
        }
    }
    return -(low + 1)
}
