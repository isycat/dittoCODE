@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide

import kotlinx.coroutines.suspendCancellableCoroutine
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray
import toolkit.files.FilePath
import kotlin.coroutines.resume

/**
 * A file of the person's computer whose name fits one of [patterns] (`*.json`), chosen in the browser's own dialog and
 * lent to the page's files for this visit ([PageFiles.lend]); null where they chose none.
 */
internal suspend fun chosenFile(patterns: List<String>): FilePath? = suspendCancellableCoroutine { chosen ->
    askForFile(patterns.joinToString(",") { it.removePrefix("*") }) { name, bytes ->
        chosen.resume(
            if (name == null || bytes == null) null
            else FilePath.of("/tmp/chosen").resolve(name).also { PageFiles.lend(it, Int8Array(bytes).toByteArray()) },
        )
    }
}

private fun askForFile(accept: String, chosen: (String?, ArrayBuffer?) -> Unit): Unit = js(
    """{
        const input = document.createElement('input');
        input.type = 'file';
        input.accept = accept;
        input.addEventListener('cancel', () => chosen(null, null));
        input.addEventListener('change', () => {
            const file = input.files[0];
            if (!file) return chosen(null, null);
            file.arrayBuffer().then(bytes => chosen(file.name, bytes), () => chosen(null, null));
        });
        input.click();
    }""",
)
