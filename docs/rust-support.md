# Rust support (IDE-37)

dittoCODE reads Rust through rust-analyzer, as VS Code's rust-analyzer extension does and as RustRover reads it
with its own engine. Nothing is configured: the workspace is the one `cargo locate-project --workspace` finds from
the file's directory, the build is the project's own Cargo.

## The bar

"Full" Rust support (Isabella 12-11: "we need full rust support") is everything dittoCODE gives Kotlin, for Rust, with
the errors the compiler would give and no others. Measured against VS Code with rust-analyzer and RustRover, on
compost (isycat/compost, 1,054 Rust files, 486K lines, a proc-macro crate, `cargo check` clean) as the acceptance
project. Rows IDE-100 to IDE-112 and HOST-CHILD-PROCESS in [backlog.md](backlog.md).

| Feature | VS Code + rust-analyzer | RustRover | dittoCODE now | dittoCODE goal (row) |
|---|---|---|---|---|
| Problems as you type | rust-analyzer's own | its own engine, false ones included | syntax only (measured) | type errors as you type, only what the compiler confirms (IDE-101) |
| Problems of `cargo check` | on save | on save | on save | on save |
| A build that cannot run (toolchain older than `rust-version`, a failing build script) | not yet measured | not yet measured | not yet measured | its one cause, as a terminal says it (IDE-102) |
| Hover, go to definition, completion | yes | yes | yes | yes |
| Find Usages | yes | yes | no | Alt+F7, Kotlin's list (IDE-104) |
| Rename | yes, a dialog | yes, in place | no | in place, as Kotlin's Shift+F6 (IDE-105) |
| Actions and quick fixes (Alt+Enter, the bulb) | yes | yes | no | Kotlin's list and bulb (IDE-106) |
| Extract function, introduce variable, inline | yes (assists) | yes | no | Kotlin's keys (IDE-107) |
| Parameter names before arguments | yes | yes | no | as Kotlin's (IDE-108) |
| Uses of the name at the caret marked | yes | yes | no | as Kotlin's (IDE-109) |
| Usage counts above declarations | code lens, off by default | yes | no | as Kotlin's (IDE-110) |
| Colours from analysis (macros, mutable, unsafe) | semantic tokens | yes | grammar only | the theme's semantic colours (IDE-111) |
| The native program | n/a | n/a | none | the same, rust-analyzer run by the native program (HOST-CHILD-PROCESS, IDE-103) |

Measured 12-11 (cloud, 4 cores). `rust-analyzer diagnostics` (its command line, every check on) gives 123 errors on
compost with toolchain 1.99.1 where `cargo check` gives none (117 in compost-winit's X11 code: a glob import's `None`
read where an explicit import wins), and 17,436 with 1.97 (compost needs 1.98). The editor does not show those: through
dittoCODE's client (as through VS Code's) rust-analyzer published no semantic errors as files open or change, only
syntax errors; the errors shown are `cargo check`'s. So today Rust's type errors arrive only on save; what a check that
cannot run (1.97) shows is IDE-102's first step. Why rust-analyzer publishes none as you type is IDE-101's first step; the editor's own count
on compost is IDE-100's.

Speed (IDE-112): hover, definition and completion are rust-analyzer's own requests; dittoCODE adds nothing measurable
(one JSON message each way) and edits go as incremental changes. Measured and written here: the workspace's load and
first problems after opening compost, and hover, completion and definition at p50 and p95, against VS Code on the same
rust-analyzer. The native program reaches rust-analyzer without the JVM.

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
