package ditto.ide

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.WeakHashMap

internal actual object WebFetch {
    private val client by lazy {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build()
    }

    actual fun bytes(url: String): ByteArray? {
        val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(20)).build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
        return if (response.statusCode() == 200) response.body() else null
    }
}

internal actual class WeakKeyMap<K : Any, V : Any> actual constructor() {
    private val map = WeakHashMap<K, V>()

    actual operator fun get(key: K): V? = map[key]

    actual operator fun set(key: K, value: V) {
        map[key] = value
    }
}
