# TOML: what good means (IDE-35)

The bar is the best of IntelliJ IDEA's bundled TOML plugin (with its Gradle version catalog support) and VS Code's
Even Better TOML (Taplo), feature by feature. dittoCODE matches the better of the two on each row and beats both where
noted. Nothing is set up by hand: a file's schema is found as Taplo finds it, and a version catalog is known by its
place in a Gradle build.

| Feature | IntelliJ IDEA | VS Code + Taplo | dittoCODE bar |
|---|---|---|---|
| Lexer | TOML 1.0 | TOML 1.0 | TOML 1.1.0 (toml.io/en/v1.1.0, 2025-12-18: multi-line inline tables, `\e` and `\xHH`, optional seconds): every valid and invalid file of toml-test's 1.1.0 list read as the spec reads it |
| Colours | keys, strings, escapes (valid, invalid), numbers, booleans, dates, comments, brackets | same, plus table headers apart from keys (semantic tokens) | IntelliJ's keys and colours, through the theme's keys, so JetBrains and VS Code themes both colour it |
| Errors | parser errors | parser errors, plus the spec's semantic rules (a key defined twice, a table defined twice, a value changed through a dotted key) | all of TOML 1.1's rules, as Taplo, with the spec's words |
| Folding | tables, arrays, inline tables | tables, arrays | tables (a header to the next), arrays and inline tables over several lines, comment runs |
| Structure, breadcrumbs | structure view | document symbols | tables and keys, as quick lists offer them |
| Basic interactions | comment line (`#`), brackets, quotes, indent | same | the same, plus `"""` and `'''` closing, Enter in an array |
| Formatting | its code style (spaces, blank lines) | Taplo's formatter, its defaults | Taplo's formatter with Taplo's defaults (`column_width` 80, `array_auto_expand`, `array_auto_collapse`, `compact_arrays`, `align_comments`, `allowed_blank_lines` 2, `trailing_newline`), and a project's `.taplo.toml` / `taplo.toml` read where it has one, as Taplo reads it |
| Schemas | JSON Schema mapped by hand | the SchemaStore catalog by file name, a `#:schema` directive, a `$schema` key, `taplo.toml` rules | Taplo's ways of finding a schema; completion of keys and values, validation and hover from it |
| Gradle version catalogs (`gradle/*.versions.toml`) | `version.ref` resolves and goes to its version, find usages, unknown references marked; `libs.` accessors in build scripts resolve to the catalog entry | none | IntelliJ's, plus completion of `version.ref` names, the catalog's sections and keys, and validation of its shape as Gradle reads it (`[versions]`, `[libraries]`, `[plugins]`, `[bundles]`; `module` or `group` with `name`; a bundle's libraries exist) |
| Speed | | | a key's colour and a fold in the first frame; checks and completion under 10 ms for a 2,000-line file |

## State

- Done: the TOML 1.1 parser with its table rules (`ditto.ide.toml`), all of toml-test's 1.1.0 list passing (its 218
  valid files decode to their JSON, its invalid files each give an error); one error per wrong item, reading on after
  it. Colours as IntelliJ's TOML plugin under JetBrains schemes (`org.toml.*` keys); Taplo's TextMate grammar under VS
  Code themes, its scopes checked against VS Code's tokenizer (`VsCodeScopesTest`). Folding as IntelliJ's, with
  `# region` comments and comment runs. Errors marked in the editor.
- Done: Gradle version catalogs (`*.versions.toml`): Gradle 9's rules (`TomlCatalogFileParser`,
  `DefaultVersionCatalogBuilder`) marked where they stand, each checked against Gradle 9.4 itself: aliases (pattern,
  reserved prefixes and names, two spellings of one alias), notations, a library's and plugin's keys, `version.ref`
  and bundle references, unknown sections, the format version. Ctrl+click and Go to Definition from a reference to its
  alias, Find Usages of an alias, completion of references, keys and sections.
- Next: formatting, schemas, `libs.` accessors in build scripts going to their catalog entries, structure.
