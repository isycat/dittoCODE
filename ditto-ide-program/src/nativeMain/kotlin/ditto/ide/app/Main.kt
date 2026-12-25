package ditto.ide.app

import com.isycat.editormodule.frame.runEditor
import ditto.ide.module.IdeModule
import toolkit.files.Product

/** dittoCODE as a native program on the host's frame ([runEditor]): `ditto-ide [--timed] [--quit-after <seconds>] [file ...]`. */
fun main(args: Array<String>) {
    startFinalizerThread()
    Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
    EditorPlugins.configure()
    ditto.ide.module.DittoLanguages.install()
    // A person started this: what it opens for them outside itself, their browser for a link, it may; a test never does.
    toolkit.shell.Outside.forPerson = true
    // What each start draws is small: a picture 1024 pixels square takes 15 ms to unpack. macOS' Dock shows its icon larger.
    val windowIcon = com.isycat.editormodule.frame.iconBeside(if (ditto.ide.Disk.mac) "dittocode.png" else "dittocode-small.png")
    val titleBarMark = com.isycat.editormodule.frame.iconBeside("dittocode-mark-small.png")
    val startMark by lazy { com.isycat.editormodule.frame.iconBeside("dittocode-mark.png") ?: windowIcon }
    val program = ideProgram(DittoCodeBrand.NAME, DittoCodeBrand::tagline, windowIcon?.let { icon -> { startMark ?: icon } }, { Wordmark() }, generalPages(offer = IdeFileTypesChoice))
    val fileTypes = ideFileTypesOffer(
        toolkit.appshell.nativeFileTypesSystem(),
        toolkit.appshell.nativeLauncherFile(),
        DittoCodeBrand.NAME,
    )
    // The person's keys and settings where the JVM program keeps them, and its documents: a file opened works in its directory.
    runEditor(
        program, args, listOf(IdeModule(), ditto.ide.images.ImagesModule(), EditorPlugins),
        icon = windowIcon,
        titleBarIcon = titleBarMark ?: windowIcon,
        fileTypes = fileTypes,
        settings = ideSettings(program, toolkit.files.Preferences.shared()),
        makeDocuments = { session -> ideDocuments(session).also { reportAs(DittoCodeBrand.ID, DittoCodeBrand.NAME, "native", it) } },
    )
}
