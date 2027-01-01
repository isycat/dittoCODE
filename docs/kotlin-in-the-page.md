# Kotlin in the page

dittoCODE's page has the desktop's own Kotlin analysis: `ditto-ide-kotlin-web` compiles ditto-ide-analysis' JVM code (`KotlinColouring`
and all it gives, Kotlin's folding, ktlint and Go to Symbol) to WebAssembly with GraalVM, by the Gradle plugin of
[kotlin-compiler-multiplatform](https://github.com/isycat/kotlin-compiler-multiplatform), whose README says what a browser needs
to run it. It runs in a worker, which starts with the first Kotlin file.

A Gradle build is known there by its files' text (`GradleText`): its projects, source sets and what each uses, as on the desktop
until Gradle has read the build, or where it can't. What only a library not found can explain is no error then (`KotlinUnread`).

## Libraries

`GradleText` also finds the libraries a build names, in its catalogs and scripts, and `BuildLibraries` says where they come from:
Gradle's cache on a desktop, files beside the analysis in a page. `libraries.txt` lists those, and `:libraries` packs each one's
declarations, without its code, out of its artifact for Wasm JS. The page fetches what a module needs as its code is first
analysed. The version taken is the one named or the nearest there is; Inspect says so where it is another.

To take the latest versions, run this and push what it changed:

```
python3 scripts/page-libraries.py
```

It writes `libraries.txt` and the libraries' notices. To add a library, name it in the script's `LIBRARIES` first, with how many
of its minor versions to have. The script stops at a licence or a project it doesn't know, for someone to look at: the one goes
into `LICENCES`, the other into `NOTICES`.

## One analysis for every program

The code that answers is the same everywhere; `AnalysisServices` says how a program reaches it:

| Program | Reaches it |
| --- | --- |
| On the JVM | by calling it |
| Native | by the library it is compiled to (`ditto-ide-kotlin-native`), where the program carries one, else the JVM it carries |
| Page | by its worker |

Each part is a service with a codec (`KotlinAnalysesCodec`, `KotlinSymbolsCodec`, `LanguageFoldingCodec`, `LanguageFormatsCodec`),
and a call crosses as `AnalysisMessages` writes it. `AnalysisAnswers` holds the services. What the editor makes of the answers
(`KotlinFollow`, `ProjectSymbols`, `ServiceFormatter`, `ServiceFolding`) is common code. So something new goes into a service
and into common code, and every program has it. Only where a program can't do a thing at all does it say so: `readsBuilds`,
`canWait`.

## Making it

It takes 11 GB of memory and some 5 minutes, then the page is given it:

```
./gradlew :ditto-ide-kotlin-web:page --max-workers=1 && node ditto-ide-kotlin-web/check.mjs
./gradlew :ditto-ide-program:webApp -Pditto.ide.web.analysis=ditto-ide-kotlin-web/build/page
```

A page built without it, or a browser that can't run it, says of Kotlin only what the editor knows itself. Code is checked for
Wasm JS, not for the JVM.
