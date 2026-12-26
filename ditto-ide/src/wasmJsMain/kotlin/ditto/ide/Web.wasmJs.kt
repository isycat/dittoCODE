@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide

import kotlinx.coroutines.suspendCancellableCoroutine
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray
import kotlin.coroutines.resume

internal actual suspend fun readWeb(url: String, timeoutMillis: Int): ByteArray? = suspendCancellableCoroutine { answer ->
    fetchBytes(url, timeoutMillis) { bytes -> if (answer.isActive) answer.resume(bytes?.let { Int8Array(it).toByteArray() }) }
}

private fun fetchBytes(url: String, timeoutMillis: Int, answered: (ArrayBuffer?) -> Unit): Unit = js(
    """{
        fetch(url, { signal: AbortSignal.timeout(timeoutMillis), credentials: 'omit', referrerPolicy: 'no-referrer' })
            .then(answer => answer.status === 200 ? answer.arrayBuffer() : null)
            .catch(() => null)
            .then(bytes => answered(bytes));
    }""",
)
