package ditto.ide

import com.isycat.compose.ditto.Tone
import ditto.ide.code.CodeEditor

/**
 * What the code documents tell the person, for their host to show as its window's notice ([CodeHost.tell]): one sentence,
 * [about] it in smaller words where there is more to say, and how bad it is ([tone]).
 */
class CodeMessage(val text: String, val tone: Tone, val about: String = "") {
    /** Whether it may go by itself: it says what was done, or that there was nothing to do, not that something went wrong. */
    val goes: Boolean get() = tone == Tone.Good || tone == Tone.Quiet
}

/** Tells the person [text], which the log keeps: as an error with its [failure], a warning where something is wrong, else as it is. */
fun CodeDocuments.tell(text: String, tone: Tone, failure: Throwable? = null): CodeMessage {
    when {
        failure != null -> log.error(text, failure)
        tone == Tone.Warning || tone == Tone.Failed -> log.warning(text)
        else -> log.info(text)
    }
    return CodeMessage(text, tone).also { host.tell(it) }
}

/** Tells the person that [what] in [document] failed; the log also has the kind of [failure]. */
internal fun CodeDocuments.tellFailed(what: String, document: CodeDocument, failure: Throwable) {
    log.error("$what in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
    host.tell(CodeMessage("$what in ${document.name} failed", Tone.Failed, failure.message.orEmpty()))
}

/** Tells the person what came of something asked for at [editor]'s caret, where it is said if the host shows no notices. */
fun CodeDocuments.tellAt(editor: CodeEditor, text: String, tone: Tone) {
    if (!host.tell(CodeMessage(text, tone))) editor.hint = text
}

/**
 * Tells the person that [oldName] is now [newName] in [files] files, where that is all of them ([whole]); the log alone says
 * it of the one it was typed in, where it shows by itself, and where something was left, which is told instead.
 */
internal fun CodeDocuments.tellRenamed(oldName: String, newName: String, files: Int, whole: Boolean) {
    val text = "Renamed $oldName to $newName in $files file${if (files == 1) "" else "s"}"
    if (whole && files > 1) tell(text, Tone.Good) else log.info(text)
}
