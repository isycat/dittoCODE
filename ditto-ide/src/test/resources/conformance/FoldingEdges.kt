/*
 * A file header, a block comment first in the file:
 * IntelliJ folds it, collapsed as the file opens.
 */
package edges.folding

import java.nio.file.Path
import kotlin.math.max
import kotlin.math.min

/**
 * KDoc over a class: folded to its first line.
 *
 * @property name what it is called
 */
@Suppress(
    "UNUSED_PARAMETER",
    "unused",
)
class Shapes(
    val name: String,
    val sides: Int,
) {
    // region Sizes
    val small = listOf(
        1,
        2,
    )
    val one = listOf(1)
    // endregion

    /** One line of KDoc. */
    fun area(width: Int, height: Int): Int {
        val a = width * height
        return max(a, 0)
    }

    fun perimeter(width: Int, height: Int) =
        2 * (width + height)

    fun clamp(value: Int) = min(
        value,
        10,
    )

    fun describe(kind: Int): String = when (kind) {
        0 -> "none"
        1 -> "one"
        else -> "many"
    }

    val text = """
        A raw string
        over lines
    """.trimIndent()

    val empty = """

        after a blank line
    """

    fun walk(paths: List<Path>) {
        paths.forEach { path ->
            println(path)
        }
        paths.map { it.toString() }
        run {
        }
    }

    /* A block comment
       over two lines. */
    inner class Inner {
        fun nothing() {}
    }

    object Nested {
        val x = 1
    }

    companion object {
        const val LIMIT = 4
    }
}

enum class Mode {
    ON,
    OFF,
}

// A line comment
// and another, which IntelliJ leaves unfolded.
fun top() {
    if (true) {
        println()
    } else {
        println()
    }
    for (i in 0 until 2) {
        println(i)
    }
    try {
        println()
    } catch (e: Exception) {
        println(e)
    }
}

// <editor-fold desc="Old style region">
val old = 1
// </editor-fold>
