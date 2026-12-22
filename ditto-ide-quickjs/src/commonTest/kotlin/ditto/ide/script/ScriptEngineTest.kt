package ditto.ide.script

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScriptEngineTest {
    private fun pack(vararg modules: Pair<String, String>) = modules.joinToString("") { (name, text) -> "$name ${text.encodeToByteArray().size}\n$text" }.encodeToByteArray()

    @Test
    fun aModuleReadsAnotherAndItsPromiseIsWaitedOut() {
        val pack = pack(
            "words.js" to "export const hello = 'héllo';",
            "main.js" to "globalThis.greet = async (name) => { const { hello } = await import('words.js'); return `\${hello}, \${name} 😀`; };",
        )
        ScriptEngine(pack).use { engine ->
            assertEquals("héllo, wörld 😀", engine.call("main.js", "greet", "wörld", 5000))
            assertEquals("héllo,  😀", engine.call("main.js", "greet", "", 5000))
        }
    }

    @Test
    fun anErrorIsTheScriptsOwnAndTheEngineGoesOn() {
        ScriptEngine(pack("main.js" to "let n = 0; globalThis.run = (text) => { n++; if (text === 'bad') throw new Error('no such thing'); return `\${n}`; };")).use { engine ->
            val thrown = assertFailsWith<ScriptException> { engine.call("main.js", "run", "bad", 5000) }
            assertTrue("no such thing" in thrown.message!!, thrown.message)
            assertFalse(thrown.timedOut)
            assertEquals("2", engine.call("main.js", "run", "good", 5000))
        }
    }

    @Test
    fun aMissingModuleIsAnError() {
        ScriptEngine(pack("main.js" to "import 'gone.js';")).use { engine ->
            assertTrue("gone.js" in assertFailsWith<ScriptException> { engine.call("main.js", "run", "", 5000) }.message!!)
        }
    }

    @Test
    fun aScriptThatNeverEndsIsStopped() {
        ScriptEngine(pack("main.js" to "globalThis.run = (text) => { while (text === 'on'); return 'off'; };")).use { engine ->
            assertTrue(assertFailsWith<ScriptException> { engine.call("main.js", "run", "on", 50) }.timedOut)
            assertEquals("off", engine.call("main.js", "run", "", 50))
        }
    }

    @Test
    fun aScriptsStackAndMemoryAreLimited() {
        val pack = pack("main.js" to "globalThis.run = (text) => { if (text === 'deep') { const f = () => 1 + f(); return f(); } const all = []; for (;;) all.push(new Array(1000000).fill(1)); };")
        ScriptEngine(pack).use { engine ->
            assertFalse(assertFailsWith<ScriptException> { engine.call("main.js", "run", "deep", 20000) }.timedOut)
            assertFalse(assertFailsWith<ScriptException> { engine.call("main.js", "run", "big", 20000) }.timedOut)
        }
    }
}
