package ditto.ide.python

import ditto.ide.BlockRun
import ditto.ide.BlockValue
import ditto.ide.Disk
import ditto.ide.RunStop
import ditto.ide.code.findProgram
import ditto.ide.code.startsPrograms
import ditto.ide.ioDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Python's blocks run by the machine's Python, where it has one: what they print, give and draw, how they fail and stop. */
class PythonRunnerTest {
    private val here = startsPrograms && (findProgram("python3") ?: findProgram("python")) != null

    private fun run(vararg blocks: String, stop: RunStop = RunStop()): List<BlockRun> = PythonRunner.run(blocks.toList(), stop, null)

    private fun text(run: BlockRun): String? {
        assertNull(run.error?.message)
        return (run.value as? BlockValue.Text)?.text
    }

    private fun table(run: BlockRun): List<List<String>> {
        assertNull(run.error?.message)
        return (run.value as BlockValue.Table).let { listOf(it.columns) + it.rows }
    }

    @Test
    fun blocksAreOneProgramAndEachSaysWhatItDid() {
        if (!here) return
        val runs = run("import sys, os\nname = 'Zoë €'\nprint('one', name)", "print('err', file=sys.stderr)\nsys.stdout.write('no line end')\nsys.stdout.flush()\nos.system('echo program')\nname", "None", "len(name);", "len(name)  # why", "'''text\nof two'''")
        assertEquals("one Zoë €\n", runs[0].output)
        assertNull(runs[0].value)
        assertEquals("err\nno line endprogram\n", runs[1].output, "all that is written, in its order")
        assertEquals(listOf("Zoë €", null, null, "5", "text\nof two"), runs.drop(1).map(::text))
    }

    @Test
    fun aBlockThatFailsSaysWhereAndEndsTheRun() {
        if (!here) return
        val raised = run("def f(x):\n    return 1 / x", "print('before')\n\nf(0)", "print('never')")
        assertEquals(2, raised.size)
        assertEquals("before\n", raised[1].output)
        assertEquals("ZeroDivisionError: division by zero", raised[1].error?.message)
        assertEquals(3, raised[1].error?.line, "its own line, not the function's")
        val syntax = run("print('one')", "x = 1\ny = = 2")
        assertEquals("one\n", syntax[0].output, "what stands above it ran")
        assertEquals("SyntaxError: invalid syntax", syntax[1].error?.message)
        assertEquals(2, syntax[1].error?.line)
        assertEquals("It ended the program: exit(3)", run("import sys\nsys.exit(3)").single().error?.message)
        assertEquals("Python ended before the block did (exit code 7)", run("import os\nos._exit(7)").single().error?.message)
        assertTrue("EOFError" in run("input('Name? ')").single().error!!.message, "there is nobody to ask")
    }

    @Test
    fun anEndlessBlockStopsWithWhatItPrintedAndItsLine() {
        if (!here) return
        for (code in listOf("print('going')\nwhile True:\n    pass", "import time\nprint('going')\ntime.sleep(600)")) {
            val stop = RunStop()
            CoroutineScope(ioDispatcher).launch {
                delay(1.seconds)
                stop.stop()
            }
            val since = TimeSource.Monotonic.markNow()
            val run = run("1", code, stop = stop).last()
            assertEquals("Stopped", run.error?.message)
            assertEquals("going\n", run.output)
            assertTrue(run.error?.line in 2..3)
            assertTrue(since.elapsedNow() < 20.seconds)
        }
        val much = run("while True:\n    print('x' * 100000)").single()
        assertEquals("Stopped: it printed more than 16 MB", much.error?.message)
    }

