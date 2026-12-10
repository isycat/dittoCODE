package ditto.ide.schema

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private val TIMEOUT: Duration = Duration.ofSeconds(10)

private val http: HttpClient by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(TIMEOUT).build() }

internal actual fun downloadText(url: String): String? = runCatching {
    val response = http.send(HttpRequest.newBuilder(URI(url)).timeout(TIMEOUT).GET().build(), HttpResponse.BodyHandlers.ofString())
    response.body().takeIf { response.statusCode() == 200 }
}.getOrNull()
