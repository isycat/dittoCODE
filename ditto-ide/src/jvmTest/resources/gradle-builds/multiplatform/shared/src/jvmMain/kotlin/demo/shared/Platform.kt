package demo.shared

actual fun platformName(): String = System.getProperty("java.vendor") ?: "jvm"

fun jvmOnly(affection: Affection) = affection.secret().length
