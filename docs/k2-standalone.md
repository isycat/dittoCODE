# Standalone K2 diagnostics

Use this for Kotlin source buffers without a Gradle model. The project editor keeps its
existing K2 service, with project classpaths, navigation, refactorings and completion.
Standalone K2 checks syntax and types. In the browser, where one compiler keeps running, it
also completes and describes what the pointer rests on, once it has started; until then, and on
the desktop, whose native image only compiles, both come from the supplied `CodeIntelligence`.
A `.kotl` script keeps its interpreter.

## Desktop

Run `python scripts/k2/native.py` from the checkout. It checks the SHA-256 of the
[JetBrains Kotlin 2.5.0 native image](https://github.com/JetBrains/kotlin/releases/tag/v2.5.0)
and prints the extracted compiler home. The pinned targets are Windows x64, Linux x64
(glibc 2.34 or newer) and macOS Arm64. The image is a native executable that checks
Kotlin against JDK and JVM libraries. It does not read Kotlin/Native platform klibs.

For the automatic fallback in a host without the JVM bridge, set these in the launcher environment.

- `DITTO_K2_HOME` is the printed path.
- `JAVA_HOME` is a local JDK. The image reads its class library.
- `DITTO_K2_CACHE` is an absolute private directory under the project's `.dittocode/cache`.

The desktop API `nativeK2(home, java, cache, classpath)` accepts explicit absolute
`FilePath` values instead. Create a new session when the libraries change.
An uncached check starts one compiler process and removes the per-check directory
with its sources and generated classes on return. Do not use a shared writable cache.

## Browser

The compiler runs in the page as WebAssembly: `browser.py` compiles the editor's embedded compiler ahead of time with
GraalVM's Web Image (`native-image --tool:svm-wasm`), its Wasm JS standard library inside. Run
`./gradlew :ditto-ide:browserK2` and `python scripts/k2/browser.py` (Python 3.12+, Linux x64, 11 GB of free memory, some
5 minutes; it downloads GraalVM and Binaryen into `build/k2-tools`). Serve the generated `build/browser-k2`
directory as same-origin static assets, `k2.wasm` as `application/wasm` and compressed: 67 MB, 25 MB with gzip. It needs no page headers.

Include the following before the editor bundle on pages that need Kotlin.

```html
<script src="/browser-k2/browser.js"></script>
```

The first request loads the compiler, in a worker, which keeps one K2 session. No analysis server or source upload is
involved. The page asks with `dittoK2(request)`: `["check", files]`, `["check", files, file]` for one of them alone,
`["complete", files, file, start, end]` or `["describe", files, file, offset]`, each of `files` a `[path, text]` (`K2Session`).
While it loads, the window gets `dittok2` events whose `detail` is `{loaded, size}` in bytes, `{ready: true}` or
`{failed: why}`. The compiler checks Wasm JS APIs, not JVM APIs.

The browser must have garbage collected WebAssembly, as Kotlin/Wasm itself needs: Chrome and Edge 119, Firefox 120 and
Safari 18.2 or later. Without, `dittoK2` is not there and the provider is unavailable. Only Chromium is tested.
A browser's stack is smaller than a JVM's: code nested some 80 lambdas, or 300 calls or operators in a row, deep is answered with a failure.

`scripts/k2/image` holds what the image is made from: its entry point, what GraalVM's backend can't build replaced, the
jars' locks taken out (one thread runs), and the reflection the compiler uses. After a new Kotlin version make the last again:
run `BrowserK2` on GraalVM with `-agentlib:native-image-agent=config-output-dir=<directory>`, sending it some of every request.
Oracle's terms for GraalVM let its output be given away free of charge, not sold: a paid product needs an image made with
a GraalVM Community Edition that has the backend.

## Using the API

```kotlin
val checks = standaloneK2() ?: return
val diagnostics = checks.check(listOf(
    K2Source("Math.kt", "fun twice(n: Int) = n * 2"),
    K2Source("Use.kt", "val answer = twice(true)"),
))
```

Results identify a source by its zero-based index. Ranges are half-open UTF-16 offsets.
The cache retains the latest successful snapshot only. For a single embedded editor,
remember `checks.forEditor("Main.kt", assistance)` and pass it to `EmbeddedCodeView`.
When the project service is absent, KotlinModule uses the host's open Kotlin documents and the closed
files of the document's source set (`KotlinNeighbours`) as a single module: with a test's, the code it tests; with
a platform's, the common code. This cannot resolve other modules or unspecified dependencies.

## Checks and performance

Run `:ditto-ide:jvmTest` and the host's native test task with the desktop variables above.
Run `node scripts/k2/test-browser.cjs msedge` with playwright-core available to Node.
The browser test serves the staged assets only over loopback. It checks a cross-file
reference after a supplementary Unicode character, a correction, a type mismatch,
incomplete syntax, a completion and a description. CI's Standalone Kotlin workflow runs the
native image on Windows, Linux and macOS, and the browser test in Chrome.

The goal is no compiler startup on editor launch, under 10 ms for an identical snapshot,
and a warm edit within the editor's 300 ms Kotlin analysis pause. Measure cold and warm
separately. On Windows the Kotlin/Native test calling the image measured 211 ms first,
8.7 µs unchanged and 189 ms edited. The JVM caller measured 286 ms, 55 µs and 177 ms
respectively. These are individual
observations, excluding editor debounce. They do not predict large project or network performance.

The browser's, in headless Chromium with local assets on a 4 core Linux machine, beside the interpreted OpenJDK it replaced:

| | WebAssembly | OpenJDK |
|---|---|---|
| Start and first answer | 1.8 s | 10 to 13 s |
| Edit of two small files | 10 to 20 ms | 60 to 170 ms |
| 872 lines, first check | 1.2 s | 11.9 s |
| 1,339 lines, an edit | 0.7 s | 11.5 s |
| Completion in those | 80 ms | 2.1 s |
