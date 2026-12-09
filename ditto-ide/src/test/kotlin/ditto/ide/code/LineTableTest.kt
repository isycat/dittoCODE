package ditto.ide.code

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.random.Random
import kotlin.test.assertEquals

/** Per-line values in chunks: after any lines put in, taken out, set and cleared, each line holds what a plain list would. */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class LineTableTest {
    @Test
    fun valuesMoveWithTheirLinesAsAListsWould() {
        val random = Random(3)
        val table = LineTable(2)
        val model = ArrayList<Array<Any?>>()
        var next = 0
        repeat(3_000) { step ->
            when (random.nextInt(6)) {
                0, 1 -> {
                    val at = random.nextInt(model.size + 1)
                    val count = if (random.nextInt(20) == 0) random.nextInt(1, 12_000) else random.nextInt(1, 40)
                    table.insert(at, count)
                    repeat(count) { model.add(at, arrayOfNulls(2)) }
                }
                2 -> if (model.isNotEmpty()) {
                    val at = random.nextInt(model.size)
                    val count = minOf(model.size - at, if (random.nextInt(20) == 0) random.nextInt(1, 12_000) else random.nextInt(1, 40))
                    table.remove(at, count)
                    repeat(count) { model.removeAt(at) }
                }
                3, 4 -> if (model.isNotEmpty()) repeat(50) {
                    val line = random.nextInt(model.size)
                    val column = random.nextInt(2)
                    val value = if (random.nextInt(5) == 0) null else next++
                    table[column, line] = value
                    model[line][column] = value
                }
                5 -> if (model.isNotEmpty()) {
                    val from = random.nextInt(model.size)
                    val to = minOf(model.size, from + random.nextInt(1, 9_000))
                    table.clear(1, from, to)
                    for (line in from until to) model[line][1] = null
                }
            }
            assertEquals(model.size, table.size, "step $step")
            for (line in model.indices step maxOf(1, model.size / 500)) for (column in 0..1) assertEquals(model[line][column], table[column, line], "step $step, line $line")
        }
        for (line in model.indices) for (column in 0..1) assertEquals(model[line][column], table[column, line], "line $line")
        var lines = 0
        for (c in 0 until table.chunkCount) {
            assertEquals(lines, table.chunkFirst(c))
            lines += table.chunkSize(c)
        }
        assertEquals(model.size, lines)
    }
}
