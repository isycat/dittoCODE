package ditto.ide.code

/** How many code points the characters from [from] to [to] hold, a surrogate pair as one (Java's `String.codePointCount`). */
internal fun CharSequence.codePointsIn(from: Int, to: Int): Int {
    var count = 0
    var at = from
    while (at < to) {
        at += if (this[at].isHighSurrogate() && at + 1 < to && this[at + 1].isLowSurrogate()) 2 else 1
        count++
    }
    return count
}

/** The index [by] code points on from [index], back where [by] is negative (Java's `String.offsetByCodePoints`). */
internal fun CharSequence.stepCodePoints(index: Int, by: Int): Int {
    var at = index
    if (by >= 0) {
        repeat(by) { at += if (this[at].isHighSurrogate() && at + 1 < length && this[at + 1].isLowSurrogate()) 2 else 1 }
    } else {
        repeat(-by) { at -= if (this[at - 1].isLowSurrogate() && at - 2 >= 0 && this[at - 2].isHighSurrogate()) 2 else 1 }
    }
    return at
}
