package ditto.ide

import com.isycat.compose.ditto.Tone
import toolkit.files.FilePath
import toolkit.ui.model.Edit

/**
 * A file not open that a change wrote, [before] to [after], undone and redone with the change's step in the files
 * open: only where the file holds what the change left (or, redone, what it found), never over a change made since.
 */
internal class WrittenFile(val file: FilePath, private val before: ByteArray, private val after: ByteArray, override val name: String) : Edit {
    override fun apply() = swap(before, after)
    override fun revert() = swap(after, before)

    private fun swap(from: ByteArray, to: ByteArray) {
        check(Disk.bytes(file)?.contentEquals(from) == true) { "it changed since" }
        CodeDocuments.writeWhole(file, to)
    }

    companion object {
        /** Writes [out] over [file], which held [before], in [encoding] (UTF-8 where it cannot hold it, as a document saves it). */
        fun write(documents: CodeDocuments, file: FilePath, before: ByteArray, encoding: TextEncoding, out: String, title: String): WrittenFile? {
            val kept = if (encoding.charset != TextCharset.UTF_8 && !encoding.charset.canEncode(out)) TextEncoding.UTF_8 else encoding
            val after = kept.encode(out)
            return runCatching { CodeDocuments.writeWhole(file, after) }
                .onFailure { documents.tell("Could not write ${file.name}: ${it.message}", Tone.Failed, failure = it) }
                .map { WrittenFile(file, before, after, title) }.getOrNull()
        }
    }
}
