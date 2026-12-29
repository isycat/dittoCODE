@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.code

import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray

internal actual val systemClipboard: CodeClipboard = BrowserClipboard

/**
 * The clipboard as a page may see it. The browser shows it to a page only with its own paste, right after the key was
 * pressed, or after asking the person; so the key that pastes is held back until the browser's paste has said what the
 * clipboard holds ([hearPastes]), and then goes on its way. A menu's Paste asks with [read].
 */
private object BrowserClipboard : CodeClipboard {
    private var held: String? = null
    private var image: ClipboardImage? = null

    override var text: String?
        get() = held
        set(value) {
            held = value
            image = null
            if (value != null) writeClipboard(value)
        }

    init {
        hearPastes(::holds)
    }

    override val asked: Boolean get() = true

    override fun hasImage(): Boolean = image != null

    override fun image(): ClipboardImage? = image

    override fun read(then: () -> Unit) = readClipboard(::holds, then)

    // What the browser says is there now.
    private fun holds(text: String?, type: String?, bytes: ArrayBuffer?) {
        held = text
        image = if (type != null && bytes != null) ClipboardImage(type, Int8Array(bytes).toByteArray()) else null
    }
}

/**
 * Tells [holds] what each paste of the browser's holds, before the key that pastes reaches the program. A picture counts
 * only where there is no text. A key whose paste the browser doesn't give goes on after a moment, with what was known.
 */
private fun hearPastes(holds: (String?, String?, ArrayBuffer?) -> Unit): Unit = js(
    """{
        let held = null;
        const go = () => {
            const key = held;
            if (!key) return;
            held = null;
            clearTimeout(key.timer);
            const e = key.event;
            key.target.dispatchEvent(new KeyboardEvent('keydown', {
                key: e.key, code: e.code, keyCode: e.keyCode, which: e.which, location: e.location, repeat: e.repeat,
                ctrlKey: e.ctrlKey, shiftKey: e.shiftKey, altKey: e.altKey, metaKey: e.metaKey,
                bubbles: true, cancelable: true, composed: true, view: window,
            }));
        };
        window.addEventListener('keydown', e => {
            if (!e.isTrusted) return;
            go();
            const paste = (e.ctrlKey || e.metaKey) && !e.altKey && e.code !== 'Insert' && e.key.toLowerCase() === 'v';
            const insert = e.shiftKey && !e.ctrlKey && !e.altKey && !e.metaKey && e.key === 'Insert';
            if (!paste && !insert) return;
            e.stopImmediatePropagation();
            held = { event: e, target: e.composedPath()[0], timer: setTimeout(go, 300) };
        }, { capture: true });
        window.addEventListener('paste', e => {
            const data = e.clipboardData;
            if (!data) return;
            const text = data.getData('text/plain');
            const file = text ? null : [...data.files].find(f => f.type.startsWith('image/'));
            if (file) {
                file.arrayBuffer().then(bytes => { holds(null, file.type, bytes); go(); }, go);
            } else {
                holds(text || null, null, null);
                // After the field that hears this paste itself, if it is one.
                setTimeout(go, 0);
            }
        }, { capture: true });
    }""",
)

/** Asks the browser for the clipboard, which may ask the person, and runs [then] whatever the answer. */
private fun readClipboard(holds: (String?, String?, ArrayBuffer?) -> Unit, then: () -> Unit): Unit = js(
    """{
        const board = navigator.clipboard;
        const read = async () => {
            if (!board) return;
            if (!board.read) return holds((await board.readText()) || null, null, null);
            for (const item of await board.read()) {
                if (item.types.includes('text/plain')) {
                    return holds(await (await item.getType('text/plain')).text(), null, null);
                }
                const type = item.types.find(t => t.startsWith('image/'));
                if (type) return holds(null, type, await (await item.getType(type)).arrayBuffer());
            }
            holds(null, null, null);
        };
        read().catch(() => {}).then(() => then());
    }""",
)

private fun writeClipboard(text: String): Unit = js("{ navigator.clipboard?.writeText(text)?.catch(() => {}); }")
