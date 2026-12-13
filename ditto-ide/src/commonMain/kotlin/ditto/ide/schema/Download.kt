package ditto.ide.schema

/**
 * The text at the web address [url], read with the host's HTTP client ([toolkit.shell.Web]: redirects followed, ten
 * seconds allowed); null where it cannot be had (offline, not found). Blocks: never on the interface's thread.
 */
internal fun downloadText(url: String): String? = toolkit.shell.Web.get(url, timeoutMillis = 10_000)?.decodeToString()
