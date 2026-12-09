package ditto.ide.app

import java.awt.Color
import java.awt.image.BufferedImage

/** A product the tests draw the IDE's window as: a name of its own and a plain square for a logo. */
val TestIde = IdeProduct(
    id = "ide-test",
    company = "tests",
    name = "Test IDE",
    program = "test-ide",
    logo = { size -> BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB) },
    accent = Color.GRAY,
    tagline = { "Code" },
)
