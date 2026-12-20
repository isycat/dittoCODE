package ditto.commonmark

actual fun testResource(name: String): String =
    error("testResource($name) is not available on wasmJs")
