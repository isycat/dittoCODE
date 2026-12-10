package ditto.ide.keys

import ditto.ide.Bundled
import ditto.ide.Disk
import ditto.ide.text
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyPreset

/**
 * The key schemes dittoCODE ships beside its own, for a person used to IntelliJ IDEA's or VS Code's keys: each binds
 * dittoCODE's commands to exactly the keys their counterparts have in that program on this system (docs/keymap-presets.md).
 * Made from those programs' own keymap files by KeyPresetsTest, which fails on any difference.
 */
object KeyPresets {
    const val INTELLIJ = "IntelliJ IDEA"
    const val VS_CODE = "VS Code"

    /** The presets for the system this runs on. */
    val forThisSystem: List<KeyPreset> by lazy { of(if (Disk.mac) "Mac" else if (Disk.windows) "Windows" else "Linux", Disk::environment) }

    /** The presets for the system named [os], its desktop read from [env] on Linux, as IntelliJ picks its keymap there. */
    fun of(os: String, env: (String) -> String?): List<KeyPreset> {
        val system = when {
            os.startsWith("Mac") -> "macos"
            os.startsWith("Windows") -> "windows"
            else -> "linux"
        }
        val intellij = if (system == "linux") "linux-" + intellijDesktop(env) else system
        return listOf(load(INTELLIJ, "intellij-$intellij"), load(VS_CODE, "vscode-$system"))
    }

    /**
     * IntelliJ's keymap on a Linux desktop: GNOME's and KDE's own, else XWin's, as IntelliJ chooses by its UnixDesktopEnv,
     * which takes the longest desktop name XDG_CURRENT_DESKTOP holds, then GDMSESSION and KDE_FULL_SESSION.
     */
    fun intellijDesktop(env: (String) -> String?): String {
        val desktop = env("XDG_CURRENT_DESKTOP")
        val found = LINUX_DESKTOPS.sortedByDescending { it.length }.firstOrNull { desktop != null && it in desktop }
        return when {
            found == "GNOME" -> "gnome"
            found == "KDE" -> "kde"
            found != null -> "xwin"
            env("GDMSESSION")?.contains("gnome") == true -> "gnome"
            env("KDE_FULL_SESSION") != null -> "kde"
            else -> "xwin"
        }
    }

    /** The desktops IntelliJ knows by the names XDG_CURRENT_DESKTOP gives them. */
    private val LINUX_DESKTOPS = listOf(
        "Budgie:GNOME", "X-Cinnamon", "Deepin", "GNOME", "Hyprland", "KDE", "LXDE", "LXQt", "MATE", "Pantheon", "Unity", "XFCE", "i3", "sway",
    )

    /** The preset [name] from its file, `<file>.keys` beside this class: keymap lines, "id = chord, chord". */
    fun load(name: String, file: String): KeyPreset {
        val text = Bundled.text("keys/$file.keys") ?: error("no key preset $file")
        return KeyPreset(name, parse(text))
    }

    /** A preset file's chords by id. */
    fun parse(text: String): Map<String, List<KeyChord>> = text.lines()
        .filter { it.isNotBlank() && !it.startsWith('#') }
        .associate { line ->
            val chords = line.substringAfter('=').split(", ").map { it.trim() }.filter { it.isNotEmpty() }
            line.substringBefore('=').trim() to chords.map { KeyChord.parse(it) ?: error("a preset's keys do not read: $line") }
        }
}
