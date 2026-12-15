# Plugins

A plugin adds a language to dittoCODE's code editors, or adds to one they have, without a rebuild. It is a directory
in `~/.dittocode/plugins` (the person's) or in `plugins` beside the program (shipped with it), read as the program
starts. A plugin provides; it is not itself a module (docs/language-modules.md): today it provides languages, their
grammars, language servers and formatters; editor modules, themes and the rest follow with the host's plugin layer
(HOST-PLUGINS).

## The directory

A plugin is a VS Code language extension's directory, read as VS Code reads it, so such an extension works as it is:

- `package.json`: its manifest. JSON with comments and trailing commas allowed. `displayName` (or `name`) names it.
- `contributes.languages`: each language's `id`, `aliases` (the first is its name), `extensions`, `filenames` and
  `configuration` (its language configuration: `comments`, `brackets`, `autoClosingPairs`, `surroundingPairs`,
  `folding.markers` and `offSide`, `indentationRules.increaseIndentPattern`).
- `contributes.grammars`: its TextMate grammars (`language`, `scopeName`, `path`, `embeddedLanguages`, `injectTo`).
  A plugin's grammar is read over the editor's own and the person's VS Code's for the same language.

dittoCODE's own section, `dittocode`, names the programs that serve its languages:

```json
"dittocode": {
  "languageServers": [{
    "languages": ["go"],
    "command": ["gopls"],
    "name": "gopls",
    "initializationOptions": {},
    "settings": { "gopls": { "staticcheck": true } }
  }],
  "formatters": [{ "languages": ["go"], "command": ["gofmt"], "name": "gofmt" }]
}
```

- A command's program is found on the `PATH` as a terminal finds it, or is the plugin's own where it starts `./`.
- A language server gives the language every feature the editor asks of one: problems, completion, hover, definition,
  Find Usages, File Structure, Parameter Info, hints, Alt+Enter's actions and Rename. It is started in the project's
  directory, one per project. `settings` is what it is given when it asks for its configuration.
- A formatter gets the text on its input and gives the formatted text on its output, run in the file's directory. Its
  arguments may hold `${file}` (the file's path), `${tabSize}` and `${insertSpaces}`.

## Languages the editor has

A plugin may name a language the editor already has (`go`, `rust`): its grammar colours it, and its server and
formatter serve it where the language's own module gives none.
