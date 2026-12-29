package ditto.ide.library

import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCodec
import ditto.ide.AnalysisMessages
import ditto.ide.GradleAsksCodec
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.gradle.AskedGradle
import ditto.ide.gradle.GradleRunFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What the analysis library answers its program, by the code it is compiled from. */
class AnalysisServerTest {
    @BeforeTest
    @AfterTest
    fun asStarted() = NeedsJava.forget()

    private fun call(codec: ServiceCodec<*>, method: Int, id: Long, version: Int = codec.version, request: MessageWriter.() -> Unit = {}) =
        AnalysisMessages.reply(AnalysisServer.call(AnalysisMessages.call(AnalysisMessages.Call(id, codec.id, version, method, MessageWriter().apply(request).toBytes()))))

    /** What [ask] makes of [codec]'s service, with the library's messages between. */
    private suspend fun <S : Any, T> asked(codec: ServiceCodec<S>, ask: suspend (S) -> T): T =
        ask(codec.client { method, request -> assertIs<AnalysisMessages.Answer>(AnalysisMessages.reply(AnalysisServer.call(AnalysisMessages.call(AnalysisMessages.Call(1, codec.id, codec.version, method, request))))).bytes })

    /** The program asks it for these and Java for any other, so neither is asked for what it has not. */
    @Test
    fun itAnswersWhatTheProgramAsksOfIt() =
        assertEquals((AnalysisMessages.services + GradleAsksCodec).map { it.id }.toSet(), AnalysisAnswers.names)

    @Test
    fun kotlinIsFolded() = runBlocking {
        val text = "import a.A\nimport b.B\n\nfun f() {\n    g()\n}\n"
        val folded = asked(LanguageFoldingCodec) { it.regions("kotlin", text) }.map { text.substring(it.start, it.end) }
        assertTrue(folded.any { "a.A" in it && "b.B" in it }, "$folded")
    }

    /** Whatever was asked, once the project was found to need a class that was not compiled in. */
    @Test
    fun aPluginThatCannotBeLoadedNeedsJava() {
        NeedsJava.say("the plugin a.jar")
        NeedsJava.say("another")
        assertEquals("the plugin a.jar", assertIs<AnalysisMessages.NeedsJava>(call(LanguageFoldingCodec, 0, 5) { string("kotlin"); string("") }).why)
    }

    @Test
    fun aCallOfAnotherVersionFails() {
        val failure = assertIs<AnalysisMessages.Failure>(call(LanguageFoldingCodec, 0, 2, version = LanguageFoldingCodec.version + 1))
        assertTrue(LanguageFoldingCodec.id in failure.message, failure.message)
    }

    /** A cancel can overtake the call it is for, which then never waits. */
    @Test
    fun aCallIsCancelledWhileItWaitsAndBeforeItStarts() = runBlocking {
        AnalysisServer.cancel(3)
        assertIs<AnalysisMessages.Failure>(withTimeout(10_000) { async(Dispatchers.IO) { call(GradleAsksCodec, 0, 3) }.await() })
        val waiting = async(Dispatchers.IO) { call(GradleAsksCodec, 0, 4) }
        kotlinx.coroutines.delay(200)
        assertTrue(waiting.isActive, "it waits for a run")
        AnalysisServer.cancel(4)
        assertIs<AnalysisMessages.Failure>(withTimeout(10_000) { waiting.await() })
        Unit
    }

    /** A run of Gradle is asked of the program, and why it failed there is why it failed here. */
    @Test
    fun aFailedRunOfGradleSaysWhy() = runBlocking {
        val read = async(Dispatchers.IO) { assertFailsWith<GradleRunFailure> { AskedGradle.read(Path.of("no build")) { true } } }
        async(Dispatchers.IO) {
            val run = AskedGradle.asks.next()
            AskedGradle.asks.answered(run.id, ByteArray(0), "there is no Java")
        }.await()
        assertEquals("there is no Java", withTimeout(10_000) { read.await() }.message)
    }

    /** Releasing compiler environments notifies the release hook so idle native heap collection wakes up. */
    @Test
    fun releasingEnvironmentsNotifiesReleaseHook() = runBlocking {
        val before = ditto.ide.code.kotlin.KotlinColouring.onReleased
        val notified = kotlinx.coroutines.CompletableDeferred<Unit>()
        try {
            ditto.ide.code.kotlin.KotlinColouring.onReleased = { notified.complete(Unit) }
            val file = Path.of("ReleaseHookTest.kt")
            val doc = ditto.ide.code.kotlin.KotlinFollow.newDocument()
            ditto.ide.code.kotlin.KotlinColouring.colour(doc, file, "fun releaseHookTest() = 1\n", null, emptyMap())
            ditto.ide.code.kotlin.KotlinColouring.forget(doc)
            ditto.ide.code.kotlin.KotlinColouring.release()
            withTimeout(10_000) { notified.await() }
            assertEquals(0, ditto.ide.code.kotlin.KotlinColouring.environments())
        } finally {
            ditto.ide.code.kotlin.KotlinColouring.onReleased = before
        }
    }
}
