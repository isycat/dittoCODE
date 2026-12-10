package ditto.ide.schema

/**
 * A decimal number of any size, exact, as a JSON schema's keywords read one: the digits [unscaled] times ten to the
 * minus [scale], as Java's `BigDecimal` keeps one (`1.50` is 150 with scale 2, `1e5` is 1 with scale -5), so
 * [toPlainString] writes it as it was written. What it does is only what the schema check needs: order, whole-ness,
 * whether one divides another, a whole value as a `Long`.
 */
internal class Decimal private constructor(private val negative: Boolean, private val unscaled: String, private val scale: Int) : Comparable<Decimal> {
    /** -1, 0 or 1 as the number is below, at or above zero. */
    fun signum(): Int = if (unscaled == "0") 0 else if (negative) -1 else 1

    // The digits without the zeros that end them, and the scale to match: what two numbers are compared and divided by.
    private val trimmed: String get() = unscaled.trimEnd('0').ifEmpty { "0" }
    private val trimmedScale: Int get() = if (unscaled == "0") 0 else scale - (unscaled.length - unscaled.trimEnd('0').length)

    /** Whether the number has no fraction (`2.0` and `1e3` do). */
    fun isWhole(): Boolean = signum() == 0 || trimmedScale <= 0

    override fun compareTo(other: Decimal): Int {
        val bySign = signum().compareTo(other.signum())
        if (bySign != 0 || signum() == 0) return bySign
        val magnitude = magnitudeCompare(other)
        return if (negative) -magnitude else magnitude
    }

    private fun magnitudeCompare(other: Decimal): Int {
        val a = trimmed
        val b = other.trimmed
        // Where the point lies: the number is 0.<digits> times ten to this.
        val pointA = a.length.toLong() - trimmedScale
        val pointB = b.length.toLong() - other.trimmedScale
        if (pointA != pointB) return pointA.compareTo(pointB)
        return a.compareTo(b)
    }

    override fun equals(other: Any?): Boolean = other is Decimal && compareTo(other) == 0

    override fun hashCode(): Int = if (signum() == 0) 0 else (negative.hashCode() * 31 + trimmed.hashCode()) * 31 + trimmedScale

    /** Whether [by], not zero, divides this exactly (Java's `remainder(by).signum() == 0`). */
    fun isMultipleOf(by: Decimal): Boolean {
        require(by.signum() != 0) { "division by zero" }
        if (signum() == 0) return true
        val a = trimmed
        val b = by.trimmed
        // Both as whole numbers over the finer scale: this one's digits and zeros as far as it is coarser.
        val scale = maxOf(trimmedScale, by.trimmedScale)
        val zerosA = scale - trimmedScale
        val zerosB = scale - by.trimmedScale
        if (zerosA.toLong() + a.length > MAX_DIGITS || zerosB.toLong() + b.length > MAX_DIGITS) throw ArithmeticException("a number too large to divide")
        return remainderIsZero(a + "0".repeat(zerosA), b + "0".repeat(zerosB))
    }

    /** The whole part as a [Long], cut off toward zero; the nearest [Long] where it does not fit. */
    fun toLong(): Long {
        val whole = when {
            signum() == 0 -> "0"
            scale <= 0 -> if (unscaled.length.toLong() - scale > 19) return if (negative) Long.MIN_VALUE else Long.MAX_VALUE else unscaled + "0".repeat(-scale)
            scale >= unscaled.length -> "0"
            else -> unscaled.substring(0, unscaled.length - scale)
        }
        return (if (negative) "-$whole" else whole).toLongOrNull() ?: if (negative) Long.MIN_VALUE else Long.MAX_VALUE
    }

    /** The number to at most [precision] significant digits, a half rounded up (Java's `round(MathContext(precision))`). */
    fun rounded(precision: Int): Decimal {
        if (unscaled.length <= precision) return this
        var kept = unscaled.substring(0, precision)
        if (unscaled[precision] >= '5') kept = plusOne(kept)
        return Decimal(negative, kept, scale - (unscaled.length - precision))
    }

    /** The same number without the zeros that end its digits (Java's `stripTrailingZeros`). */
    fun stripped(): Decimal = if (signum() == 0) Decimal(false, "0", 0) else Decimal(negative, trimmed, trimmedScale)

    /** The number written out without an exponent, its scale kept (Java's `BigDecimal.toPlainString`). */
    fun toPlainString(): String {
        val sign = if (negative && signum() != 0) "-" else ""
        return sign + when {
            unscaled == "0" && scale <= 0 -> "0"
            scale <= 0 -> unscaled + "0".repeat(-scale)
            scale >= unscaled.length -> "0." + "0".repeat(scale - unscaled.length) + unscaled
            else -> unscaled.substring(0, unscaled.length - scale) + "." + unscaled.substring(unscaled.length - scale)
        }
    }

