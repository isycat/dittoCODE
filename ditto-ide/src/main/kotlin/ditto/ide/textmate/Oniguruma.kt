package ditto.ide.textmate

import com.dylibso.chicory.compiler.MachineFactoryCompiler
import com.dylibso.chicory.runtime.HostFunction
import com.dylibso.chicory.runtime.ImportValues
import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.wasm.Parser
import com.dylibso.chicory.wasm.types.FunctionType
import com.dylibso.chicory.wasm.types.ValType

/**
 * Oniguruma 6.9 itself, as VS Code runs it: vscode-oniguruma's `onig.wasm` (MIT, with its notices beside it), run in the
 * JVM by Chicory, compiled to bytecode as it first loads. It reads what joni cannot, as Oniguruma has since joni was
 * ported: lookbehinds of varying length (`(?<=(?>["']|^)[\t ]*+):`), intervals written high to low (`{2,0}`), and code
 * point lists (`\x{FEFF FFFE}`); those expressions alone run here, the rest in joni. One instance serves every scanner,
 * one call at a time.
 */
internal object Oniguruma {
    private val instance: Instance by lazy {
        val bytes = Oniguruma::class.java.getResourceAsStream("onig.wasm")!!.use { it.readAllBytes() }
        val module = Parser.parse(bytes)
        lateinit var self: Instance
        val i32 = ValType.I32
        val imports = ImportValues.builder().addFunction(
            HostFunction("env", "emscripten_memcpy_big", FunctionType.of(listOf(i32, i32, i32), listOf())) { _, args ->
                val memory = self.memory()
                val (dest, src, count) = Triple(args[0].toInt(), args[1].toInt(), args[2].toInt())
                memory.write(dest, memory.readBytes(src, count))
                null
            },
            HostFunction("env", "emscripten_get_now", FunctionType.of(listOf(), listOf(ValType.F64))) { _, _ ->
                longArrayOf(java.lang.Double.doubleToRawLongBits(System.nanoTime() / 1e6))
            },
            HostFunction("wasi_snapshot_preview1", "fd_write", FunctionType.of(listOf(i32, i32, i32, i32), listOf(i32))) { _, args ->
                // Oniguruma writes nothing worth keeping; say every byte was written.
                val memory = self.memory()
                var written = 0
                for (k in 0 until args[2].toInt()) written += memory.readInt(args[1].toInt() + k * 8 + 4)
                memory.writeI32(args[3].toInt(), written)
                longArrayOf(0)
            },
            HostFunction("env", "emscripten_resize_heap", FunctionType.of(listOf(i32), listOf(i32))) { _, args ->
                val memory = self.memory()
                val wanted = args[0] and 0xFFFF_FFFFL
                val pages = ((wanted + 65535) / 65536).toInt() - memory.pages()
                longArrayOf(if (pages <= 0 || memory.grow(pages) >= 0) 1 else 0)
            },
        ).build()
        self = Instance.builder(module).withImportValues(imports).withMachineFactory(MachineFactoryCompiler.compile(module)).withStart(false).build()
        self.export("__wasm_call_ctors").apply()
        self
    }

    /** Starts Oniguruma, which takes a second or more the first time, off the interface's thread before it is needed. */
    fun warm() {
        instance
    }

    /** Lets go of [scanner], made by [compile], whose expression nothing searches with any more. */
    @Synchronized
    fun release(scanner: Int) {
        instance.export("freeOnigScanner").apply(scanner.toLong())
    }

    /** Releases what scanners [compile]d once nothing holds the scanners, as end expressions made for each text are let go. */
    internal val cleaner: java.lang.ref.Cleaner = java.lang.ref.Cleaner.create()

    private fun call(name: String, vararg args: Long): Long = instance.export(name).apply(*args)[0]

    private fun allocate(bytes: ByteArray): Int {
        val pointer = call("omalloc", bytes.size.toLong().coerceAtLeast(1)).toInt()
        instance.memory().write(pointer, bytes)
        return pointer
    }

    private fun free(pointer: Int) {
        instance.export("ofree").apply(pointer.toLong())
    }

    private var lastStringId = 0L

    /** A compiled expression in Oniguruma's memory; null where Oniguruma cannot read it either. */
    @Synchronized
    fun compile(source: String): Int? {
        val bytes = source.toByteArray(Charsets.UTF_8)
        val text = allocate(bytes)
        val pointers = allocate(intBytes(text))
        val lengths = allocate(intBytes(bytes.size))
        val scanner = call("createOnigScanner", pointers.toLong(), lengths.toLong(), 1).toInt()
        free(text)
        free(pointers)
        free(lengths)
        return scanner.takeIf { it != 0 }
    }

    /**
     * The first match of [scanner] in [bytes] from byte [start], as byte offsets of each capture (start and end, -1 for
     * a capture that took nothing); null for none.
     */
    @Synchronized
    fun search(scanner: Int, bytes: ByteArray, start: Int): IntArray? {
        val text = allocate(bytes)
        val result = call("findNextOnigScannerMatch", scanner.toLong(), ++lastStringId, text.toLong(), bytes.size.toLong(), start.toLong(), 0).toInt()
        free(text)
        if (result == 0) return null
        val memory = instance.memory()
        val count = memory.readInt(result + 4)
        return IntArray(count * 2) { memory.readInt(result + 8 + it * 4) }
    }

    private fun intBytes(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())
}
