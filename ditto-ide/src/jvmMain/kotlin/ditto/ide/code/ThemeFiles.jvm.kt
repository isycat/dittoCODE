package ditto.ide.code

import ditto.ide.textmate.VsCodeTheme
import java.nio.file.Path
import toolkit.files.filePath

// The theme readers by Java's paths, as JVM code holds its files.

/** The scheme in [file] as a theme ([JetBrainsSchemes.load]). */
fun JetBrainsSchemes.load(file: Path, font: CodeFont? = null): CodeTheme = load(file.filePath, font)

/** An IDE's editor font from its `editor-font.xml` ([JetBrainsSchemes.editorFont]). */
fun JetBrainsSchemes.editorFont(file: Path): CodeFont? = editorFont(file.filePath)

/** The theme in [file], with every theme it includes ([VsCodeTheme.Companion.load]). */
fun VsCodeTheme.Companion.load(file: Path): VsCodeTheme = load(file.filePath)

/** The theme [file] holds, whichever kind it is ([CodeThemes.load]). */
fun CodeThemes.load(file: Path): CodeTheme = load(file.filePath)

/** Imports the theme in [file] ([CodeThemes.import]). */
fun CodeThemes.import(file: Path, onDone: (Result<CodeTheme>) -> Unit = {}) = import(file.filePath, onDone)
