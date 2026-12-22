package ditto.ide.code

import androidx.compose.ui.input.key.Key
import toolkit.appshell.keys.KeyChord
import java.awt.event.InputEvent

/** Whether the tests run on macOS, where Cmd is the key that Ctrl is elsewhere. */
val onMac: Boolean = System.getProperty("os.name").orEmpty().startsWith("Mac")

/** The key commands are pressed with, held, as AWT's mask: Ctrl, and Cmd on macOS. */
val COMMAND_MASK: Int = if (onMac) InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK

/** The key commands are pressed with, as Compose's tests press it: Ctrl, and Cmd on macOS. */
val COMMAND_KEY: Key = if (onMac) Key.MetaLeft else Key.CtrlLeft

/** [keys] ("Ctrl+Shift+S") as this system's menus write them ("Cmd+Shift+S" on macOS). */
fun keysHere(keys: String): String = checkNotNull(KeyChord.parse(keys)) { "no keys: $keys" }.text()
