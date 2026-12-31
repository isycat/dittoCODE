@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.app

import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix._wgetenv
import platform.windows.DWORDVar
import platform.windows.DeleteFileW
import platform.windows.ERROR_SUCCESS
import platform.windows.FILE_ATTRIBUTE_DIRECTORY
import platform.windows.GetFileAttributesW
import platform.windows.HKEY_CURRENT_USER
import platform.windows.INVALID_FILE_ATTRIBUTES
import platform.windows.REG_SZ
import platform.windows.RRF_RT_REG_SZ
import platform.windows.RegGetValueW
import platform.windows.RegSetKeyValueW
import platform.windows.RemoveDirectoryW
import platform.windows.SHChangeNotify

internal actual fun leaveAppDataHere() {
    val localAppData = memScoped { _wgetenv("LOCALAPPDATA".wcstr.ptr)?.toKString() }?.takeIf { it.isNotBlank() } ?: return
    leaveAppData(localAppData, documentClasses(listOf(KotlFiles(), IdeCodeFiles())), WindowsOldIcon)
}

private object WindowsOldIcon : OldIconSystem {
    private const val CLASSES = "Software\\Classes"

    /** SHCNE_ASSOCCHANGED. */
    private const val ASSOCIATIONS_CHANGED = 0x08000000

    override fun isFile(path: String): Boolean {
        val attributes = GetFileAttributesW(path)
        return attributes != INVALID_FILE_ATTRIBUTES && (attributes and FILE_ATTRIBUTE_DIRECTORY.convert()) == 0u
    }

    override fun read(key: String): String? = memScoped {
        val size = alloc<DWORDVar>()
        val subKey = "$CLASSES\\$key"
        if (RegGetValueW(HKEY_CURRENT_USER, subKey, "", RRF_RT_REG_SZ.convert(), null, null, size.ptr) != ERROR_SUCCESS) return null
        val text = allocArray<UShortVar>(size.value.toInt() / 2 + 1)
        if (RegGetValueW(HKEY_CURRENT_USER, subKey, "", RRF_RT_REG_SZ.convert(), null, text, size.ptr) != ERROR_SUCCESS) return null
        text.toKString()
    }

    override fun write(key: String, value: String) {
        memScoped {
            RegSetKeyValueW(HKEY_CURRENT_USER, "$CLASSES\\$key", null, REG_SZ.convert(), value.wcstr.ptr.reinterpret<UShortVar>(), ((value.length + 1) * 2).convert())
        }
    }

    override fun delete(path: String) {
        // Each does nothing to what is the other's, and a directory with something in it stays.
        DeleteFileW(path)
        RemoveDirectoryW(path)
    }

    override fun changed() = SHChangeNotify(ASSOCIATIONS_CHANGED, 0u, null, null)
}
