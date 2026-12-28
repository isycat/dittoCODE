package ditto.ide.app

import ditto.ide.FileMark
import ditto.ide.LanguageModule
import ditto.ide.code.Language
import toolkit.files.FilePath
import toolkit.files.shown
import toolkit.ui.FilePlace
import toolkit.ui.FilesInWindow

/**
 * What the file dialogs of the IDE's windows show beside the system's places, on the JVM and natively alike (a page has
 * the browser's own): the [directory] worked in, as the open project, and each language's files with the icon the
 * tree has for them. Made once the languages are installed.
 */
fun ideFiles(directory: () -> FilePath?): FilesInWindow = FilesInWindow(
    places = { listOfNotNull(directory()?.let { FilePlace(it.name.ifEmpty { it.shown }, it) }) },
    kinds = Language.all.flatMap { language ->
        val icon = (LanguageModule.of(language)?.mark ?: FileMark.Code).icon
        language.extensions.map { it to icon }
    }.toMap(),
)
