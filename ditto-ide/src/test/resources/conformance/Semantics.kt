package conformance.semantics

import java.io.File
import kotlin.coroutines.suspendCoroutine
import kotlin.properties.Delegates

/** A marker for [Html]'s builders; see [Tag.text] and [unknownName]. */
@DslMarker
annotation class HtmlDsl

@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Note(val text: String, val level: Int = 0)

@HtmlDsl
open class Tag(val name: String) {
    val children = ArrayList<Tag>()
    fun text(value: String) = children.add(Tag(value))
    operator fun String.unaryPlus() = text(this)
}

class Html : Tag("html") {
    fun body(build: Body.() -> Unit) = children.add(Body().apply(build))
}

class Body : Tag("body") {
    fun p(build: Tag.() -> Unit) = children.add(Tag("p").apply(build))
}

fun html(build: Html.() -> Unit): Html = Html().apply(build)

typealias Names = List<String>

sealed interface Shape
data class Circle(val radius: Double) : Shape
data object Empty : Shape
abstract class Base(open val id: Int) : Shape
enum class Direction { NORTH, SOUTH }

object Registry {
    const val LIMIT = 4
    var count = 0
        private set
}

val topLevel: Int = 3
val computed: Int get() = topLevel * 2
var Shape.label: String
    get() = toString()
    set(value) { println(value) }

fun Shape.area(): Double = when (this) {
    is Circle -> radius * radius * Math.PI
    is Empty -> 0.0
    is Base -> id.toDouble()
}

class Counter {
    var value: Int = 0
        set(next) {
            field = next.coerceAtLeast(0)
        }
    var observed: Int by Delegates.observable(0) { _, old, new -> println(old + new) }
    operator fun invoke(step: Int): Int = value + step

    companion object {
        fun make() = Counter()
    }
}

@Deprecated("Use area()")
fun oldArea(shape: Shape): Double = shape.area()

@Note(text = "entry", level = 1)
suspend fun load(path: String): String = suspendCoroutine { continuation -> continuation.resumeWith(Result.success(path)) }

suspend fun run(block: suspend () -> Unit) {
    block()
    val work = suspend { load("a") }
    work()
}

fun <T : Comparable<T>> largest(items: List<T>): T? = items.maxOrNull()

fun <T> definitely(value: T & Any): T & Any = value

fun everything(input: Any?, names: Names, transform: (String) -> String) {
    val counter = Counter.make()
    val total = counter(2)
    var running = total
    running += Registry.LIMIT
    val (first, second) = Pair(names.firstOrNull(), names.lastOrNull())
    for (index in names.indices) running += index
    if (input is String) println(input.length)
    input as? String ?: return
    val file = File("a.txt")
    println(file.name + file.isFile + Integer.MAX_VALUE + System.getProperty("user.dir"))
    val builder = StringBuilder()
    builder.append(transform(first ?: "")).append(second!!)
    names.forEach { name ->
        if (name.isEmpty()) return@forEach
        println(name)
    }
    names.map { it.uppercase() }.filter(String::isNotBlank)
    outer@ for (a in 0 until 3) {
        for (b in a downTo 0 step 1) if (b == 1) break@outer
    }
    try {
        println(oldArea(Circle(radius = 1.0)) + Empty.area() + Direction.NORTH.ordinal)
    } catch (failure: IllegalStateException) {
        println(failure.message)
    }
    val shape: Shape = Circle(2.0)
    shape.label = "circle"
    println(shape.label + computed + Registry.count + largest(listOf(1, 2)))
    val page = html {
        body {
            p { +"text" }
            text("more")
        }
    }
    val unused = page.children.size as Int
    println(Shape::class.simpleName + unresolvedThing + definitely(1))
    val anonymous = object : Base(1) {
        override val id: Int get() = super.id + 1
    }
    println(anonymous.id)
}

class Holder<T>(private val value: T) {
    inner class Inner {
        fun outer(): T = this@Holder.value
    }
}
