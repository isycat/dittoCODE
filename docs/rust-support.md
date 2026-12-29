# Rust support

dittoCODE reads Rust through rust-analyzer, as VS Code's rust-analyzer extension does and as RustRover reads it
with its own engine. Nothing is configured: the workspace is the one `cargo locate-project --workspace` finds from
the file's directory, the build is the project's own Cargo.

## The bar

Full Rust support aims to provide everything dittoCODE gives Kotlin, for Rust, with
the errors the compiler would give and no others. Measured against VS Code with rust-analyzer and RustRover, on
compost (isycat/compost, 1,054 Rust files, 486K lines, a proc-macro crate, `cargo check` clean) as the acceptance
project.

| Feature | VS Code + rust-analyzer | RustRover | dittoCODE now | dittoCODE goal |
|---|---|---|---|---|
| Problems as you type | rust-analyzer's own, false ones included | its own engine, false ones included | rust-analyzer's own, those the compiler refutes hidden | same |
| Problems of `cargo check` | on save | on save | on save | on save |
| A build that cannot run (toolchain older than `rust-version`, a failing build script, a manifest Cargo cannot read) | a status item: "Failed to load workspaces", "refer to the logs" | Cargo's output in its build window | its one cause, once, as a terminal says it; no error follows | same |
| Hover, go to definition, completion | yes | yes | yes | yes |
| Find Usages | yes | yes | Alt+F7, Kotlin's list, rust-analyzer's references | same |
| Rename | yes, a dialog | yes, in place | in place, as Kotlin's Shift+F6, rust-analyzer's edits, a module's file renamed with it | same |
| Actions and quick fixes (Alt+Enter, the bulb) | yes | yes | Kotlin's list and bulb, rust-analyzer's code actions | same |
| Extract function, introduce variable, inline | yes (assists) | yes | Kotlin's keys, rust-analyzer's assists, the new name renamed in place | same |
| Parameter names before arguments | yes | yes | rust-analyzer's parameter hints, drawn as Kotlin's | same |
| Uses of the name at the caret marked | yes | yes | rust-analyzer's document highlights, in the theme's word highlight | same |
| Usage counts above declarations | code lens, off by default | yes | rust-analyzer's reference lenses, in Kotlin's row | same |
| Colours from analysis (macros, mutable, unsafe) | semantic tokens | yes | rust-analyzer's semantic tokens: under VS Code themes as VS Code styles them, under JetBrains schemes as the Rust plugin's keys | the theme's semantic colours under every theme |
| The native program | n/a | n/a | none | the same, rust-analyzer run by the native program |

