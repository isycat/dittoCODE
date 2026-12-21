package ditto.ide.code

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect

internal actual fun Modifier.codeTextInput(
    bridge: CodeImeBridge,
    focused: Boolean,
    readOnly: Boolean,
    keyboardRequests: Int,
    focusedRectInRoot: () -> Rect?,
    fieldRectInRoot: () -> Rect?,
): Modifier = this

internal actual fun pasteFromPlatformClipboard(editor: CodeEditor, onDone: () -> Unit) {
    CodeActions.paste(editor)
    onDone()
}
