package ditto.ide.schema

/**
 * The text at the web address [url], read with the program's HTTP client (redirects followed, ten seconds allowed); null
 * where it cannot be had (offline, not found). Blocks: never on the interface's thread. Natively the host has no HTTP
 * client yet, so nothing is fetched there and schemas come from the project's cache (IDE-NATIVE-START).
 */
internal expect fun downloadText(url: String): String?