Measured 12-11 (4-core container, the editor's own requests: every file opened as dittoCODE opens it). With the
toolchain's rust-analyzer (1.97 to 1.100.1) no type error shows until a save runs `cargo check`. With the shipped one,
compost's workspace shows 0 errors and compost-winit (its own workspace) 112, every one false: `cargo check` gives
none (111 a glob import's `None` read where an explicit import of `Option::None` wins, 1 a cast). Compiler-checked filtering hides
errors the compiler refutes. rust-analyzer's command line (`rust-analyzer diagnostics`, every check on) gives 123 on
compost with 1.99.1 and 17,436 with 1.97, which compost does not support (it needs 1.98). Through the editor on 1.97
compost shows 0 errors (none can be confirmed: the build never runs) and the single root cause Cargo reports.

Speed against VS Code 1.151.1 (extension 0.3.3146), both on the same rust-analyzer (2026-12-07) and on compost's
`md3/chip.rs`, dittoCODE's native program. Measured 12-22 in a 4-core Linux container that draws without a graphics
card, from the key or the pointer's rest to the pixels, every message to and from rust-analyzer timed. Milliseconds,
p50 / p95 of 50 each:

| | dittoCODE before | dittoCODE now | VS Code |
|---|---|---|---|
| Hover | 531 / 538 | 331 / 337 | 342 / 362 |
| Go to definition | 22 / 86 | 20 / 55 | 37 / 58 |
| Completion after a dot | 910 / 1,136 | 264 / 322 | 253 / 296 |
| of it, rust-analyzer's answer | 840 / 1,082 | 234 / 287 | 218 / 256 |
| of it, the answer to the list on screen | 67 / 98 | 24 / 36 | 28 / 38 |
| Compost opened to the first problem (s, middle of 3) | not measured | 18.7 | 21.1 |
| Compost opened to rust-analyzer loaded (s, middle of 3) | not measured | 27.4 | 30.0 |

- Hover rests 300 ms, VS Code's delay, and asks halfway through it.
- What else is asked beside a completion decides how soon it is answered: rust-analyzer works on all of it at once, and
  a search for a declaration's usage count is not stopped midway, by an edit or by `$/cancelRequest`. So counts are
  asked for one at a time, 2 s after the last edit, and everything the editor asks on its own waits for a completion's
  answer (`LanguageServerClient.completed`). A completion that does meet a count under way takes about 800 ms.
- The list's popup opens, empty, as its offers are asked for (`CompletionPopup`): Compose shows a popup only from its
  second frame, so one opened with the answer showed its list a frame late.
- What is left, about 10 ms, is rust-analyzer's answer. The usage counts are its price: with none asked for (24
  completions) it answered in 216 ms, as for VS Code, which leaves counts off.
- Scrolling this file and its tree: docs/ide-performance-targets.md, "Scrolling".
- Not measured on Windows or macOS.

## How it works

- `code/LanguageServer.kt`: a Language Server Protocol client (Content-Length framing, requests with a time limit
  and `$/cancelRequest`, the server's own requests answered).
- `code/rust/RustAnalyzer.kt`: one rust-analyzer per Cargo workspace, started as its first file opens and asked to
  exit with the IDE (a shutdown hook; its input closes with the IDE's process otherwise). UTF-16 positions, which
  are Kotlin string indices. `experimental/serverStatus` says when the workspace is loaded.
- Its own problems are asked for (LSP 3.17 `textDocument/diagnostic`, as VS Code's client asks) as a file opens, 50 ms
  after an edit, and for every open file at its `workspace/diagnostic/refresh`; `cargo check`'s are those it publishes.
  A file shows both; where both report an error over the same code, the compiler's words are kept. Published alone, a
  file opened before the workspace loaded never got rust-analyzer's own problems until an edit (tested 12-11).
- Zero false errors (`CompilerChecked`): the compiler is the truth. rust-analyzer's own error is refuted where the
  compiler compiled the file clean as it is on disk and the editor's text is that: rustc writes each crate's dep-info
  (`<target>/debug/deps/*.d`, every file it read) on each check and its `.rmeta` only when the crate compiles, so a
  crate whose `.rmeta` is newer than every file it read compiled clean with them (Cargo's own freshness rule; a
  crate with any error keeps an older one, so no error of a crate that does not compile is refuted). A refuted error
  stays hidden while its code is unedited, moving with edits elsewhere; once its code is edited it shows again until
  a check reads it. The compiler's own errors always show. compost-winit 12-11: 112 errors to 0.
- A file no check reads (code for another system, Android or Windows on a Linux machine, or a crate whose build
  stops before it) is in no dep-info: rust-analyzer's errors there cannot be confirmed and are not shown; its
  warnings and the compiler's own errors are. compost 12-11: 6 such errors to 0.
- A build that cannot run is said once, by its cause (`BuildCause`), as a Gradle build that cannot be read is: once
  rust-analyzer, loaded, reports its health other than ok (its message names no cause: "Failed to load workspaces",
  "refer to the logs"), Cargo is run as a terminal in the workspace runs it (`cargo metadata`, then `cargo check`), and
  where it fails with no error in the code, its first error is the cause, on one line, with a build script's panic
  message. Errors that follow from it are not shown: the compiler reaches none of the workspace's files.
- Completion takes rust-analyzer's snippets with `completion.callable.snippets = add_parentheses`: the caret goes
  to the first tab stop, its text selected.
- `RustCompletion.kt` is the completion popup, as Kotlin's.
- Colours from analysis: rust-analyzer's semantic tokens (`textDocument/semanticTokens/full`, with
  `augmentsSyntaxTokens` as VS Code asks, so the grammar keeps comments, strings and keywords) are asked for once the
  workspace has loaded, after each pause in typing and at its `workspace/semanticTokens/refresh`, and laid over the
  grammar's colours as marks that move with edits until the next answer. Under a VS Code theme each token's style is
  worked out as VS Code's `ColorThemeData.getTokenStyle` does (`SemanticTokenStyles.kt`): the theme's
  `semanticTokenColors`, else the default rules (VS Code's and rust-analyzer's extension's `semanticTokenScopes`,
  `SemanticTokenDefaults.kt`) through its `tokenColors`, only where the theme turns semantic highlighting on. A mutable
  binding is underlined (`*.mutable` probes `markup.underline`); a macro call takes `entity.name.function.preprocessor`'s
  colour.
  Under a JetBrains scheme each token is laid on as the Rust plugin's key (`org.rust.*`, `RustKeys.kt`, falling back as
  its RsColor does) over the grammar's, and the bundled Darcula and Default carry what that plugin adds to them
  (`schemes/RustDarcula.xml`, `RustDefault.xml`): a mutable binding underlined, a macro call in its own colour.
- Rename (`RustRename.kt`) is Kotlin's in-place rename (`InPlaceRename.kt`) with rust-analyzer behind it: its
  `prepareRename` says whether the name can be renamed, the carets go on its references in the file, and Enter puts the
  old name back and applies `textDocument/rename`'s edits, in order, a module's file renamed with it, as one step undone
  from any file it changed. Its edits are the truth: a shorthand field `Foo { x }` renamed becomes `Foo { y: x }`.

## Where rust-analyzer comes from

- The one dittoCODE ships, as VS Code's extension runs the one it ships, whatever the toolchain: release 2026-12-07,
  fetched by `:ditto-ide:rustAnalyzer` for the platform it is built on, its SHA-256 checked against the pinned one, put
  in the app directory beside the jars and named by `-Dditto.ide.rustAnalyzer=$APPDIR/rust-analyzer`; the tests run on
  it too. Its notice is in THIRD-PARTY-NOTICES.txt.
- Not the toolchain's first: rustup's copy lags rust-analyzer's releases by months, and every one up to 1.100.1 (the
  stable toolchain on 12-11) publishes no errors of its own once the workspace's build scripts have run (its
  `fetch_semantic` test was inverted; fixed in its 2026-11-02 release), so errors came only from `cargo check` on save.
  Tested 12-11: ErrorsAsYouTypeTest fails on the toolchain's 1.97 and passes on the shipped one.
