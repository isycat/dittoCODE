package ditto.ide

import androidx.compose.runtime.Composable
import ditto.ide.code.CheckMemory

/** JSON's problems, as VS Code's JSON checks them. */
internal class JsonAnalysis(private val document: CodeDocument, private val marks: DocumentMarks) : PlainAnalysis() {
    @Composable
    override fun Run() = RunChecks(document, marks, CheckMemory.JSON) { text ->
        val comments = ditto.ide.code.languages.JsonChecks.allowsComments(document.file.toString())
        ditto.ide.code.languages.JsonChecks.problems(text.toString(), comments).map { TextProblem(it.start, it.end, it.error, it.message) }
    }
}
