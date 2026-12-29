package ditto.ide

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.compose.ditto.DittoIcons
import ditto.ide.code.FileLanguages
import ditto.ide.code.Language
import toolkit.files.FilePath
import toolkit.ui.Icons

/** What a kind of file is known by wherever files and languages are named (the tree, tabs, Preferences): its [icon] in its [color], which no theme changes. */
data class FileMark(val icon: ImageVector, val color: Color = Color.Unspecified) {
    companion object {
        /** Code, in a language that says nothing else. */
        val Code: FileMark by lazy { FileMark(DittoIcons.Code, Color(0xFFB79BFF)) }

        /** Settings and other data. */
        val Data: FileMark by lazy { FileMark(Icons.Data, Color(0xFF9AA0AE)) }

        /** Pictures. */
        val Picture: FileMark by lazy { FileMark(Icons.Texture, Color(0xFFE5866B)) }

        /** Any other file, in the colour of what is round it. */
        val Plain: FileMark by lazy { FileMark(DittoIcons.Description) }

        private val PICTURES = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic", "avif", "tif", "tiff")

        /** [file]'s mark: that of the [language] it is read in, else what its name says. */
        fun of(file: FilePath, language: Language = FileLanguages.shared.languageOf(file)): FileMark {
            return when {
                language !== Language.PLAIN -> LanguageModule.of(language)?.mark ?: Code
                FileLanguages.extensionOf(file.name) in PICTURES -> Picture
                else -> Plain
            }
        }
    }
}
