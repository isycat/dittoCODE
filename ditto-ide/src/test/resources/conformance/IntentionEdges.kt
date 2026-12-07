package edges

enum class Mode { ON, OFF }

open class Shapes {
    /** The area. */
    fun area(): Int = 1

    // The kind.
    fun kind() = "shape"

    @Deprecated("old")
    fun old() {}

    @Suppress("unused") fun annotated() {}

    final fun closed() {}

    internal final fun internalClosed() {}

    fun locals() {
        val x = 1
        fun local() {}
        local()
        println(x)
    }
}

fun commented(): Int {
    // why
    return 1
}

fun commentedUnit() { /* todo */ }

fun trailing(): Int {
    return 1 // one
}

fun lineInEmpty() {
    // nothing
}

fun sameLine(): Int { /* c */ return 2 }

fun commentBefore() // note
{
    println()
}

fun tight(){}

fun multiline(x: Int): String {
    return when (x) {
        1 -> "one"
        else -> "many"
    }
}

fun oneLine(x: Int): Int {
    return x + 1
}

fun twoLines(x: Int): Int {
    return x +
        1
}

fun nested(xs: List<String>): List<Int> {
    return xs.mapNotNull { if (it.isEmpty()) return@mapNotNull null else it.length }
}

fun objectReturn(): Runnable {
    return object : Runnable { override fun run() { return } }
}

fun noElse(x: Int) {
    when { x > 0 -> println("p") }
}

fun intWhen(x: Int) {
    when (x) { 1 -> println("one") }
}

fun enumWhen(m: Mode) {
    when (m) {
        Mode.ON -> println("on")
        Mode.OFF -> println("off")
    }
}

fun nullableNothing(s: String?) {
    s?.let { throw IllegalStateException(it) }
}

fun unitReturn() {
    return println()
}

var counter: Any = 0
    get(): Any = "s"

val parenthesized: Any = (counter.hashCode())
val parenthesizedConstant: Int = (1 + 2)
val negative: Int = -1
val branches: Int = if (counter == 0) { 1 } else { 2 }
val firstOf: (List<Int>) -> Int = List<Int>::first

fun flags(raw: String, maybe: Boolean?) {
    val ok = raw == """
        a
    """
    val nullable = maybe
    if (maybe == true) println(ok)
    println(listOf(1).filter { it > 0 } + nullable.hashCode())
}

fun split() {
    val `my val` = 1
    val `in` = 2
    val `plain` = 3
    val pair = Regex("a").toPattern() to Charsets.UTF_8
    println(`my val` + `in` + plain + pair.hashCode())
}