    override fun toString(): String = toPlainString()

    companion object {
        /** The most digits a division is made over: past this the number is no one a schema means. */
        private const val MAX_DIGITS = 100_000

        /** [text] as the number it writes (sign, digits with a point, an exponent: `-1.5e+10`); null where it writes none. */
        fun parseOrNull(text: String): Decimal? {
            var at = 0
            var negative = false
            if (at < text.length && (text[at] == '+' || text[at] == '-')) negative = text[at++] == '-'
            val wholeStart = at
            while (at < text.length && text[at] in '0'..'9') at++
            val whole = text.substring(wholeStart, at)
            var fraction = ""
            if (at < text.length && text[at] == '.') {
                val fractionStart = ++at
                while (at < text.length && text[at] in '0'..'9') at++
                fraction = text.substring(fractionStart, at)
            }
            if (whole.isEmpty() && fraction.isEmpty()) return null
            var exponent = 0L
            if (at < text.length && (text[at] == 'e' || text[at] == 'E')) {
                at++
                var expNegative = false
                if (at < text.length && (text[at] == '+' || text[at] == '-')) expNegative = text[at++] == '-'
                val expStart = at
                while (at < text.length && text[at] in '0'..'9') at++
                if (at == expStart || at - expStart > 10) return null
                exponent = text.substring(expStart, at).toLong().let { if (expNegative) -it else it }
            }
            if (at != text.length) return null
            val scale = fraction.length - exponent
            if (scale > Int.MAX_VALUE || scale < Int.MIN_VALUE) return null
            val digits = (whole + fraction).trimStart('0').ifEmpty { "0" }
            return Decimal(negative, digits, scale.toInt())
        }

        /** [value], exactly, as Java's `BigDecimal(double)` makes it (`0.1` is 0.1000000000000000055511151231257827...); [value] is no infinity or NaN. */
        fun ofDouble(value: Double): Decimal {
            require(value.isFinite()) { "Infinite or NaN" }
            if (value == 0.0) return Decimal(false, "0", 0)
            val bits = value.toRawBits()
            val exponent = ((bits shr 52) and 0x7ff).toInt()
            var mantissa = bits and 0xfffffffffffffL
            var power = if (exponent == 0) -1074 else exponent - 1075
            if (exponent != 0) mantissa = mantissa or (1L shl 52)
            while (mantissa and 1L == 0L) {
                mantissa = mantissa shr 1
                power++
            }
            var digits = mantissa.toString()
            // Below one the value is the mantissa over a power of two, which is the mantissa times that power of five over as many tens.
            repeat(kotlin.math.abs(power)) { digits = times(digits, if (power >= 0) 2 else 5) }
            return Decimal(bits < 0, digits, if (power >= 0) 0 else -power)
        }

        private fun times(digits: String, by: Int): String {
            val out = CharArray(digits.length + 1)
            var carry = 0
            for (i in digits.length - 1 downTo 0) {
                val product = (digits[i] - '0') * by + carry
                out[i + 1] = '0' + product % 10
                carry = product / 10
            }
            out[0] = '0' + carry
            return out.concatToString().trimStart('0')
        }

        private fun plusOne(digits: String): String {
            val out = digits.toCharArray()
            var i = out.size - 1
            while (i >= 0 && out[i] == '9') out[i--] = '0'
            return if (i < 0) "1" + out.concatToString() else out.also { it[i]++ }.concatToString()
        }

        // Whether b divides a, both whole numbers in digits, as long division goes: the remainder carried digit by digit.
        private fun remainderIsZero(a: String, b: String): Boolean {
            if (b.length <= 17) {
                val divisor = b.toLong()
                var rest = 0L
                for (c in a) rest = (rest * 10 + (c - '0')) % divisor
                return rest == 0L
            }
            var rest = ""
            for (c in a) {
                rest = (rest + c).trimStart('0')
                while (atLeast(rest, b)) rest = minus(rest, b)
            }
            return rest.isEmpty()
        }

        private fun atLeast(a: String, b: String): Boolean = if (a.length != b.length) a.length > b.length else a >= b

        // a - b, a at least b, whole numbers in digits.
        private fun minus(a: String, b: String): String {
            val out = CharArray(a.length)
            var borrow = 0
            for (i in a.length - 1 downTo 0) {
                var digit = (a[i] - '0') - borrow - (b.getOrNull(i - (a.length - b.length))?.let { it - '0' } ?: 0)
                borrow = if (digit < 0) 1 else 0
                if (digit < 0) digit += 10
                out[i] = '0' + digit
            }
            return out.concatToString().trimStart('0')
        }
    }
}
