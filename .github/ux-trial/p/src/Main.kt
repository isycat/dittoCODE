package hello

class Circle(val r: Double)

/** The area. */
fun area(c: Circle): Double = c.r * c.r

fun main() {
    val shapes = listOf(Circle(1.5), Circle(2.0))
    val largest = shapes.maxBy { area(it) }
    println(largest)
}
