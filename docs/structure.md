# Structure view: what good means (IDE-91)

The open file's outline as one panel of the IDE, fed by every language dittoCODE reads. The bar is the better of
IntelliJ IDEA's Structure tool window (with its File Structure popup, Ctrl+F12) and VS Code's Outline view (with Go to
Symbol in Editor, Ctrl+Shift+O), row by row. References: IntelliJ IDEA 2026.2 help, "File structure"
(jetbrains.com/help/idea/viewing-structure-of-a-source-file.html); VS Code 1.10x, the Outline view's `...` menu and
its `outline.*` settings.

## Behaviour

| Feature | IntelliJ IDEA | VS Code | dittoCODE bar |
|---|---|---|---|
| Where | a tool window (Alt+7), docked left by default; a popup (Ctrl+F12) | a section of the Explorer side bar; a quick pick (Ctrl+Shift+O) | a panel of its own module (`ditto-ide-structure`), docked left beside the files until moved, as the host docks any panel |
| Follows the caret | "Autoscroll from Source": the node of the caret's declaration selected and scrolled to | "Follow Cursor" toggle, on by default | on by default, a toggle: the innermost node holding the caret selected, its parents expanded, scrolled into sight; within the frame after the caret moves |
| Goes to source | "Autoscroll to Source" toggle, else double-click / Enter / F4 | a click reveals the node, Enter / double-click focuses the editor | a click (or ↑↓ with the panel focused) puts the caret at the node's name and reveals it, the panel keeping focus; Enter or a double click goes there and focuses the editor |
| Filter | speed search: typing highlights matches (CamelHumps); the popup narrows | "Filter on Type" toggle: typing filters (fuzzy), else highlights | typing in the panel filters as VS Code's Filter on Type, matched as IntelliJ's CamelHumps (`gS` finds `getStructure`), the matched letters marked, the parents of matches kept; Esc clears |
| Sort | code order; Alphabetically; By Visibility (both: grouped by visibility, sorted within) | By Position, By Name, By Category (kind) | By Position (default), By Name, By Kind; persisted per user |
| Show / hide | Fields, Non-public, Inherited, Lambdas, Anonymous Classes | per-kind `outline.show*` settings | nothing hidden by default; no per-kind settings (a setting that only removes information is not a feature) |
| Updates while typing | as the file's tree is reparsed, a moment after typing stops | as the language's symbol provider answers (debounced) | from the language's own parse of the text, off the interface's thread, shown at most 100 ms after a keystroke for a 5,000-line file, never blanking: the last outline stays until the new one is ready, the expanded nodes and the selection kept by their paths |
| Problems | none | the nodes holding errors or warnings coloured, with counts (`outline.problems.*`) | the nodes holding errors and warnings coloured as the file's own marks are, with counts on collapsed nodes |
| Collapse / expand | Expand All, Collapse All | Collapse All | Expand All, Collapse All; a file opens with its top level expanded, its members in sight |
| What a node shows | icon per kind, name, signature (`name(params): Type`), visibility icon | icon per kind, name, detail (type) | icon per kind, name, its detail muted after it (parameters and type; a key's value kind) as IntelliJ shows signatures |
| Breadcrumbs | in the editor, symbol path | in the editor, symbol path with dropdowns | not in this task |
| Keys | Alt+7 opens it, Ctrl+F12 the popup | Ctrl+Shift+O the quick pick | the person's keymap's Structure key opens and focuses the panel (Alt+7 in IntelliJ's presets); the quick pick is a later task |

## Languages

Each language gives its outline from the parse it already makes; none waits on a server to show one.

| Language | Reference | dittoCODE bar |
|---|---|---|
| Kotlin (and `.gradle.kts`) | IntelliJ's Kotlin structure (`KotlinStructureViewElement`): classes, objects, companion objects, interfaces, enum entries, functions, properties, constructors, type aliases, nested in their containers; local declarations left out | the same nodes, from the file's PSI, with IntelliJ's signatures |
| Rust | rust-analyzer's `file_structure` (VS Code's outline): modules, structs, enums and variants, unions, traits, impls, functions, consts, statics, type aliases, macros, fields | rust-analyzer's own `file_structure`, run on ditto-ide-native's parse, as its folding is |
| Markdown | VS Code's: headings nested by level | headings nested by level (ATX and setext), as VS Code |
| JSON (and JSONC) | VS Code's: every key, nested, with its value's kind | the same |
| YAML | VS Code's YAML extension: every key, nested; sequence items | the same |
| TOML | Taplo: tables and keys, nested | tables (`[a.b]` nested by their keys, `[[x]]` items numbered) and their keys |
| Slang | slangd's document symbols | structs, functions, fields, modules from the shader's own index |
| CSV / TSV, plain text | none | none: the panel says the file has no structure |

## State (12-09)

Landed: the module `ditto-ide-structure` (panel `STRUCTURE`, docked as a tab of the left pane beside Files), the
contract `ditto.ide.structure` (`StructureProvider` per language, `StructuredText` per document) and the outlines of
Kotlin (and `.gradle.kts` scripts), Markdown, JSON, YAML and TOML; Rust from rust-analyzer's own `file_structure`
(ditto-ide-native, locals left out as its language server leaves them for VS Code); Slang from the shader's own
declarations (types with their members, functions, constants, globals; parameters and locals left out). Follows the caret, filters by CamelHumps as typed
over the tree, sorts by position, name or kind (kept), Expand All and Collapse All, problems coloured and counted on
closed nodes, the last outline kept while the next is read (300 ms after typing pauses, as folding).

Measured (warm JVM, one read of a whole file): Kotlin 5,000 lines 22 ms, Markdown 5,000 lines 11 ms, YAML 5,000
lines 11 ms, TOML 5,000 lines 7 ms, JSON 2,500 lines 3 ms; all under the 100 ms bar.

Pictures: `ide-structure-*.png` from `StructureViewTest` (`-Pditto.ide.captures=<dir>`).

Kotlin nodes carry their visibility as a dot at the kind's mark: private red, protected amber, internal blue.

Left: the keymap's Structure key (needs a per-panel show command in the host's API).
