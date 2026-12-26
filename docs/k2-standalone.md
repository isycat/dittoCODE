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

The compiler runs in the page as WebAssembly, in a worker: the package `com.isycat:kotlin-compiler-multiplatform-browser` of
[kotlin-compiler-multiplatform](https://github.com/isycat/kotlin-compiler-multiplatform), whose README has how a page takes and
serves it, its requests, the browsers that have what it needs, its speed and its licences. A build of
dittoCODE's page made by hand takes the version in `gradle/libs.versions.toml`.

dittoCODE's page as CI publishes it has the desktop's own analysis instead: `ditto-ide-kotlin-web`, `KotlinColouring` and all it
gives (colours, fixes and intentions, completion with imports, refactorings), with Kotlin's folding, ktlint and Go to Symbol, compiled with the compiler. A Gradle
build is known there by its files' text (`GradleText`): its projects, source sets and what each uses, as on the desktop until
Gradle has read the build, or where it can't. What only a library not found can explain is no error then (`KotlinUnread`). Making it takes 11 GB of
memory and some 5 minutes, then the page is given it:

```
./gradlew :ditto-ide-kotlin-web:page --max-workers=1 && node ditto-ide-kotlin-web/check.mjs
./gradlew :ditto-ide-program:webApp -Pditto.ide.web.analysis=ditto-ide-kotlin-web/build/page
```

A page with the editor includes the package's `browser.js` before the editor's bundle. Without it, or in a browser that can't
run it, the provider is unavailable. It checks Wasm JS APIs, not JVM APIs. A new Kotlin version comes with a new version of the
package: keep `embedded-kotlin` and its compiler the same.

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
CI's Standalone Kotlin workflow runs the native image on Windows, Linux and macOS.

The goal is no compiler startup on editor launch, under 10 ms for an identical snapshot,
and a warm edit within the editor's 300 ms Kotlin analysis pause. Measure cold and warm
separately. On Windows the Kotlin/Native test calling the image measured 211 ms first,
8.7 µs unchanged and 189 ms edited. The JVM caller measured 286 ms, 55 µs and 177 ms
respectively. These are individual
observations, excluding editor debounce. They do not predict large project or network performance.
