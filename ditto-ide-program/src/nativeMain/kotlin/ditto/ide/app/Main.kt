package ditto.ide.app

import com.isycat.editormodule.frame.runEditor
import com.isycat.editormodule.host.HostDocuments
import ditto.ide.module.IdeModule
import toolkit.files.Product

/** dittoCODE as a native program on the host's frame ([runEditor]): `ditto-ide [--timed] [--quit-after <seconds>] [file ...]`. */
fun main(args: Array<String>) {
    Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
    EditorPlugins.configure()
    ditto.ide.module.DittoLanguages.install()
    // A person started this: what it opens for them outside itself, their browser for a link, it may; a test never does.
    toolkit.shell.Outside.forPerson = true
    val windowIcon = com.isycat.editormodule.frame.iconBeside("dittocode.png")
    val titleBarMark = com.isycat.editormodule.frame.iconBeside("dittocode-mark.png")
    // What the shipped program's smoke test reads: a program that finds neither starts all the same, without its logo.
    if ("--timed" in args) println(if (windowIcon != null && titleBarMark != null) "its icon and its mark are beside it" else "no icon or mark beside it")
    val program = ideProgram(DittoCodeBrand.NAME, DittoCodeBrand::tagline, (titleBarMark ?: windowIcon)?.let { mark -> { mark } }, { Wordmark() }, generalPages(offer = IdeFileTypesChoice))
    val fileTypes = ideFileTypesOffer(
        toolkit.appshell.nativeFileTypesSystem(),
        toolkit.appshell.nativeLauncherFile(),
        DittoCodeBrand.NAME,
    )
    var documents: HostDocuments? = null
    // The person's keys and settings where the JVM program keeps them, and its documents: a file opened works in its directory.
    runEditor(
        program, args, listOf(IdeModule(), ditto.ide.images.ImagesModule(), EditorPlugins),
        icon = windowIcon,
        titleBarIcon = titleBarMark ?: windowIcon,
        fileTypes = fileTypes,
        settings = ideSettings(program, toolkit.files.Preferences.shared()),
        makeDocuments = { session -> ideDocuments(session).also { reportAs(DittoCodeBrand.ID, DittoCodeBrand.NAME, "native", it) }.also { documents = it } },
        files = ideFiles { documents?.workspace },
    )
}
