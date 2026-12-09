@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.services

import kotlinx.cinterop.toKString
import platform.posix.getenv

actual fun environment(name: String): String = checkNotNull(getenv(name)?.toKString()) { "the build gives $name" }
