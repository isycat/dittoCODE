package ditto.ide.schema

/**
 * The text at the web address [url] (redirects followed, ten seconds allowed); null where it cannot be had (offline, not
 * found). Blocks: never on the interface's thread, and only within [readingWeb].
 */
internal expect fun downloadText(url: String): String?

/** Runs [block], which may read schemas from the web ([SchemaSource]), off the interface's thread where there is another. */
expect suspend fun <T> readingWeb(block: () -> T): T
