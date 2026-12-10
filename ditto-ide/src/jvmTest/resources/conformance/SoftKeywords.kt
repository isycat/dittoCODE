@file:JvmName("SoftKeywords")

package conformance

import kotlin.math.max
import kotlin.properties.Delegates

public abstract class Base<out T>(protected open val value: T) {
    abstract fun read(): T
    internal open fun name(): String = "base"
}

data class Point(val x: Int, val y: Int)

enum class Colour { RED, GREEN }

annotation class Marker

sealed interface Shape

value class Metres(val amount: Double)

fun interface Action {
    fun run()
}

open class Holder private constructor(var count: Int) : Comparable<Holder> {
    constructor() : this(0)

    init {
        count = max(count, 0)
    }

    companion object {
        const val LIMIT = 10
        private val shared by lazy { Holder() }
    }

    var label: String = ""
        get() = field.trim()
        private set

    lateinit var later: String

    var observed: Int by Delegates.observable(0) { _, _, _ -> }

    override operator fun compareTo(other: Holder): Int = count - other.count

    inline fun <reified R> cast(value: Any): R? = value as? R

    infix fun with(other: Int): Int = count + other

    tailrec fun count(n: Int): Int = if (n <= 0) 0 else count(n - 1)

    suspend fun wait() {}

    fun <T> pick(first: T, second: T): T where T : Comparable<T> = if (first > second) first else second

    fun all(vararg values: Int): Int = values.sum()

    inline fun run(crossinline block: () -> Unit, noinline other: () -> Unit) {
        block()
        other()
    }

    fun safe(): Int = try {
        count
    } catch (failure: Exception) {
        0
    } finally {
        label = "done"
    }

    fun variance(list: List<out Number>, sink: MutableList<in Int>): Int = list.size + sink.size
}

external fun native(): Int

expect fun platform(): String

fun names(): List<String> {
    val open = 1
    val data = 2
    val value = open + data
    val by = value
    val get = by
    val set = get
    val import = set
    val private = import
    return listOf(open, data, value, by, get, set, import, private).map { it.toString() }
}
