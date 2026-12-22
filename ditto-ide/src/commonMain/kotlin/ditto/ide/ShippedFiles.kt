package ditto.ide

/** The files a language module ships, from its own resources under `ditto/ide/`, wherever the program keeps them ([Bundled]). */
object ShippedFiles {
    /** The bytes of the file at [path] (`mermaid/mermaid.pack`); null where none is shipped. */
    fun bytes(path: String): ByteArray? = Bundled.bytes(path)
}