    @Test
    fun aValueShowsAsWhatItIs() {
        if (!here) return
        val classes = "from dataclasses import dataclass\nfrom collections import namedtuple\n@dataclass\nclass Cost:\n    what: str\n    each: float\n    note: str = None\nPoint = namedtuple('Point', 'x y')"
        val runs = run(
            classes,
            "[Cost('Train', 549), Cost('Hostel', 0.1 + 0.2, 'two nights')]",
            "[Point(1, 2), Point(3, 4)]",
            "[{'a': 1, 'b': None}, {'b': 2.5, 'a': 3}]",
            "{'Oslo': 1, 'Bergen': [1, 2]}",
            "[1, 2, 3]",
            "[Point(1, 2), 3]",
            "[{'a': 1}, {'b': 2}]",
            "markdown('**bold**')",
            "Cost('Train', 1)",
            "[]",
        )
        assertEquals(listOf(listOf("what", "each", "note"), listOf("Train", "549", ""), listOf("Hostel", "0.3", "two nights")), table(runs[1]))
        assertEquals(listOf(listOf("x", "y"), listOf("1", "2"), listOf("3", "4")), table(runs[2]))
        assertEquals(listOf(listOf("a", "b"), listOf("1", ""), listOf("3", "2.5")), table(runs[3]))
        assertEquals(listOf(listOf("Key", "Value"), listOf("Oslo", "1"), listOf("Bergen", "[1, 2]")), table(runs[4]))
        assertEquals("[1, 2, 3]", text(runs[5]))
        assertEquals("[Point(x=1, y=2), 3]", text(runs[6]))
        assertEquals("[{'a': 1}, {'b': 2}]", text(runs[7]))
        assertEquals("**bold**", (runs[8].value as BlockValue.Markdown).text)
        assertEquals("Cost(what='Train', each=1, note=None)", text(runs[9]))
        assertEquals("[]", text(runs[10]))
    }

    @Test
    fun aPictureIsThatAndSoAreTheFiguresLeftOpen() {
        if (!here) return
        // What the program asks of Matplotlib, by a stand-in: a machine need not have it.
        val plots = """
            import sys, types
            class Figure:
                def __init__(self, n): self.n = n
                def savefig(self, out, format, bbox_inches): out.write(b'png' + bytes([self.n]))
            plot = types.ModuleType('matplotlib.pyplot')
            open_ = []
            plot.figure = lambda n=None: Figure(n)
            plot.get_fignums = lambda: list(open_)
            plot.close = lambda what: open_.clear()
            Line = type('Line', (), {'__module__': 'matplotlib.lines'})
            sys.modules['matplotlib.pyplot'] = plot
            class Photo:
                def _repr_png_(self): return b'photo'
        """.trimIndent()
        val runs = run(plots, "open_[:] = [1, 2]\n[Line()]", "'after'", "Photo()", "open_[:] = [3]\n1 / 0")
        assertNull(runs[1].value, "what a call that draws gives is not shown beside the picture")
        assertEquals(listOf("image/png", "image/png"), runs[1].pictures.map { it.mimeType })
        assertContentEquals("png".encodeToByteArray() + 2, runs[1].pictures[1].bytes)
        assertEquals(0, runs[2].pictures.size)
        assertContentEquals("photo".encodeToByteArray(), runs[3].pictures.single().bytes)
        assertEquals(1, runs[4].pictures.size, "one drawn before it failed shows")
    }

    @Test
    fun itRunsInItsDocumentsDirectoryWithTheEnvironmentThere() {
        if (!here) return
        val directory = assertNotNull(PythonRunner.commands(null).firstOrNull()).let { Disk.home }
        val run = PythonRunner.run(listOf("import os\nos.path.samefile(os.getcwd(), os.path.expanduser('~'))"), RunStop(), directory).single()
        assertEquals("True", text(run))
    }

    @Test
    fun theVariablesAreWhatTheProgramHeldAsItEnded() {
        if (!here) return
        fun held(vararg blocks: String) = run(*blocks).also { runs -> assertTrue(runs.dropLast(1).all { it.variables.isEmpty() }) }
            .flatMap { it.variables }.map { "${it.name}: ${it.type} = ${it.value}" }
        assertEquals(
            listOf("a: int = 3", "name: str = 'two\\nlines'", "all: list = [1, 2]", "none: NoneType = None"),
            held("import os\nfrom sys import path as _path\na = 1\nname = 'two\\nlines'\nall = [1, 2]\nnone = None\ndef f(): pass\nclass C: pass", "a = 3"),
        )
        assertEquals(listOf("a: int = 1"), held("a = 1\nb = a / 0\nc = 2"), "those there were where it failed")
        val long = held("all = list(range(100000))\ntext = 'a' * 5000")
        assertTrue(long[0].endsWith("18, 19, ...]"), long[0])
        assertTrue(long[1].length < 250, long[1])
        val loud = run("class Loud:\n    def __repr__(self):\n        print('heard')\n        return 'loud'\nit = Loud()\nprint('one')").single()
        assertEquals("one\n", loud.output, "what it takes to show one is no output")
        assertEquals("loud", loud.variables.single().value)
    }
}
