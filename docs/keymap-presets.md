# Keymap presets (IDE-39)

A person starting dittoCODE for the first time (no `keymap` file in the shared preferences) is asked which keys they
want: dittoCODE's own, IntelliJ IDEA's or VS Code's. Each preset binds every command those programs have to exactly
the keys they ship with, on each system.

## The bar

| | IntelliJ IDEA 2026.1 | VS Code 1.149 | dittoCODE |
|---|---|---|---|
| First start | Import Settings dialog, only when it finds another IDE's settings (keymap among them) | no question; Command Palette ▸ Preferences: Keymaps lists keymap extensions to install | asked every first start, no install, every preset shipped |
| Other programs' keys | VSCode Keymap plugin (Marketplace) | keymap extensions (IntelliJ IDEA Keybindings, ...) | shipped presets |
| Exactness | the plugin's own mapping | community extensions, partial | generated from each program's shipped keymap files; a test fails on any difference |
| Change later | Settings ▸ Keymap | Keyboard Shortcuts editor | keys page, scheme list |

Sources: [IntelliJ IDEA: migrate from VS Code](https://www.jetbrains.com/help/idea/2026.1/how-to-move-to-intellij-idea-from-vs-code.html),
[VS Code: personalize](https://code.visualstudio.com/docs/getstarted/personalize-vscode).

"Exactly" means: for each dittoCODE command that has a counterpart in the other program, the preset's keys are that
counterpart's default keys on that system, all of them, in their order, including two-stroke chords (VS Code's
Ctrl+K Ctrl+C) and macOS's own Control key (IntelliJ's ^Space). A command with a counterpart that has no keys has none
in the preset. A command with no counterpart keeps dittoCODE's keys.

## Sources

- IntelliJ IDEA: `platform/platform-resources/src/keymaps/$default.xml` (Windows and Linux) and `Mac OS X 10.5+.xml`
  (macOS, over $default) from intellij-community, Apache-2.0.
- VS Code: its default keybindings per system as VS Code lists them (Preferences: Open Default Keyboard Shortcuts),
  version 1.149.0, MIT.

Each preset is made from these files and a table of which command is which there; a test makes it again from them and
fails where the shipped preset differs.

## As built

- Host (isycat/ditto-editor-module-host, toolkit `keys`): `KeyChord.then` (two-key chords, "Ctrl+K Ctrl+C"),
  `macControl` ("MacCtrl+" in the file), `KeyChord.doubleTap` ("Double Shift", and "Double Ctrl+Up": tapped twice and
  held, as IntelliJ adds carets) with IntelliJ's own timings (`DoubleTaps`: each step within 300 ms, a tap under 100 ms
  after another key is that key's). `KeyPreset`: shipped schemes beside the standard one, never changed (a change is
  made in a copy). `Keymap.firstStart` / `asking` / `startWith`; `KeySchemeBar` asks under the tab bar, takes no
  keyboard, and its close keeps dittoCODE's keys. The keys page records two-key chords (Enter keeps one key) and taps.
  A two-key chord's first key waits, said low in the window, as VS Code says it in its status bar.
- dittoCODE: `ditto.ide.keys.KeyPresets` loads `ditto/ide/keys/<preset>-<system>.keys`; the app passes
  `KeyPresets.forThisSystem` (`EditorProgram.keyPresets`). On Linux the IntelliJ preset is the keymap IntelliJ picks
  for the desktop (GNOME, KDE, else XWin, by XDG_CURRENT_DESKTOP as IntelliJ's UnixDesktopEnv reads it).
- Find, replace, find next and previous, find in files, completion and intentions are keymap commands now
  (`DocumentCommands`); their old fixed keys answer only where a host has no keymap.
- `KeyPresetsTest` (ditto-ide-module) makes every preset again from the sources in
  ditto-ide-module/src/jvmTest/resources/keymaps (SOURCES.md) and fails on a difference; it also fails on two keys
  that cannot both run and on a counterpart key dittoCODE cannot bind. `-Pditto.ide.keys.write=<dir>` writes them.

Choices made where the programs differ from dittoCODE:

- Quick search runs commands and finds what is open: IntelliJ's Search Everywhere and Find Action, VS Code's Quick
  Open and Command Palette.
- Remove the last occurrence: VS Code's Cursor Undo (Ctrl+U), which takes back the last caret added.
- Delete: IntelliJ's editor Delete where the keymap has one (macOS), else `$Delete`, as the editor's action wins there.
- Commands with no counterpart (Markdown's, string manipulation's, New line in VS Code) keep dittoCODE's keys, less
  any a counterpart's keys take.

## What the keymap needs for it

1. Two-stroke chords (Ctrl+K Ctrl+C), as VS Code and IntelliJ bind them.
2. macOS's Control key apart from Command (IntelliJ's ^Space, VS Code's ctrl+ on macOS).
3. A modifier pressed twice, as IntelliJ's Shift Shift opens Search Everywhere.
4. Every command the presets bind in the keymap: find, replace, find next, find in files, replace in files,
   completion, intentions, format, go to line; today some are fixed keys in their views.
5. Shipped schemes beside the standard one (the presets), and the first-start question.
