package ditto.ide.web

import ditto.ide.code.FoldRegion
import ditto.ide.code.Formatted
import ditto.ide.code.LanguageFolding
import ditto.ide.code.LanguageFormats
import ditto.ide.code.SymbolMatch
import ditto.ide.code.kotlin.KotlinDeclared
import ditto.ide.code.kotlin.KotlinFolding
import ditto.ide.code.kotlin.KotlinFormat
import ditto.ide.code.kotlin.KotlinSymbols
import ditto.ide.code.kotlin.KotlinSymbolsService
import java.nio.file.Path
import toolkit.files.FilePath

// What the page asks of Kotlin beside its analysis, as the JVM's own services give it to the native program. The only
// language asked about here is Kotlin.

internal object WebFolding : LanguageFolding {
    override suspend fun regions(language: String, text: String): List<FoldRegion> = KotlinFolding.regions(text)
}

internal object WebFormats : LanguageFormats {
    override suspend fun format(language: String, text: String, file: String?, indent: String): Formatted =
        KotlinFormat.format(text, file?.let(FilePath::of), indent).fold({ Formatted(it, null) }, {
            if (it !is KotlinFormat.DoesNotParse) it.printStackTrace()
            Formatted(null, KotlinFormat.reason(it))
        })

    override suspend fun warm(language: String) = KotlinFormat.warm()

    override suspend fun editorConfigSaved(file: String) = KotlinFormat.reloadEditorConfig(Path.of(file))
}

/** Reads a project's files a few at a time, as it is asked to go on, so that the questions of the file being written come between. */
internal object WebSymbols : KotlinSymbolsService {
    private const val MOMENT_NANOS = 60_000_000L

    private val reading = HashMap<String, Iterator<Path>>()

    override suspend fun read(root: String) {
        reading[root] = KotlinSymbols.reading(Path.of(root)).iterator()
    }

    override suspend fun next(root: String, seen: Long): Long {
        val files = reading[root] ?: return seen
        val until = System.nanoTime() + MOMENT_NANOS
        while (files.hasNext()) {
            files.next()
            if (System.nanoTime() > until) return seen + 1
        }
        reading -= root
        return seen
    }

    override suspend fun find(root: String, pattern: String): List<KotlinDeclared> =
        KotlinSymbols.find(Path.of(root)) { SymbolMatch.indices(it, pattern) != null }.map { (file, declared) ->
            KotlinDeclared(file.toString(), declared.name, declared.kind, declared.container, declared.line, declared.column)
        }
}
