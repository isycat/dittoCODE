package ditto.ide

internal actual suspend fun readWeb(url: String, timeoutMillis: Int): ByteArray? = toolkit.shell.Web.get(url, timeoutMillis)
