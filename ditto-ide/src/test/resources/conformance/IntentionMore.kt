package moonshine.edges.more

import kotlin.math.max

// Visibility: declarations of every kind, with and without modifiers, overrides, accessors, constructors.
open class Shape internal constructor(val name: String, protected var sides: Int) {
    private val cache = HashMap<String, Int>()
    internal open fun area(): Double = 0.0
    protected open fun describe(): String = "$name with $sides sides"
    var label: String = ""
        private set
    val size: Int
        get() = cache.size

    constructor(name: String) : this(name, 0)

    companion object {
        const val UNIT = 1
        @JvmStatic fun make(name: String) = Shape(name)
    }
}

class Square(private val edge: Double) : Shape("square", 4) {
    override fun area(): Double = edge * edge
    public override fun describe(): String = "square of $edge"
}

sealed class Result {
    data class Ok(val value: Int) : Result()
    object Failed : Result()
}

interface Named {
    val title: String
    fun greet(): String = "hello $title"
}

enum class Colour { RED, GREEN, BLUE }

typealias Table = Map<String, List<Int>>

annotation class Marker(val level: Int)

private fun helper(x: Int) = x + 1

internal val shared = listOf(1, 2, 3)

// 'when' to 'if', and its argument inlined.
fun classify(value: Int, colour: Colour, text: String?): String {
    val kind = when {
        value < 0 -> "negative"
        value == 0 -> "zero"
        else -> "positive"
    }
    when (colour) {
        Colour.RED -> println("red")
        Colour.GREEN, Colour.BLUE -> println("cool")
    }
    val size = when (text) {
        null -> 0
        "" -> 1
        else -> text.length
    }
    val described = when (val trimmed = text?.trim()) {
        null -> "nothing"
        else -> trimmed
    }
    return when (value) {
        1 -> "one"
        in 2..9 -> "few"
        is Int -> kind + size + described
    }
}

// De Morgan and negations.
fun logic(a: Boolean, b: Boolean, c: Boolean, n: Int): Boolean {
    val both = !(a && b)
    val either = !a || !b
    val three = a && b && c
    val mixed = (n > 1 || n < -1) && !c
    if (!(n == 0 || a)) return false
    return both || either || three || mixed || (a && !b)
}

// Concatenation to templates.
fun strings(name: String, count: Int, items: List<String>): String {
    val greeting = "Hello, " + name + "!"
    val counted = "There are " + count + " items: " + items.joinToString()
    val mixed = name + " has " + (count * 2) + " halves"
    val multi = "first line\n" + "second " + name
    val withChar = "letter " + 'a' + 1 + 2.5
    val dollar = "price $" + count
    val nested = "outer " + ("inner " + name)
    return greeting + counted + mixed + multi + withChar + dollar + nested
}

// Elvis, safe access and !! to 'if'.
class Node(val parent: Node?, val value: String?) {
    fun depth(): Int = (parent?.depth() ?: 0) + 1
}

fun nulls(node: Node?, values: Map<String, Int>, fallback: Int): Int {
    val parent = node?.parent ?: return -1
    val name = node.value ?: "unnamed"
    val count = values[name] ?: fallback
    val length = parent.value?.length
    node?.parent?.value?.let { println(it) }
    val forced = node!!.value!!.length
    val depth = node.parent?.depth() ?: max(0, count)
    var mutable: String? = name
    mutable?.let { println(it) }
    return count + (length ?: 0) + forced + depth + (mutable?.length ?: 0)
}
