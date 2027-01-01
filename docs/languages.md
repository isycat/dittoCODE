# Languages: what each one does

Every language dittoCODE knows (`Language.all`), and the basic interactions each has (IDE-32). "Tested" names the test
that checks it per language; a row's reference is the tool it matches.

## Editing, in every language

These come from the language's own description (`Language`: its lexer, comments, brackets, quotes, indent, folding)
and the editor's shared commands, so they work the same way in each. `LanguageBasicsTest` checks each of them for every
language from a sample written as its files are.

| Language | Colours | Ctrl+/ | Brackets and quotes closed, matched | Enter indents after | Folding |
|---|---|---|---|---|---|
| Kotlin (`.kt`, `.kts`) | IntelliJ's keys, then the compiler's analysis | `//` | `() [] {}`, `" '` | `{ ( [` | IntelliJ's regions |
| Rust (`.rs`) | VS Code's TextMate grammar | `//` | `() [] {}`, `" '` | `{ ( [` | rust-analyzer's regions |
| Slang (`.slang`) | Slang's keywords and types | `//` | `() [] {}`, `" '` | `{ ( [` | clangd's regions |
| JSON (`.json`, `.jsonc`, `.code-workspace`) | IntelliJ's JSON keys | `//` (as VS Code) | `() [] {}`, `" '` | `{ [` | IntelliJ's regions |
| YAML (`.yaml`, `.yml`) | IntelliJ's YAML keys | `#` | `() [] {}`, `" '` | `:` `[` `{` `\|` `>` | IntelliJ's regions |
| TOML (`.toml`) | IntelliJ's TOML keys | `#` | `[] {}`, `" '` | `[ {` | IntelliJ's regions |
| Markdown (`.md`) | IntelliJ's Markdown | `<!-- -->` round the line, as VS Code | `() [] {}`, `" '` | lists go on | IntelliJ's regions |
| Mermaid (`.mmd`, `.mermaid`) | VS Code's TextMate grammar | `%%` | `() [] {}`, `" '` | no | indentation |
| SVG (`.svg`) | VS Code's XML grammar | `<!-- -->` | `() [] {}`, `" '` | no | indentation, `#region` |
| CSV, TSV | each column its colour | none (the format has no comments) | none | no | none |
| Plain text | none | none | none | no | none |

Find (Ctrl+F), Replace, multiple carets, word and line commands, and spelling in comments and strings are the editor's
own and the same in every language (`EditorFindPanelTest`, `CodeKeyCommandsTest`, `MultiCaretTest`, `SpellMarksTest`).

## Names: going to them, completing them, their errors

Where a language has names, they are gone to with Ctrl+B (or F12, Ctrl+click), completed as they are typed (or with
Ctrl+Shift+Space), and its errors are marked as the reference tool marks them.

| Language | Go to definition | Completion | Errors and warnings | Tested |
|---|---|---|---|---|
| Kotlin | the compiler's analysis, across the module and its libraries | IntelliJ's | the compiler's | `KotlinCompletionsTest`, `KotlinUsesTest`, ditto-ide-analysis' tests |
| Rust | rust-analyzer (bundled) | rust-analyzer | rust-analyzer, `cargo check` on save | `RustDocumentTest`, docs/rust-support.md |
| Slang | its own and its imported modules' names, members after a dot | the same, with Slang's keywords and types; none in comments and strings | slangd's, Slang's own language server (Slang 2026.19, shipped with dittoCODE), with VS Code's Slang extension's settings | `LanguageServicesTest`, `ShippedSlangdTest`, `SlangIndexTest` |
| JSON | no names to go to | no schema: none | VS Code's JSON language server's, ported, 30 cases matched under Node; comments allowed in the files VS Code reads as JSON with comments (`settings.json`, `tsconfig*.json`, `.jsonc`, ...) | `JsonChecksConformanceTest`, `LanguageServicesTest` |
| YAML | an alias to its anchor, as IntelliJ's YAML | anchors, after an alias's `*` (not in comments, strings or plain text) | VS Code's YAML extension's (yaml-language-server 2.0.0, no schema), ported, 130 cases matched under Node | `YamlChecksConformanceTest`, `LanguageServicesTest` |
| TOML | a version catalog's references | a version catalog's aliases and keys | every TOML file's, as IntelliJ's TOML | docs/toml.md |
| Markdown | links (Ctrl+click), to files and addresses | none | none (VS Code's link checks are off by default) | `MarkdownLinksTest` |
| Mermaid | none | none | Mermaid's own, over its diagram | `DiagramsTest`, `MermaidFileTest` |
| CSV, TSV, plain text | no names | none | none | |
