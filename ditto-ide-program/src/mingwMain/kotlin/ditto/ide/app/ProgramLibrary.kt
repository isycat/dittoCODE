@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package ditto.ide.app

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.get
import kotlinx.cinterop.toKString

/**
 * The program as Windows' single-file launcher runs it, in the launcher's own process so its windows are the pinned
 * file's on the taskbar (toolkit-single-native, program.h): [argv] its [argc] arguments in UTF-8, without the
 * program's own name. Linux's launcher starts the executable ([main]) itself.
 */
@CName("toolkit_program_main")
fun programMain(argc: Int, argv: CPointer<CPointerVar<ByteVar>>?): Int {
    main(Array(argc) { argv?.get(it)?.toKString().orEmpty() })
    return 0
}
