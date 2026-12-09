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

## What the keymap needs for it

1. Two-stroke chords (Ctrl+K Ctrl+C), as VS Code and IntelliJ bind them.
2. macOS's Control key apart from Command (IntelliJ's ^Space, VS Code's ctrl+ on macOS).
3. A modifier pressed twice, as IntelliJ's Shift Shift opens Search Everywhere.
4. Every command the presets bind in the keymap: find, replace, find next, find in files, replace in files,
   completion, intentions, format, go to line; today some are fixed keys in their views.
5. Shipped schemes beside the standard one (the presets), and the first-start question.
