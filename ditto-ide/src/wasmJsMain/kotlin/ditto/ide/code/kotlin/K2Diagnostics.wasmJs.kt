@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.code.kotlin

import ditto.ide.CodeOffer
import ditto.ide.CodeSymbolKind
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.JsString
import kotlin.js.Promise
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*

private fun installed(): Boolean = js("typeof globalThis.dittoK2 === 'function'")
private fun askInBrowser(request: String): Promise<JsString> = js("globalThis.dittoK2(request)")
private fun cancelRequest(reply: Promise<JsString>): Unit = js("reply.cancel()")

/** What the page's compiler (isycat/kotlin-compiler-multiplatform) answers [what] of [files] with; a failure is a string. */
private suspend fun ask(what: String, files: List<K2Source>, vararg numbers: Int): JsonArray {
    val request = buildJsonArray {
        add(what)
        addJsonArray { for (file in files) addJsonArray { add(file.path); add(file.text) } }
        numbers.forEach { add(it) }
    }.toString()
    val response = suspendCancellableCoroutine<String> { continuation ->
        val reply = askInBrowser(request)
        continuation.invokeOnCancellation { cancelRequest(reply) }
        reply.then(
            onFulfilled = { continuation.resume(it.toString()); null },
            onRejected = { continuation.resumeWithException(IllegalStateException(it.toString())); null },
        )
    }
    val answer = Json.parseToJsonElement(response)
    return answer as? JsonArray ?: error("The Kotlin compiler failed: ${answer.jsonPrimitive.content}")
}

private fun JsonArray.problems(): List<K2Diagnostic> = map { item ->
    val d = item.jsonArray
    K2Diagnostic(d[0].jsonPrimitive.int, d[1].jsonPrimitive.content, d[2].jsonPrimitive.boolean,
        d[3].jsonPrimitive.int, d[4].jsonPrimitive.int, d[5].jsonPrimitive.content)
}

private object BrowserAssistance : K2Assistance {
    override suspend fun check(files: List<K2Source>, file: Int) = ask("check", files, file).problems()

    override suspend fun complete(files: List<K2Source>, file: Int, start: Int, end: Int) = ask("complete", files, file, start, end).map { item ->
        val offer = item.jsonArray
        val kind = when (val name = offer[1].jsonPrimitive.content) {
            KotlinSymbolKind.ENUM_ENTRY.name -> CodeSymbolKind.PROPERTY
            else -> CodeSymbolKind.valueOf(name)
        }
        CodeOffer(offer[0].jsonPrimitive.content, kind, offer[2].jsonPrimitive.content, offer[3].jsonPrimitive.content, offer[4].jsonPrimitive.int)
    }

    override suspend fun describe(files: List<K2Source>, file: Int, offset: Int): String? =
        ask("describe", files, file, offset)[0].jsonPrimitive.contentOrNull
}

actual fun standaloneK2(): K2Diagnostics? {
    if (!installed()) return null
    return K2Diagnostics(BrowserAssistance) { files -> ask("check", files).problems() }
}