- Macros are expanded by the toolchain's own proc-macro server (`libexec/rust-analyzer-proc-macro-srv`, in rustup's
  rustc component), which rust-analyzer finds in the toolchain, so they match its compiler either way.
- The toolchain's own only in a dittoCODE run from its build without the shipped one.

## Tests

- `RustAnalyzerTest`: a Cargo fixture; problems, hover, definition and completion from rust-analyzer.
- `RustDocumentTest`: the editor panel on that fixture: problems show and go once fixed and saved; completion puts a
  call in with the caret between its parentheses.
- `SnippetTest`: snippets read as text and caret.
- `ErrorsAsYouTypeTest`: a type error typed, never saved, shows (rust-analyzer's own reading, not `cargo check`'s).
- `CompilerTruthTest`: an error rust-analyzer misreads (the glob `None`) goes once checked, stays gone after an edit
  elsewhere, shows again once its code is edited. `CompilerCheckedTest`: a crate is clean only while it compiles; a crate a
  check never reaches is not reached. `BuildCauseTest`: a failing build script is the one cause, and no error follows.
- `RustDocumentTest`: an unresolved name shows the red bulb, Alt+Enter offers its import and choosing it adds the `use` line (undone in one step).
- `RustDocumentTest`: extract function, introduce variable and inline give rust-analyzer's code; the new name is typed at both its uses and Enter gives it.
- `RustDocumentTest`: `height:` shows before an argument and nothing before one named as its parameter.
- `RustDocumentTest`: caret on a local marks its uses (four ranges, painted), an empty line clears them.
- `RustDocumentTest`: a function used twice shows `2 usages` above it, an unused one `no usages`; the click lists the uses.
- `RustDocumentTest`: Find Usages lists a function's uses in two files and opens the chosen one, its name selected.
- They run on the shipped rust-analyzer; left out where there is none.
