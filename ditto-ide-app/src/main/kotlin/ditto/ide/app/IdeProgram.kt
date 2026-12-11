package ditto.ide.app

import com.isycat.editormodule.host.EditorProgram

/**
 * The standalone IDE as a program on the editor-module host ([ideProgram]), as [product] names and draws it, with its
 * General page in Preferences ([generalPages]).
 */
fun ideProgram(product: IdeProduct): EditorProgram = ideProgram(
    product.name, product.tagline, { toolkit.ui.DrawnImage(product.logo, it, product.name) },
    pages = generalPages(IdeFileTypesChoice),
)
