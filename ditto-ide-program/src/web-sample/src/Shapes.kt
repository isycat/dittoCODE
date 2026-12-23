package hello

sealed interface Shape {
    val name: String
}

data class Circle(val radius: Double) : Shape {
    override val name get() = "circle"
}

data class Box(val width: Double, val height: Double) : Shape {
    override val name get() = "box"
}

fun area(shape: Shape): Double = when (shape) {
    is Circle -> Math.PI * shape.radius * shape.radius
    is Box -> shape.width * shape.height
}
