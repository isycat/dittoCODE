package ditto.ide.textmate;

import com.dylibso.chicory.compiler.internal.Compiler;
import com.dylibso.chicory.wasm.Parser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Compiles a WebAssembly module to the JVM's classes as the IDE is built, as Chicory's build-time compiler does, so the
 * IDE starts with them made (and in its class cache) rather than compiling the module at every start: {@code
 * <module.wasm> <class name> <directory>}. Fails where any function would be left to Chicory's interpreter. Java, as
 * this source set is a build step's: the Compose compiler that the module's Kotlin goes through has no runtime here.
 */
public final class WasmClasses {
    private WasmClasses() {}

    public static void main(String[] args) throws IOException {
        var result = Compiler.builder(Parser.parse(Path.of(args[0]))).withClassName(args[1]).build().compile();
        if (!result.interpretedFunctions().isEmpty()) {
            throw new IllegalStateException(args[0] + ": functions " + result.interpretedFunctions() + " would be interpreted, not compiled");
        }
        for (Map.Entry<String, byte[]> each : result.classBytes().entrySet()) {
            Path file = Path.of(args[2], each.getKey().replace('.', '/') + ".class");
            Files.createDirectories(file.getParent());
            Files.write(file, each.getValue());
        }
    }
}
