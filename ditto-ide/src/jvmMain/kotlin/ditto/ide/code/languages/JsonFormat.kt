// Ported from jsonc-parser (microsoft/node-jsonc-parser: src/impl/format.ts and src/impl/scanner.ts), as VS Code
// 1.144's JSON language server formats with it (MIT, Copyright (c) Microsoft Corporation). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.languages

import toolkit.files.path
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeFormat
import java.nio.file.Path
import java.util.concurrent.Executors

/**
 * JSON's formatter, as VS Code formats JSON and JSON with comments with its own JSON language server: a port of
 * jsonc-parser's `format`, over the whole text as VS Code's Format Document asks it, with the editor's indent (its tab
 * size, spaces or a tab), no final line break added (`files.insertFinalNewline` off) and line breaks not kept
 * (`json.format.keepLines` off). Each value goes on its own line, `"key": value` takes one space after the colon,
 * comments stay where they are; around a token it cannot read, the text stays as it is.
 */
object JsonFormat : CodeFormat.Formatter {
    override val name = "VS Code's JSON formatter"

    private val thread = Executors.newSingleThreadExecutor { task -> Thread(task, "ditto-ide-json-format").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    override fun format(text: String, file: toolkit.files.FilePath?, indent: String): Result<String> = runCatching { apply(text, edits(text, indent)) }

    override suspend fun formatOffThread(text: String, file: toolkit.files.FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, file, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = "the JSON formatter failed (${failure.message ?: failure::class.simpleName})"

    /** [edits] made to [text], each in place of what it covers. */
    private fun apply(text: String, edits: List<CodeFormat.Edit>): String {
        val out = StringBuilder(text.length + text.length / 4)
        var at = 0
        for (edit in edits) {
            out.append(text, at, edit.start).append(edit.text)
            at = edit.end
        }
        return out.append(text, at, text.length).toString()
    }

    /**
     * The edits jsonc-parser's `format` makes to [document] with the range the whole of it, as VS Code asks: [indent]
     * a tab, or so many spaces; in order, none overlapping.
     */
    fun edits(document: String, indent: String): List<CodeFormat.Edit> {
        val insertSpaces = indent != "\t"
        val tabSize = if (insertSpaces) indent.length.coerceAtLeast(1) else ditto.ide.code.CodeActions.TAB_SIZE
        // The range is the whole text: it starts at a line's start and ends at the text's end.
        val rangeStart = 0
        val rangeEnd = document.length
        val formatTextStart = 0
        val initialIndentLevel = computeIndentLevel(document, tabSize)
        val eol = eolOf(document)
        val indentValue = if (insertSpaces) " ".repeat(tabSize) else "\t"
        val scanner = JsonScanner(document)
        var numberLineBreaks = 0
        var indentLevel = 0
        var hasError = false

        // Line breaks are not kept, so one, and the indent; none where more closes than opens came before.
        fun newLinesAndIndent(): String = eol + indentValue.repeat((initialIndentLevel + indentLevel).coerceAtLeast(0))

        fun scanNext(): JsonToken {
            var token = scanner.scan()
            numberLineBreaks = 0
            while (token == JsonToken.TRIVIA || token == JsonToken.LINE_BREAK) {
                // Line breaks are not kept: a run of them counts as one.
                if (token == JsonToken.LINE_BREAK) numberLineBreaks = 1
                token = scanner.scan()
            }
            hasError = token == JsonToken.UNKNOWN || scanner.error
            return token
        }

        val edits = ArrayList<CodeFormat.Edit>()
        fun addEdit(text: String, startOffset: Int, endOffset: Int) {
            val same = endOffset - startOffset == text.length && document.regionMatches(startOffset, text, 0, text.length)
            if (!hasError && startOffset < rangeEnd && endOffset > rangeStart && !same) {
                edits += CodeFormat.Edit(startOffset, endOffset, text)
            }
        }

        var firstToken = scanNext()
        if (firstToken != JsonToken.EOF) {
            val firstTokenStart = scanner.tokenOffset + formatTextStart
            addEdit(indentValue.repeat(initialIndentLevel), formatTextStart, firstTokenStart)
        }
        while (firstToken != JsonToken.EOF) {
            var firstTokenEnd = scanner.tokenOffset + scanner.tokenLength + formatTextStart
            var secondToken = scanNext()
            var replaceContent = ""
            var needsLineBreak = false
            while (numberLineBreaks == 0 && (secondToken == JsonToken.LINE_COMMENT || secondToken == JsonToken.BLOCK_COMMENT)) {
                val commentTokenStart = scanner.tokenOffset + formatTextStart
                addEdit(" ", firstTokenEnd, commentTokenStart)
                firstTokenEnd = scanner.tokenOffset + scanner.tokenLength + formatTextStart
                needsLineBreak = secondToken == JsonToken.LINE_COMMENT
                replaceContent = if (needsLineBreak) newLinesAndIndent() else ""
                secondToken = scanNext()
            }
            if (secondToken == JsonToken.CLOSE_BRACE) {
                if (firstToken != JsonToken.OPEN_BRACE) indentLevel--
                if (firstToken != JsonToken.OPEN_BRACE) replaceContent = newLinesAndIndent()
            } else if (secondToken == JsonToken.CLOSE_BRACKET) {
                if (firstToken != JsonToken.OPEN_BRACKET) indentLevel--
                if (firstToken != JsonToken.OPEN_BRACKET) replaceContent = newLinesAndIndent()
            } else {
                when (firstToken) {
                    JsonToken.OPEN_BRACKET, JsonToken.OPEN_BRACE -> {
                        indentLevel++
                        replaceContent = newLinesAndIndent()
                    }
                    JsonToken.COMMA -> replaceContent = newLinesAndIndent()
                    JsonToken.LINE_COMMENT -> replaceContent = newLinesAndIndent()
                    JsonToken.BLOCK_COMMENT -> if (numberLineBreaks > 0) replaceContent = newLinesAndIndent() else if (!needsLineBreak) replaceContent = " "
                    JsonToken.COLON -> if (!needsLineBreak) replaceContent = " "
                    JsonToken.STRING -> if (secondToken == JsonToken.COLON && !needsLineBreak) replaceContent = ""
                    JsonToken.NULL, JsonToken.TRUE, JsonToken.FALSE, JsonToken.NUMBER, JsonToken.CLOSE_BRACE, JsonToken.CLOSE_BRACKET ->
                        if ((secondToken == JsonToken.LINE_COMMENT || secondToken == JsonToken.BLOCK_COMMENT) && !needsLineBreak) replaceContent = " "
                        else if (secondToken != JsonToken.COMMA && secondToken != JsonToken.EOF) hasError = true
                    JsonToken.UNKNOWN -> hasError = true
                    else -> {}
                }
                if (numberLineBreaks > 0 && (secondToken == JsonToken.LINE_COMMENT || secondToken == JsonToken.BLOCK_COMMENT)) replaceContent = newLinesAndIndent()
            }
            // No final line break added, as files.insertFinalNewline is off by default.
            if (secondToken == JsonToken.EOF) replaceContent = ""
            val secondTokenStart = scanner.tokenOffset + formatTextStart
            addEdit(replaceContent, firstTokenEnd, secondTokenStart)
            firstToken = secondToken
        }
        return edits
    }

    /** How many indents the text's first line starts with, a tab counting as [tabSize] columns. */
    private fun computeIndentLevel(content: String, tabSize: Int): Int {
        var chars = 0
        for (c in content) {
            when (c) {
                ' ' -> chars++
                '\t' -> chars += tabSize
                else -> break
            }
        }
        return chars / tabSize
    }

    /** The first line break the text has, `\n` where it has none. */
    private fun eolOf(text: String): String {
        for (i in text.indices) {
            when (text[i]) {
                '\r' -> return if (i + 1 < text.length && text[i + 1] == '\n') "\r\n" else "\r"
                '\n' -> return "\n"
            }
        }
        return "\n"
    }
}
