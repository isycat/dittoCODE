@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.code.kotlin

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.JsString
import kotlin.js.Promise
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*

private fun installed(): Boolean = js("typeof globalThis.dittoK2Check === 'function'")
private fun checkInBrowser(text: String): Promise<JsString> = js("globalThis.dittoK2Check(text)")
private fun cancelCheck(reply: Promise<JsString>): Unit = js("reply.cancel()")

actual fun standaloneK2(): K2Diagnostics? {
    if (!installed()) return null
    return K2Diagnostics { files ->
        val request = buildJsonArray { files.forEach { add(it.text) } }.toString()
        val response = suspendCancellableCoroutine<String> { continuation ->
            val reply = checkInBrowser(request)
            continuation.invokeOnCancellation { cancelCheck(reply) }
            reply.then(
                onFulfilled = { continuation.resume(it.toString()); null },
                onRejected = { continuation.resumeWithException(IllegalStateException(it.toString())); null },
            )
        }
        Json.parseToJsonElement(response).jsonArray.map { item ->
            val d = item.jsonArray
            K2Diagnostic(d[0].jsonPrimitive.int, d[1].jsonPrimitive.content, d[2].jsonPrimitive.boolean,
                d[3].jsonPrimitive.int, d[4].jsonPrimitive.int, d[5].jsonPrimitive.content)
        }
    }
}
