package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.assertEquals

/** The actions of two files asked for at the same moment: each is about its own caret. */
class BracesTogetherTest {
    @Test
    fun eachFileIsAskedAtItsOwnCaret() {
        val threads = Executors.newFixedThreadPool(2)
        try {
            val asked = listOf("if" to "fun f(n: Int): Int = if (n <= 0) §0 else 1", "else" to "fun f(n: Int): Int = if (n <= 0) 0 else §1").map { (branch, marked) ->
                threads.submit(Callable { IntentionRun.offered(marked, times = 3000).filter { it.startsWith("Add braces to '") }.distinct() to branch })
            }
            for (answer in asked) answer.get().let { (offered, branch) -> assertEquals(listOf("Add braces to '$branch' statement"), offered) }
        } finally {
            threads.shutdownNow()
        }
    }
}
