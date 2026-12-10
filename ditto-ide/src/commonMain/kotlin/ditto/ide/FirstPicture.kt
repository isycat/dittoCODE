package ditto.ide

/**
 * Returns once the program's first window has drawn, or at once where the program holds nothing back for it: work off
 * the interface's thread calls it before it starts, so it does not take the cores the first window is made and drawn
 * on. Never on the interface's thread. On the JVM it is the host's toolkit.ui.FirstPicture; natively [FirstPicture].
 */
internal expect fun awaitFirstPicture()
