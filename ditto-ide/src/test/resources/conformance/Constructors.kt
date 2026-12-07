package moonshine.edges.constructors

/** Pieces, each made by the enum's constructor. */
enum class Piece(
    /** How wide it is. */
    val width: Int,
    vararg val cells: Int,
) {
    I(4, 0, 1, 2, 3),
    O(2, 0, 1),
    T(3, 1, 0, 1, 2) {
        override fun toString() = "tee"
    };

    val size: Int get() = cells.size
}

enum class Plain { A, B }

enum class Coloured(val rgb: Int) {
    RED(0xFF0000),
    GREEN(0x00FF00),
}

open class Shape(val name: String) {
    constructor(name: String, sides: Int) : this(name)
}

class Square(side: Int) : Shape("square", 4) {
    val area = side * side
}

class Box private constructor(val inside: Shape) {
    companion object {
        fun of(shape: Shape) = Box(shape)
    }
}

fun make(): List<Any> = listOf(Shape("a"), Shape("b", 3), Square(2), Box.of(Square(1)), Piece.I, Coloured.RED, Plain.A)
