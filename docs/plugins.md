# Plugins

A plugin adds a language to dittoCODE's code editors, or adds to one they have, without a rebuild. It is a directory
in `~/.dittocode/plugins` (the person's) or in `plugins` beside the program (shipped with it), read as the program
starts. A plugin can provide languages, grammars, language servers, formatters and editor extensions. The native
program and the JVM program load them alike.

Beside the program is the directory that holds the file the person starts (`ditto-ide.exe`, `ditto-ide`), and the one
that holds its own files (on macOS `Contents/MacOS` in the bundle). A plugin there and in the person's directory with the
same `publisher` and `name` is the person's.

## Editor extensions on the JVM

Only install plugins you trust. An editor extension runs inside the program with your permissions.
List its jars, including dependencies, relative to the plugin's directory in `package.json`.

```json
{"dittocode":{"editorExtensions":["model"],"editorJars":["editor.jar","lib/model.jar"]}}
```

The native program registers only the file extensions in `editorExtensions`. Declare the same extensions
as the plugin's file type. For example, `model` matches `chair.model`. Startup reads the manifest without
starting the JVM. Opening a matching file requests the editor in the current tab. The JVM app image can
discover the editor directly from its jars. Opening a project never loads jars from its working directory.

An optional `editor.cfg` beside the manifest uses jpackage syntax. The native program reads
`app.classpath` entries under `[Application]` for tools that require the application class path and
`java-options=-D...` system properties under `[JavaOptions]`. Here `$APPDIR` is the plugin directory.
The JVM is shared with language services, so these options apply to the entire process.

In the jar, list the extension classes in
`META-INF/services/com.isycat.editormodule.extension.EditorExtension`, one fully qualified class name per line.
Each must have a public no-argument constructor, a unique module ID and a compatible host API version.
Each plugin shares the host API and gets a separate class loader. Register a `FileDocumentType` with
`host.files` to open a file inside the host before the text editor tries it. No language declaration is required.

An editor is built against one version of the host. In a dittoCODE with another one it may not load: dittoCODE and the
other plugins run on, and opening one of its files says that the plugin needs a newer version of its own. An update of
dittoCODE brings no new plugins, so publish yours again when the host's version changes.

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
formatter serve it where the language's own module gives none. So may two plugins name one language: the first (by
directory name, those beside the program before the person's) brings it, and the other's server and formatter serve it
where the first gives none. A grammar is the last one's.
