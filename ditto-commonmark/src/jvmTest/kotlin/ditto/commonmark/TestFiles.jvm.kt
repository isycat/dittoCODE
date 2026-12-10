package ditto.commonmark

import java.io.File

actual fun testResource(name: String): String = File("src/commonTest/resources/$name").readText()
