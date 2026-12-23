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

Run `./gradlew :ditto-ide:browserK2` and `python scripts/k2/browser.py` (Python 3.11+).
Serve the generated `build/browser-k2` directory as same-origin static assets. The
[prelinked OpenJDK 21 Wasm runtime](https://emscripten-forge.org/usage/java.html)
needs HTTPS or localhost and these page headers for shared memory.

```http
Cross-Origin-Opener-Policy: same-origin
Cross-Origin-Embedder-Policy: require-corp
```

Include the following before the editor bundle on pages that need Kotlin diagnostics.

```html
<script src="/browser-k2/openjdk21-web.js" data-coi="off"></script>
<script src="/browser-k2/browser.js"></script>
```

The first check loads OpenJDK/Wasm, the editor's embedded compiler and its matching
Wasm JS standard library. The page keeps one K2 session. Sources and results move
through the runtime's in-memory pipes. No analysis server or source upload is involved.
The page asks with `dittoK2(request)`: `["check", files]`, `["complete", files, file, start, end]`
or `["describe", files, file, offset]`, each of `files` a `[path, text]` (`K2Session`).
The compiler checks Wasm JS APIs, not JVM APIs. On a page without isolation the
provider is unavailable. The staged directory is about 113 MB before HTTP compression: `browser.py`
leaves in the class library only the modules the compiler loads, with the jlink of the JDK 21 it finds.
Keep it out of the editor's initial bundle. `browser.py` stages the runtime's licences with
it: serve them with the assets, and the compiler's with them. For a page built elsewhere,
`browser.py <jars and stdlib.klib> <directory>` stages from and to other directories: kotl's
`playground` takes the jars from the published `ditto-ide` that way.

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
When the project service is absent, KotlinModule uses the host's open Kotlin documents
as a single module. This cannot resolve closed project files or unspecified dependencies.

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
respectively. In headless Chromium on 4 processors a two-source check took 8.3 s cold (13.0 s
before the classes were read ahead, medians of three) and subsequent edits took 60–120 ms. These
are individual observations with local assets, excluding editor debounce. They do not predict
large project or network performance. Browser cold start remains a limitation: the JVM there only
interprets. `browser.py` lists the classes a start loads, and two threads load them beside the
compiler. The first completion loads some 4 s more, so `browser.js` asks for one as the page rests
after its first answer. A class data archive would save more, but this JVM cannot map one.
