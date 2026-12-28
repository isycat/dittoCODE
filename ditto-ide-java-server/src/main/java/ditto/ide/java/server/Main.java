package ditto.ide.java.server;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Java's analysis as a language server over javac, run with the Java the person's own terminal runs, so its problems
 * are the build's compiler's own: the protocol on standard input and output.
 */
public final class Main {
    private final Project project = new Project();
    private final OutputStream out;
    private int asked;

    private Main(OutputStream out) {
        this.out = out;
    }

    public static void main(String[] args) throws IOException {
        OutputStream out = System.out;
        // Nothing but the protocol goes to standard output.
        System.setOut(System.err);
        new Main(out).serve(new BufferedInputStream(System.in));
    }

    private void serve(InputStream in) throws IOException {
        while (true) {
            int length = -1;
            for (String header = line(in); !header.isEmpty(); header = line(in)) {
                if (header.startsWith("Content-Length:")) length = Integer.parseInt(header.substring(15).trim());
            }
            if (length < 0) return;
            byte[] body = in.readNBytes(length);
            if (body.length < length) return;
            Map<?, ?> message = (Map<?, ?>) Json.read(new String(body, StandardCharsets.UTF_8));
            String method = (String) message.get("method");
            if (method == null) continue;
            if (method.equals("exit")) return;
            Map<?, ?> params = message.get("params") instanceof Map<?, ?> map ? map : Map.of();
            Object id = message.get("id");
            try {
                Object result = handle(method, params);
                if (id != null) send(response(id, "result", result));
            } catch (Exception | LinkageError | StackOverflowError | AssertionError failure) {
                failure.printStackTrace();
                if (id != null) send(response(id, "error", Json.object("code", -32603, "message", String.valueOf(failure))));
            }
        }
    }

    private static Map<String, Object> response(Object id, String key, Object value) {
        Map<String, Object> response = Json.object("jsonrpc", "2.0", "id", id);
        response.put(key, value);
        return response;
    }

    // The end of the stream reads as an empty header with no length, which ends the server.
    private static String line(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c = in.read(); c >= 0 && c != '\n'; c = in.read()) if (c != '\r') line.append((char) c);
        return line.toString();
    }

    private void send(Object message) throws IOException {
        byte[] body = Json.write(message).getBytes(StandardCharsets.UTF_8);
        out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static String uri(Map<?, ?> params) {
        return (String) ((Map<?, ?>) params.get("textDocument")).get("uri");
    }

    private static int at(Map<?, ?> params, String key) {
        return ((Long) ((Map<?, ?>) params.get("position")).get(key)).intValue();
    }

    private Object handle(String method, Map<?, ?> params) throws IOException {
        switch (method) {
            case "initialize":
                return Json.object("capabilities", Json.object(
                    "textDocumentSync", 2, "definitionProvider", true, "referencesProvider", true, "hoverProvider", true,
                    "documentSymbolProvider", true,
                    "documentHighlightProvider", true,
                    "completionProvider", Json.object("triggerCharacters", List.of(".")),
                    "renameProvider", Json.object("prepareProvider", true),
                    "diagnosticProvider", Json.object("interFileDependencies", true, "workspaceDiagnostics", false)));
            case "ditto/context":
                project.contexts.put((String) params.get("uri"), Context.of(params));
                return null;
            case "ditto/symbol":
                return project.symbolAt(uri(params), at(params, "line"), at(params, "character"));
            case "textDocument/didOpen":
                project.open.put(uri(params), (String) ((Map<?, ?>) params.get("textDocument")).get("text"));
                return null;
            case "textDocument/didChange":
                changed(uri(params), (List<?>) params.get("contentChanges"));
                return null;
            case "textDocument/didSave":
                // A saved file is read by the others that use it.
                send(Json.object("jsonrpc", "2.0", "id", "refresh-" + ++asked, "method", "workspace/diagnostic/refresh"));
                return null;
            case "textDocument/didClose":
                project.open.remove(uri(params));
                project.contexts.remove(uri(params));
                return null;
            case "textDocument/diagnostic":
                return Json.object("kind", "full", "items", project.problems(uri(params)));
            case "textDocument/definition":
                return project.definition(uri(params), at(params, "line"), at(params, "character"));
            case "textDocument/hover":
                return project.hover(uri(params), at(params, "line"), at(params, "character"));
            case "textDocument/references":
                boolean declaration = params.get("context") instanceof Map<?, ?> context && Boolean.TRUE.equals(context.get("includeDeclaration"));
                return project.references(uri(params), at(params, "line"), at(params, "character"), declaration);
            case "textDocument/documentHighlight":
                return project.highlights(uri(params), at(params, "line"), at(params, "character"));
            case "textDocument/completion":
                return project.complete(uri(params), at(params, "line"), at(params, "character"));
            case "textDocument/prepareRename":
                return project.prepareRename(uri(params), at(params, "line"), at(params, "character"));
            case "textDocument/rename":
                return project.rename(uri(params), at(params, "line"), at(params, "character"), (String) params.get("newName"));
            case "textDocument/documentSymbol":
                return project.symbols(uri(params));
            default:
                return null;
        }
    }

    private void changed(String uri, List<?> changes) {
        String text = project.open.get(uri);
        if (text == null) return;
        for (Object item : changes) {
            Map<?, ?> change = (Map<?, ?>) item;
            String inserted = (String) change.get("text");
            if (!(change.get("range") instanceof Map<?, ?> range)) {
                text = inserted;
                continue;
            }
            Lines lines = new Lines(text);
            text = text.substring(0, offset(lines, (Map<?, ?>) range.get("start"))) + inserted
                + text.substring(offset(lines, (Map<?, ?>) range.get("end")));
        }
        project.open.put(uri, text);
    }

    private static int offset(Lines lines, Map<?, ?> position) {
        return lines.offset(((Long) position.get("line")).intValue(), ((Long) position.get("character")).intValue());
    }
}
