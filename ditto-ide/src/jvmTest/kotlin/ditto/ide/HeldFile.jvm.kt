package ditto.ide

import com.sun.nio.file.ExtendedOpenOption
import toolkit.files.FilePath
import toolkit.files.path
import java.nio.file.Files
import java.nio.file.StandardOpenOption

actual fun heldByAnotherProgram(file: FilePath): AutoCloseable? = if (!Disk.windows) null else
    Files.newByteChannel(file.path, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_READ, ExtendedOpenOption.NOSHARE_WRITE, ExtendedOpenOption.NOSHARE_DELETE)
