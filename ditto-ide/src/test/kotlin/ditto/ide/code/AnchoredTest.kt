package ditto.ide.code

import kotlin.random.Random
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Things placed in the text move with every edit as each would alone ([TextChange.map] of its ends), go where the edit
 * says they went with it, and are found on the lines asked for as a pass over them all would find them: thousands of
 * random edits, checked after each against that model.
 */
class AnchoredTest {
    private data class Thing(val start: Place, val end: Place, val name: Int)

    @Test
    fun thingsMoveWithEveryEditAsEachWouldAlone() {
        val random = Random(11)
        repeat(4) { round ->
            val buffer = TextBuffer(List(300) { "y".repeat(random.nextInt(0, 40)) }.joinToString("\n"))
            fun place() = random.nextInt(buffer.lineCount).let { line -> Place(line, random.nextInt(buffer.lineLength(line) + 1)) }
            var model = List(400) { name ->
                val a = place()
                // Most on one line, as problems and hints are; some across a few.
                val b = if (random.nextInt(5) == 0) place() else Place(a.line, (a.column + random.nextInt(6)).coerceAtMost(buffer.lineLength(a.line)))
                Thing(minOf(a, b), maxOf(a, b), name)
            }.sortedBy { it.start }
            val anchored = Anchored.of(model, { it.start }, { it.end }) { thing, start, end -> thing.copy(start = start, end = end) }
            repeat(600) { step ->
                val from = place()
                val to = if (random.nextInt(3) == 0) maxOf(from, place().let { if (it.line - from.line > 5) from else it }) else from
                val inserted = listOf("", "\n", "ab\ncd\n", "y", "yyy")[random.nextInt(5)]
                val change = buffer.replace(from, to, if (from == to && inserted.isEmpty()) "z" else inserted)
                // Those whose end the edit took away go with it, as a usage count whose name went does.
                val goes = { end: Place -> change.removed.isNotEmpty() && change.start < end && change.oldEnd > end }
                anchored.edited(change) { _, _, end -> goes(end) }
                model = model.filter { !goes(it.end) }.map { it.copy(start = change.map(it.start), end = maxOf(change.map(it.start), change.map(it.end))) }
                val what = "round $round step $step after $change"
                assertEquals(model.size, anchored.size, "$what: how many")
                assertEquals(model.sortedWith(compareBy<Thing> { it.start }.thenBy { it.name }), anchored.toList().sortedWith(compareBy<Thing> { it.start }.thenBy { it.name }), "$what: all")
                val first = random.nextInt(buffer.lineCount)
                val last = (first + random.nextInt(30)).coerceAtMost(buffer.lineCount - 1)
                assertEquals(model.filter { it.start.line <= last && it.end.line >= first }.map { it.name }.toSet(), anchored.on(first, last).map { it.name }.toSet(), "$what: on lines $first to $last")
                for (line in first..last) assertEquals(model.filter { it.start.line == line }.map { it.name }.toSet(), anchored.startingOn(line).map { it.name }.toSet(), "$what: starting on $line")
                assertEquals(model.map { it.start.line }.distinct().sorted(), anchored.lines().toList(), "$what: lines")
            }
        }
    }
}
