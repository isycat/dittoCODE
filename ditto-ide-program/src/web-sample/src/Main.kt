package hello

fun main() {
    val shapes = listOf(Circle(1.5), Box(2.0, 4.0))
    for (shape in shapes) {
        println("${shape.name}: ${area(shape)}")
    }
    val largest = shapes.maxBy { area(it) }
    println("The largest is a ${largest.name}")
}
