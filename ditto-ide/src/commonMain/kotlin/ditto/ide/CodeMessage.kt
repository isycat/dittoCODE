package ditto.ide

import com.isycat.compose.ditto.Tone
import ditto.ide.code.CodeEditor
import toolkit.text.loc

/**
 * What the code documents tell the person, for their host to show as its window's notice ([CodeHost.tell]): one sentence,
 * [about] it in smaller words where there is more to say, and how bad it is ([tone]); over the window that shows [document],
 * where it is of one.
 */
class CodeMessage(val text: String, val tone: Tone, val document: CodeDocument? = null, val about: String = "") {
    /** Whether it may go by itself: it says what was done, or that there was nothing to do, not that something went wrong. */
    val goes: Boolean get() = tone == Tone.Good || tone == Tone.Quiet
}

/** Tells the person [text], of [document] where it is of one, which the log keeps ([logged]): as an error with its [failure], a warning where something is wrong, else as it is. */
fun CodeDocuments.tell(text: String, tone: Tone, document: CodeDocument? = null, failure: Throwable? = null, logged: String = text): CodeMessage {
    when {
        failure != null -> log.error(logged, failure)
        tone == Tone.Warning || tone == Tone.Failed -> log.warning(logged)
        else -> log.info(logged)
    }
    return CodeMessage(text, tone, document).also { host.tell(it) }
}

/** [tell]s what [says] says of [document] by its name, over which it shows; the log, which is of every file, by its path. */
internal fun CodeDocuments.tellOf(document: CodeDocument, tone: Tone, failure: Throwable? = null, says: (String) -> String): CodeMessage =
    tell(says(document.name), tone, document, failure, logged = says(document.path))

/** Tells the person that [what] in [document] failed; the log also has the kind of [failure]. */
internal fun CodeDocuments.tellFailed(what: String, document: CodeDocument, failure: Throwable) {
    log.error("$what in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
    host.tell(CodeMessage("{what} in {file} failed".loc("what" to what, "file" to document.name), Tone.Failed, document, failure.message.orEmpty()))
}

/** Tells the person what came of something asked for at [editor]'s caret, where it is said if the host shows no notices. */
fun CodeDocuments.tellAt(editor: CodeEditor, text: String, tone: Tone) {
    if (!host.tell(CodeMessage(text, tone, documents.firstOrNull { it.editor === editor }))) editor.hint = text
}

/**
 * Tells the person that [oldName] is now [newName] in [files] files, where that is all of them ([whole]); the log alone says
 * it of the one it was typed in, where it shows by itself, and where something was left, which is told instead.
 */
internal fun CodeDocuments.tellRenamed(oldName: String, newName: String, files: Int, document: CodeDocument, whole: Boolean) {
    val text = "Renamed {old} to {new} in {count} file".loc(files, "Renamed {old} to {new} in {count} files", "old" to oldName, "new" to newName)
    if (whole && files > 1) tell(text, Tone.Good, document) else log.info(text)
}
