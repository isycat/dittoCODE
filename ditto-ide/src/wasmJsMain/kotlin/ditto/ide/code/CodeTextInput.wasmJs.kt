@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.code

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.EditCommand
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.ImeOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextEditingScope
import androidx.compose.ui.text.input.TextEditorState
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.js.JsAny
import kotlin.js.JsString
import kotlin.js.Promise
import kotlin.js.js

internal actual fun Modifier.codeTextInput(
    bridge: CodeImeBridge,
    focused: Boolean,
    readOnly: Boolean,
    keyboardRequests: Int,
    focusedRectInRoot: () -> Rect?,
    fieldRectInRoot: () -> Rect?,
): Modifier = this then CodeTextInputElement(bridge, focused, readOnly, keyboardRequests, focusedRectInRoot, fieldRectInRoot)

private class CodeTextInputElement(
    val bridge: CodeImeBridge,
    val focused: Boolean,
    val readOnly: Boolean,
    val keyboardRequests: Int,
    val focusedRectInRoot: () -> Rect?,
    val fieldRectInRoot: () -> Rect?,
) : ModifierNodeElement<CodeTextInputNode>() {
    override fun create(): CodeTextInputNode =
        CodeTextInputNode(bridge, focused, readOnly, keyboardRequests, focusedRectInRoot, fieldRectInRoot)

    override fun update(node: CodeTextInputNode) {
        node.update(bridge, focused, readOnly, keyboardRequests, focusedRectInRoot, fieldRectInRoot)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "codeTextInput"
    }

    override fun equals(other: Any?): Boolean = other is CodeTextInputElement &&
        bridge === other.bridge &&
        focused == other.focused &&
        readOnly == other.readOnly &&
        keyboardRequests == other.keyboardRequests

    override fun hashCode(): Int {
        var r = bridge.hashCode()
        r = 31 * r + focused.hashCode()
        r = 31 * r + readOnly.hashCode()
        r = 31 * r + keyboardRequests
        return r
    }
}

/** How many frames after its last change a text is the browser's. */
private const val SETTLED_AFTER = 4

private class CodeTextInputNode(
    private var bridge: CodeImeBridge,
    private var focused: Boolean,
    private var readOnly: Boolean,
    private var keyboardRequests: Int,
    private var focusedRectInRoot: () -> Rect?,
    private var fieldRectInRoot: () -> Rect?,
) : Modifier.Node(), PlatformTextInputModifierNode {
    private var sessionJob: Job? = null
    private var domGuards: JsAny? = null

    override fun onAttach() {
        domGuards = installEditorDomGuards { focused }
        syncSession(restart = false)
    }

    override fun onDetach() {
        domGuards?.let(::removeEditorDomGuards)
        domGuards = null
        stopSession()
    }

    fun update(
        bridge: CodeImeBridge,
        focused: Boolean,
        readOnly: Boolean,
        keyboardRequests: Int,
        focusedRectInRoot: () -> Rect?,
        fieldRectInRoot: () -> Rect?,
    ) {
        val bridgeChanged = this.bridge !== bridge
        val keyboardRequested = keyboardRequests != this.keyboardRequests && keyboardRequests > 0
        this.bridge = bridge
        this.focused = focused
        this.readOnly = readOnly
        this.keyboardRequests = keyboardRequests
        this.focusedRectInRoot = focusedRectInRoot
        this.fieldRectInRoot = fieldRectInRoot
        syncSession(restart = bridgeChanged || keyboardRequested)
    }

    private fun stopSession() {
        sessionJob?.cancel()
        sessionJob = null
        bridge.clearComposition()
    }

    private fun syncSession(restart: Boolean) {
        if (!isAttached || !focused || readOnly) {
            stopSession()
            return
        }
        if (sessionJob?.isActive == true && !restart) return
        stopSession()
        val currentBridge = bridge
        sessionJob = coroutineScope.launch {
            var settled = currentBridge.editor.revision
            currentBridge.isTextSettled = { currentBridge.editor.revision == settled }
            // A text is the browser's some frames after its last change: one sets it, the next hears the browser's caret again.
            launch {
                snapshotFlow { currentBridge.editor.revision }.collectLatest { revision ->
                    repeat(SETTLED_AFTER) { withFrameNanos {} }
                    settled = revision
                }
            }
            establishTextInputSession {
                val request = object : PlatformTextInputMethodRequest {
                    override val value: () -> TextFieldValue = { currentBridge.textFieldValue() }

                    override val state: TextEditorState = object : TextEditorState {
                        override val text: String get() = currentBridge.textFieldValue().text
                        override val selection: TextRange get() = currentBridge.textFieldValue().selection
                        override val composition: TextRange? get() = currentBridge.textFieldValue().composition
                        override val length: Int get() = text.length
                        override fun get(index: Int): Char = text[index]
                        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
                            text.subSequence(startIndex, endIndex)
                    }

                    override val imeOptions: ImeOptions = ImeOptions(
                        singleLine = false,
                        capitalization = KeyboardCapitalization.None,
                        autoCorrect = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Default,
                    )

                    override val onEditCommand: (List<EditCommand>) -> Unit = { commands ->
                        currentBridge.applyCommands(commands)
                    }

                    override val onImeAction: ((ImeAction) -> Unit)? = null

                    override val textLayoutResult: () -> TextLayoutResult? = { null }

                    override val focusedRectInRoot: () -> Rect? = { this@CodeTextInputNode.focusedRectInRoot() }

                    override val textFieldRectInRoot: () -> Rect? = { this@CodeTextInputNode.fieldRectInRoot() }

                    override val textClippingRectInRoot: () -> Rect? = { this@CodeTextInputNode.fieldRectInRoot() }

                    override val unclippedTextOffsetInRoot: () -> Offset? = {
                        this@CodeTextInputNode.fieldRectInRoot()?.topLeft
                    }

                    override val editText: (block: TextEditingScope.() -> Unit) -> Unit = {}

                    override val editorToken: Any = currentBridge.editor
                }
                startInputMethod(request)
            }
        }
    }
}

