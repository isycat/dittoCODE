# Key preset sources

The keymaps dittoCODE's key presets are made from (KeyPresetsTest, `ditto.ide.keys.KeyPresetSources`), fetched
2026-12-09, unchanged. IntelliJ's are in ditto-ide-module/src/jvmMain/resources/ditto/ide/keys/intellij (`IntelliJKeys`, which a
program also reads a person's own IntelliJ keymap over); VS Code's are here.

| File | What it is | From | SHA-256 |
|---|---|---|---|
| intellij/default.xml | IntelliJ IDEA's `$default` keymap (Windows) | intellij-community master, platform/platform-resources/src/keymaps/$default.xml | a33ad1275eb7129d2e90e2e01f8928d182bedd9e13110b7cabf3a4d0f53dba55 |
| intellij/macos.xml | `Mac OS X 10.5+`, over `$default` | .../keymaps/Mac OS X 10.5+.xml | c7a63d677043262b2525281f316307e9c19e72cc586e9fbd2a98dd6ba0b90fc3 |
| intellij/xwin.xml | `Default for XWin` (Linux), over `$default` | .../keymaps/Default for XWin.xml | 4b7863f55ce7d46d9f2b31df054f1a74a0e0f119e8f7ed9fe71d763f653de67b |
| intellij/gnome.xml | `Default for GNOME`, over XWin | .../keymaps/Default for GNOME.xml | bbb3c598d9e44df102a7ed11a5d7092ab29c25d7646ac326ecca51514d2412d1 |
| intellij/kde.xml | `Default for KDE`, over XWin | .../keymaps/Default for KDE.xml | d8e5ca7739be74d3d82d6cf0c05dadebed9f84d6d371ff63526ff9f2091ef06f |
| vscode-windows.json | VS Code 1.149.0's default keybindings on Windows | github.com/codebling/vs-code-default-keybindings windows.keybindings.json | cd89d70ad573419b8bfde4fd524b6c5f3695e5f870f790c9f794800b5112583d |
| vscode-linux.json | the same on Linux | linux.keybindings.json | 53588781c1ade1a4f5592e35bcf2ff9d642cec39d933ae124320a401e221e89c |
| vscode-macos.json | the same on macOS | macos.keybindings.json | 3d8186f61c76fc1ade9146df8e57dc4488d64f8a397e8d0f70c752d0970f66d2 |

IntelliJ's keymaps: Copyright JetBrains s.r.o. and contributors, Apache License 2.0
(ditto-ide/src/jvmMain/resources/ditto/ide/licenses/Apache-2.0.txt). The keys IntelliJ binds in code rather than in a
keymap (ModifierKeyDoubleClickHandler: Double Ctrl+Up and Down, on macOS Double Option, add a caret where the keymap
gives none) are in KeyPresetSources.

VS Code's keybindings are VS Code's own listing (Preferences: Open Default Keyboard Shortcuts (JSON)):

    MIT License

    Copyright (c) 2015 - present Microsoft Corporation

    Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
    documentation files (the "Software"), to deal in the Software without restriction, including without limitation
    the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
    permit persons to whom the Software is furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all copies or substantial portions of
    the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
    THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT,
    TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
    SOFTWARE.
