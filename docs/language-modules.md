# Language modules (IDE-137)

12-14: one module per file type, loadable like plugins by third parties; a language module is an editor
module (the host's API) with dittoCODE's code extension on top, so it works in every program on the host and full
editor modules (plant, dittoCAD) plug into dittoCODE the same way, only ever as plugins. The code extension "must have
all the interfaces we need to support allll the codey things". Rows: IDE-137, HOST-DOCUMENT-VIEWS, HOST-WEBVIEW,
HOST-PLUGINS, IDE-138 to IDE-146.

## Plugins provide, they are not modules

"A plugin can provide an editor module, it is not an editor module itself. That way we can provide all kinds of
functionality from a plugin" (12-14). A plugin (host, HOST-PLUGINS) is a package: a manifest, its files, and
what it provides, each of a kind the host knows: editor modules, language modules (an editor module with the code
extension), and in time themes, key maps, commands, panels, tools. Its code is a Kotlin jar run in the JVM part
through the module bridge, or programs it names (language servers, formatters, view processes), or none (a grammar, a
theme). Plugins load from the program's install (shipped by default) and from its home (`~/.dittocode/plugins`); a
bundle is several plugins installed together (another program's editor in dittoCODE). Another program's editor reaches
dittoCODE only as a plugin, never as a build dependency.

## Layers

| Layer | Where | Gives |
|---|---|---|
| Editor module API | host (`editor-module-api`) | a module claims kinds of file (`FileDocumentType`), panels, preferences, keys; views of a document with Source / Split / Preview / Live, views-only documents; views drawn by the module's Compose code or by its own process (shared GPU picture, raw input, full frame rate); the system's web view; plugins, which provide modules and more |
| Code extension | dittoCODE, published as its own artifact | everything in the table below; a module that implements it gets dittoCODE's code editor round its files wherever dittoCODE's editor module runs |
| Language modules | one per language, here or anyone's plugin | Kotlin, Java, Rust, Slang, JSON, YAML, TOML, CSV/TSV, Markdown, Mermaid, HTML, SVG, images, Makefile, shell, TS/JS, C, C++, Go, Python |

Nothing is special-cased: Kotlin and Rust use only the interfaces below, and dittoCODE's editor names no language
(checked in the build). A plugin implements them in Kotlin (in the JVM part, through the module bridge) or by a
program it names: a language server (LSP), a formatter, a view process.

## The code extension: every feature dittoCODE has today, and its interface

Each is optional but the language's identity. "Today" is who implements it on dev (7b77e65); "LSP" means a plugin gets
it from a language server with no Kotlin.

| Feature | Interface | Today | LSP |
|---|---|---|---|
| Identity: id, name, file names and extensions | `Language` | all | manifest |
| Editing rules: line/block comments, brackets, quotes, surrounds, indent, indent after, wrap by default | `Language` | all | manifest (VS Code's language configuration) |
| Highlighting by kinds of text (never colours: themes colour kinds) | `Lexer` (line), document lexer | all; Kotlin, Slang, JSON, YAML, TOML, Markdown own; Rust, Markdown TextMate | TextMate grammar |
| Kinds a language adds to themes (Slang's type, preprocessor) | `HighlightKey`s the module declares | Slang | semantic token legend |
| Colours from analysis (semantic) | analysis colours | Kotlin (compiler), Rust (semantic tokens) | `semanticTokens` |
| Folding | `FoldingProvider` | all with structure | `foldingRange` |
| Problems, as you type and on save | marks: problems | Kotlin, Rust (+ compiler-confirmed), Slang, JSON, YAML, TOML checks | diagnostics |
| Inlay hints (parameter names, types) | marks: hints | Kotlin, Rust | `inlayHint` |
| Code vision (usage counts) | marks: visions | Kotlin, Rust | `codeLens` |
| Scrollbar stripes (uses of the name at the caret) | marks: stripes | Kotlin, Rust | `documentHighlight` |
| Completion, as typed and on Ctrl+Shift+Space | completion | Kotlin, Rust, TOML (catalog, schema), words (Slang, YAML, others) | `completion` |
| Go to definition, Ctrl underline | navigation: definition, linkable | Kotlin, Rust, Slang (index), YAML anchors, TOML catalog aliases | `definition` |
| Links in the text (followed with Ctrl) | navigation: links | Markdown | `documentLink` |
| Go to implementation | navigation | Kotlin, Rust | `implementation` |
| Find Usages | navigation | Kotlin, Rust, TOML catalog | `references` |
| Go to Symbol (project) | `SymbolSource` | Kotlin, Rust, Slang | `workspace/symbol` |
| File Structure (outline) | outline | Kotlin, Rust, JSON, YAML, TOML, Markdown | `documentSymbol` |
| Hover documentation | documentation | Kotlin, Rust, TOML (schema) | `hover` |
| Parameter Info | parameter info | Kotlin, Rust | `signatureHelp` |
| Intentions and quick fixes (Alt+Enter, bulb) | actions | Kotlin, Rust | `codeAction` |
| Rename | refactoring: rename | Kotlin, Rust | `rename` |
| Introduce variable, extract function, inline | refactorings | Kotlin | `codeAction` (refactor kinds) |
| Macro expansion | macro expansion | Rust | server command |
| Default formatter, on save, `.editorconfig` | `CodeFormat.Formatter` | Kotlin (ktlint), Rust (rustfmt), Slang (clang-format), JSON, YAML, TOML (Taplo), Markdown | `formatting` or a formatter program |
| Spelling: which parts of the text are prose | spell regions | Markdown (prose), others (comments, strings) | grammar scopes |
| Project words for spelling | project words | Kotlin | none |
| Smart typing and paste (lists, tables, pasted links) | editing actions, keys | Markdown | none |
| A bar over the selection, the document's toolbar | document toolbar | Markdown, CSV | none |
| Views: preview, live, table, render | host views | Markdown, CSV, Mermaid, SVG, HTML (the system's web engine); Slang render to come | view process |
| A block of its code in Markdown shown as something else (a diagram) | `LanguageModule.block` (`CodeBlockView`) | Mermaid | none |
| Settings: a page under Preferences ▸ Code, Format on save, its own choices (IDE-152) | `LanguageModule.formatting`, `settings` (`LanguageSetting.Toggle`, `Choice`) | all: Format on save where a formatter, Kotlin's Introduce Variable choices, Markdown's first view, CSV's table | `contributes.configuration` |
| Library sources opened read-only | library sources | Kotlin | none |
| Dialects (an embedding program's Kotlin) | `KotlinDialectFiles` (names and extensions, given as any program starts), `KotlinDialect` (its analysis, on the JVM's class path) (module API) | Kotlin | none |
| The JVM a native program that embeds the editor already runs beside itself, for Kotlin's analysis, folding, formatting, symbols and Gradle | `configureEditorRuntime(jvm)` (native API) | Kotlin | none |
| Sources an embedding program gives from its memory, on no disk: imports, going to definitions, a dialect's module | `GivenSources` (module API) | Kotlin's dialects, Slang (not slangd's problems) | none |
| Refactoring status in the status pill, or the embedding program's status line (`DocumentStatus`) | status | Kotlin | none |

The project's build model (Gradle, Cargo read as a terminal would) is not a language's: it stays the editor's, and a
language module reads it through the extension.

## Steps

1. Done (7b77e65): formatter, analysis and outline come from a `LanguageModule` per language.
2. The interfaces above in their own Gradle module (`ditto-ide-language-api`), every special case in the editor
   (`=== MarkdownLanguage`, YAML anchors, TOML catalog, Slang index, word completion) moved behind them, and the
   check that the editor names no language.
3. Done (host df9a1e7, 0.23.1; 4a8fb3a): views and Source / Split / Preview (HOST-DOCUMENT-VIEWS); Markdown and CSV
   views on it, Split added; a module keeps its own data per document (`DocumentData`).
4. The program supplies Kotlin, Rust, JSON, YAML and TOML through separate Gradle modules. Their lexers and
   registrations live in those modules. Compiler services, parsers and parts of the analysis still live in
   `ditto-ide`. The `languageModules` check rejects references to concrete module and language classes by their
   qualified names in the editor. The JVM service declarations and the program's list must agree.
   Markdown
   done: `ditto-ide-markdown`; a program gives the editor its modules as it starts (`DittoLanguages`, `LanguageModule.install`).
   CSV and TSV done (IDE-162): `ditto-ide-csv` (package `ditto.ide.csv`), the table and its view with them.
   Slang done: `ditto-ide-slang` (package `ditto.ide.slang`), its index kept per set of documents (`DocumentsData`). A JVM
   given no modules (the native program's JVM part; a test) finds them on its class path
   (`LanguageModules` in `META-INF/services`). Their TextMate grammars still sit with the editor's (`ditto/ide/grammars`):
   they move into their modules with the plugin layer (step 6), which gives a module's grammars to the registry.
5. Images (IDE-146): `ditto-ide-images`, an editor module dittoCODE's program lists (a host embedding the code
   editors keeps its own way with pictures), on the picture code Markdown shares (`ditto.ide.pictures`). Host: process views and the Doom bar test; the system's web view (HOST-WEBVIEW); Slang's render (IDE-83), HTML
   (IDE-145), images (IDE-146).
6. Host: plugins (HOST-PLUGINS); the LSP-backed plugin kind; Makefile, shell, TS/JS, C, C++, Go, Java. Makefile and shell done
   (`ditto-ide-makefile`, IDE-138), the pattern for a language coloured by a VS Code grammar: its grammar in its own
   resources (`ditto/ide/grammars/<dir>`, named by `LanguageModule.grammars`, copied beside the native program with
   the editor's), its files by name too (`Language.fileNames`), folded by indentation as VS Code folds a language with
   no folding of its own (`IndentFolding`, with its `folding.markers`).
   The LSP-backed kind (b2d30ca and after): `ditto.ide.lsp`. A module names its server as a `ServerKind` (its command,
   found on the `PATH` as a terminal finds it; its language id; its settings) and gives `LanguageServers(kind)` to
   `ServerDocumentAnalysis` from its `analysis`: problems, completion, hover, definition, Find Usages, implementations,
   File Structure, Parameter Info, uses at the caret, hints, Alt+Enter's actions, refactorings and Rename come from the
   server, as Rust's from rust-analyzer (which adds its own over it: `RustAnalyzer.ACCESS`). A formatter that is a
   program is a `ProgramFormatter` (gofmt, shfmt, clang-format, prettier).
   Language plugins (docs/plugins.md): a VS Code language extension's directory with a `dittocode` section naming its
   servers and formatters, in `~/.dittocode/plugins` or beside the program, read as it starts (`ditto.ide.plugins`);
   each a `PluginModule`, which may also serve a language another module brings (`LanguageModule.serves`).
   Java (IDE-144, `ditto-ide-java`): its problems, hover, go to definition, Find Usages and File Structure come from
   dittoCODE's own server over javac (`ditto-ide-java-server`, no dependencies), run with the Java a terminal runs
   (`JAVA_HOME`, else the `PATH`'s, 17 or newer). Each file is told what it is compiled with from Gradle's model: class
   path, the Java compiled with it, `--release` and the module arguments. A file of no build is checked against the
   JDK and its package's directory. Where the build is not read, names the file nowhere or compiles for a newer Java,
   only the syntax is checked. A name the Kotlin beside it declares is not reported as missing. Formatted by
   clang-format. Not yet: completion, Rename, usages of a Java declaration in Kotlin files.

## SVG

`ditto-ide-svg` (IDE-146): an SVG is text, in Source, Split or Preview. Its picture is drawn by resvg, in the native IDE
library (`ditto-ide-native`, `svg.rs`), at the size it is shown and the screen's own pixels, with style sheets, text in the
system's fonts, markers, masks and filters. Skia's own SVG reader, which Skiko carries, draws no text and reads no style
sheet. In a page the browser draws it, which has the system's fonts and draws all of these itself; an SVG drawn so runs no
script, and the files it names are read beside it and put in it first.

## Mermaid

`ditto-ide-mermaid` draws diagrams with Mermaid 13.0.0 itself: its script (`mermaid.pack`) runs in QuickJS
(`ditto-ide-quickjs`), which has no files, no network and a limit on its time and memory, and the SVG it gives is drawn by
`SvgPainter`. There is no browser. The engine opens when the first diagram is asked for, never as the program starts.

- The colours are the code theme's (`DiagramLook`, `draw.mjs`): its background, text and error, and what it colours keywords,
  functions, strings and the like, which tell a diagram's parts apart. C4 and architecture diagrams keep their notation's blue.
- The settings and sizes are GitHub's own (`draw.mjs`, `DiagramView.kt`), read from its page on 2026-12-22, when it ran
  Mermaid 12.3.0. That version needs a browser and holds elkjs (EPL), so it is not what ships.
  Its buttons are not copied: a bar zooms a diagram out, back and in and says how large it is drawn, at the foot of a diagram's
  own file and, among text, only while the pointer is over the diagram. A drag moves a zoomed one.
- To raise Mermaid: change its version in `ditto-ide-mermaid/src/bundle/package.json`, then in that directory
  run `npm install --ignore-scripts`, `npm rebuild esbuild` and `node bundle.mjs`. It writes the pack and its notices, and stops at a package that is not MIT.
- QuickJS is compiled twice from the same C sources: by Kotlin/Native's clang for the native program, and into
  `ditto-ide-native` (its `build.rs`) for the JVM.
