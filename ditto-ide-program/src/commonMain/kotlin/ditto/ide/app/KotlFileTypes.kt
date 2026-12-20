package ditto.ide.app

import toolkit.appshell.FileTypesChoice
import toolkit.appshell.FileTypesOffer
import toolkit.appshell.FileTypesSystem
import toolkit.files.FilePath
import toolkit.files.Preferences
import toolkit.shell.FileOpener
import toolkit.shell.FileType

/**
 * `.kotl` scripts owned by dittoCODE: double-clicking opens them in dittoCODE (`takesDefault = true`), with
 * dittoCODE's folded-page document icon.
 */
class KotlFiles(override val name: String = DittoCodeBrand.NAME) : FileOpener {
    override val id = "kotl"
    override val fileTypes: List<FileType> = listOf(TYPE)
    override val takesDefault = true
    override val categories = listOf("Development", "IDE", "TextEditor")

    companion object {
        val TYPE = FileType("kotl", "kotl script", "text/x-kotl", "com.isycat.kotl.script", declares = true)
    }
}

/**
 * Code and text files dittoCODE is listed under Open with for (`takesDefault = false`), shared across JVM and native
 * (Windows, Linux, macOS).
 */
class IdeCodeFiles(
    override val name: String = DittoCodeBrand.NAME,
    override val fileTypes: List<FileType> = DEFAULT_TYPES,
) : FileOpener {
    override val id = "ide"
    override val takesDefault = false
    override val categories = listOf("Development", "IDE", "TextEditor")

    companion object {
        val DEFAULT_TYPES: List<FileType> = listOf(
            FileType("kt", "Kotlin source", "text/x-kotlin", "org.kotlinlang.kotlin", declares = false),
            FileType("kts", "Kotlin script", "text/x-kotlin", "org.kotlinlang.kotlin-script", declares = false),
            FileType("slang", "Slang shader", "text/x-slang", "com.isycat.ditto-ide.slang", declares = true),
            FileType("rs", "Rust source", "text/rust", "org.rust-lang.rust", declares = false),
            FileType("md", "Markdown document", "text/markdown", "net.daringfireball.markdown", declares = false),
            FileType("json", "JSON document", "application/json", "public.json", declares = false),
            FileType("yaml", "YAML document", "application/yaml", "public.yaml", declares = false),
            FileType("yml", "YAML document", "application/yaml", "public.yaml", declares = false),
            FileType("txt", "Plain text", "text/plain", "public.plain-text", declares = false),
        )
    }
}

/** Whether the IDE may offer to associate `.kotl` and be listed under Open with for code files, kept in its preferences. */
object IdeFileTypesChoice : FileTypesChoice {
    private const val KEY = "ide-app-offer-file-types"

    override var offerFileTypes: Boolean
        get() = Preferences.shared().read(KEY)?.trim() != "false"
        set(value) = Preferences.shared().write(KEY, value.toString())
}

/**
 * Combines a primary [FileOpener] (e.g. `.kotl` as default opener) with secondary openers (e.g. code files under
 * Open with) under a single standard [FileTypesOffer] / [toolkit.appshell.FileTypesBar] prompt.
 */
class CompositeFileTypesSystem(
    private val delegate: FileTypesSystem,
    private val extraOpeners: List<FileOpener>,
) : FileTypesSystem {
    override fun associated(app: FileOpener, launcher: FilePath): Boolean =
        delegate.associated(app, launcher) && extraOpeners.all { delegate.associated(it, launcher) }

    override fun associate(app: FileOpener, launcher: FilePath): List<String> =
        delegate.associate(app, launcher) + extraOpeners.flatMap { delegate.associate(it, launcher) }
}

/** Standard ditto top-bar offer for dittoCODE: associates `.kotl` as default opener and lists dittoCODE under Open with for code files. */
fun ideFileTypesOffer(
    system: FileTypesSystem?,
    launcher: FilePath?,
    name: String = DittoCodeBrand.NAME,
    openWith: FileOpener = IdeCodeFiles(name),
): FileTypesOffer = FileTypesOffer(
    IdeFileTypesChoice,
    system?.let { CompositeFileTypesSystem(it, listOf(openWith)) },
    launcher,
    KotlFiles(name),
)
