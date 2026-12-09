# Rust support (IDE-37)

dittoCODE reads Rust through rust-analyzer, as VS Code's rust-analyzer extension does and as RustRover reads it
with its own engine. Nothing is configured: the workspace is the one `cargo locate-project --workspace` finds from
the file's directory, the build is the project's own Cargo.

## The bar

What VS Code with rust-analyzer and RustRover give, and dittoCODE must give too:

| Feature | VS Code + rust-analyzer | RustRover | dittoCODE |
|---|---|---|---|
| Problems as you type (rust-analyzer's own) | yes | yes | yes, underlined, in the problems marks |
| Problems of `cargo check` | on save | on save (external linter) | on save |
| Hover: signature and docs | yes | yes | yes (Ctrl+hover and the documentation popup) |
| Go to definition | yes, also into the standard library | yes | yes (Ctrl+click, F12), across files |
| Completion | members, paths, keywords, snippets | yes | yes: on 2 letters, after `.` and `::`, Ctrl+Space |
| A function's parentheses | caret inside when it takes arguments | same | same (rust-analyzer decides) |
| Setup | the extension ships rust-analyzer | ships its engine | ships rust-analyzer; the toolchain's own is preferred |

Speed: hover, definition and completion are rust-analyzer's own requests, answered in milliseconds once the
workspace is loaded; dittoCODE adds nothing measurable (one JSON message each way). Edits go to rust-analyzer as
incremental changes, never as the whole file.

## How it works

- `code/LanguageServer.kt`: a Language Server Protocol client (Content-Length framing, requests with a time limit
  and `$/cancelRequest`, the server's own requests answered).
- `code/rust/RustAnalyzer.kt`: one rust-analyzer per Cargo workspace, started as its first file opens and asked to
  exit with the IDE (a shutdown hook; its input closes with the IDE's process otherwise). UTF-16 positions, which
  are Kotlin string indices. `experimental/serverStatus` says when the workspace is loaded.
- Completion takes rust-analyzer's snippets with `completion.callable.snippets = add_parentheses`: the caret goes
  to the first tab stop, its text selected.
- `RustCompletion.kt` is the completion popup, as Kotlin's.

## Where rust-analyzer comes from

- The project's toolchain's own (`rust-analyzer --version` run in the workspace, so its rust-toolchain file picks it),
  matched to its compiler.
- Else the one dittoCODE ships: release 2026-12-07, fetched by `:ditto-ide-app:rustAnalyzer` for the platform it is
  packaged on, its SHA-256 checked against the pinned one, put in the app directory beside the jars and named by
  `-Dditto.ide.rustAnalyzer=$APPDIR/rust-analyzer`. Its notice is in THIRD-PARTY-NOTICES.txt. rustup leaves
  rust-analyzer out of its default profile, so most people have no toolchain copy: with this, nothing but cargo is needed.

## Tests

- `RustAnalyzerTest`: a Cargo fixture; problems, hover, definition and completion from rust-analyzer.
- `RustDocumentTest`: the editor panel on that fixture: problems show and go once fixed and saved; completion puts a
  call in with the caret between its parentheses.
- `SnippetTest`: snippets read as text and caret.
- They are left out where the toolchain has no rust-analyzer.
