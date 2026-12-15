package ditto.ide.code

import ditto.ide.Disk
import toolkit.files.FilePath

/** The prettier of the project [file] is in: `node_modules/.bin/prettier` of its directory or the nearest one above; null where there is none. */
fun projectPrettier(file: FilePath?): String? {
    var dir = file?.parent
    while (dir != null) {
        val bin = dir.resolve("node_modules").resolve(".bin")
        for (name in listOf("prettier", "prettier.cmd")) {
            val candidate = bin.resolve(name)
            if (Disk.isFile(candidate)) return candidate.text
        }
        dir = dir.parent
    }
    return null
}

/** The project's prettier, told the file's path (which it reads its configuration and its parser from); where the project has none, a failure that says so. */
object ProjectPrettier : CodeFormat.Formatter {
    override val name = "prettier"
    private fun program(path: FilePath?) = projectPrettier(path)?.let { prettier ->
        ProgramFormatter("prettier", command = { file, _ -> listOf(prettier, "--stdin-filepath", file?.text ?: "file.ts") })
    }

    override fun format(text: String, path: FilePath?, indent: String): Result<String> =
        program(path)?.format(text, path, indent) ?: Result.failure(NoPrettier())

    override suspend fun formatOffThread(text: String, path: FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> =
        program(path)?.formatOffThread(text, path, indent) ?: Result.failure(NoPrettier())

    override fun reason(failure: Throwable): String = if (failure is NoPrettier) "no prettier in this project (node_modules/.bin): left as it was" else "prettier left it as it was: ${failure.message}"

    private class NoPrettier : Exception("no prettier in the project")
}