private fun installEditorDomGuards(isFocused: () -> Boolean): JsAny? = js(
    """(function(isFocused) {
        if (typeof window === 'undefined') return null;
        var onMouseDown = function(e) {
            if (e.button === 1) {
                e.preventDefault();
            }
        };
        var onKeyDown = function(e) {
            if (!isFocused() || e.isComposing) return;
            var k = e.key;
            var mod = e.ctrlKey || e.metaKey;
            var nav = k === 'Home' || k === 'End' || k === 'PageUp' || k === 'PageDown' ||
                k === 'ArrowUp' || k === 'ArrowDown' || k === 'ArrowLeft' || k === 'ArrowRight' ||
                k === 'Escape' || k === 'Tab' || k === 'Delete' || k === 'Insert';
            var lower = typeof k === 'string' ? k.toLowerCase() : '';
            var shortcut = mod && !e.altKey && (
                lower === 'z' || lower === 'y' || lower === 'a' || lower === 'd' ||
                lower === 'f' || lower === 'h' || lower === 's' || lower === '/' ||
                k === ' ' || k === 'Enter' || k === 'Backspace' || k === 'Delete' ||
                k === '[' || k === ']'
            );
            if (nav || shortcut) {
                e.preventDefault();
            }
        };
        window.addEventListener('mousedown', onMouseDown, { capture: true });
        window.addEventListener('keydown', onKeyDown, { capture: true });
        return { onMouseDown: onMouseDown, onKeyDown: onKeyDown };
    })(isFocused)""",
)

private fun removeEditorDomGuards(handle: JsAny): Unit = js(
    """{
        if (typeof window !== 'undefined' && handle) {
            window.removeEventListener('mousedown', handle.onMouseDown, { capture: true });
            window.removeEventListener('keydown', handle.onKeyDown, { capture: true });
        }
    }""",
)

private fun browserWriteClipboard(text: String): Unit = js(
    """{
        try {
            if (typeof navigator !== 'undefined' && navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(text).catch(function() {});
            }
        } catch (e) {}
    }""",
)

private fun browserReadClipboardPromise(): Promise<JsString>? = js(
    """(function() {
        try {
            if (typeof navigator !== 'undefined' && navigator.clipboard && navigator.clipboard.readText) {
                return navigator.clipboard.readText();
            }
        } catch (e) {}
        return null;
    })()""",
)

internal fun writeBrowserClipboard(text: String) = browserWriteClipboard(text)

internal actual fun pasteFromPlatformClipboard(editor: CodeEditor, onDone: () -> Unit) {
    val promise = browserReadClipboardPromise()
    if (promise == null) {
        CodeActions.paste(editor)
        onDone()
        return
    }
    promise.then(
        onFulfilled = { jsStr ->
            val str = jsStr.toString()
            if (str.isNotEmpty()) {
                editor.clipboard.text = str
            }
            CodeActions.paste(editor)
            onDone()
            null
        },
        onRejected = {
            CodeActions.paste(editor)
            onDone()
            null
        },
    )
}
