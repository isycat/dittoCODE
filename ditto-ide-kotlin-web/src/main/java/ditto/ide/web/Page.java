package ditto.ide.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.zip.ZipInputStream;
import org.graalvm.webimage.api.JS;
import org.graalvm.webimage.api.JSString;

/**
 * Entry point of the analysis as WebAssembly: gives the page's worker `kotlinAnswer`, by which it asks {@link WebAnalysis}.
 * Bytes cross as strings, a character each. The image holds the standard library unpacked, and the files it is given here are
 * in its memory.
 */
public final class Page {
    /** Read as the image is built. */
    private static final Map<String, byte[]> LIBRARY = new LinkedHashMap<>();
    /** {@link JavaNames}, read as the image is built. */
    private static final Set<String> JAVA_NAMES = new HashSet<>();
    static {
        try (var klib = new ZipInputStream(Files.newInputStream(Path.of(System.getProperty("stdlib"))))) {
            for (var entry = klib.getNextEntry(); entry != null; entry = klib.getNextEntry()) {
                if (!entry.isDirectory()) LIBRARY.put(entry.getName(), klib.readAllBytes());
            }
            JAVA_NAMES.addAll(Files.readAllLines(Path.of(System.getProperty("javaNames"))));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    @JS.Coerce
    @JS(args = "answer", value = "globalThis.kotlinAnswer = message => answer(message)")
    private static native void give(Function<JSString, JSString> answer);

    /** A file beside the analysis, a character a byte, after a 1; a 0 where it can't be had; nothing where it is only now asked for. */
    @JS.Coerce
    @JS(args = "path", value = "const file = globalThis.kotlinFile(path); return file === undefined ? '' : file === null ? '0' : '1' + file")
    private static native String file(String path);

    private static byte[] fetch(String path) {
        String said = file(path);
        if (said.isEmpty()) throw new PageLibraries.Awaited(path);
        return said.charAt(0) == '0' ? null : said.substring(1).getBytes(StandardCharsets.ISO_8859_1);
    }

    private static JSString answer(JSString message) {
        byte[] reply = WebAnalysis.INSTANCE.answer(message.asString().getBytes(StandardCharsets.ISO_8859_1));
        return JSString.of(new String(reply, StandardCharsets.ISO_8859_1));
    }

    public static void main(String[] args) throws IOException {
        Path library = Path.of("/kotlin-stdlib");
        for (var file : LIBRARY.entrySet()) {
            Path to = library.resolve(file.getKey());
            Files.createDirectories(to.getParent());
            Files.write(to, file.getValue());
        }
        LIBRARY.clear();
        WebAnalysis.INSTANCE.start(library, JAVA_NAMES, Page::fetch);
        give(Page::answer);
    }
}
