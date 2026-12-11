package ditto.ide.keys

import java.awt.event.KeyEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import toolkit.appshell.keys.KeyChord

/**
 * Makes dittoCODE's key presets ([KeyPresets]) from IntelliJ IDEA's and VS Code's own default keymaps
 * (src/test/resources/keymaps, SOURCES.md): for each of dittoCODE's commands with a counterpart there, all of the
 * counterpart's keys on that system, in that program's order; a command without one keeps dittoCODE's keys, less any a
 * counterpart's keys take.
 */
object KeyPresetSources {
    /** A preset file: its name beside [KeyPresets] and how it is made. */
    class Made(val file: String, val text: String, val dropped: List<String>)

    /** Every preset file, as made from the sources. */
    fun all(): List<Made> =
        listOf("windows", "macos", "linux-xwin", "linux-gnome", "linux-kde").map { intellij(it) } +
            listOf("windows", "linux", "macos").map { vsCode(it) }

    /** dittoCODE's commands and actions, in the keys page's order. */
    val ours: List<IntelliJKeys.Key> get() = IntelliJKeys.ditto

    // IntelliJ IDEA: IntelliJKeys, which a person's own IntelliJ keymap goes through too.

    private fun intellij(system: String): Made {
        val keymaps = IntelliJKeys.chain(system)
        val mac = system == "macos"
        val (bound, dropped) = IntelliJKeys.bound(keymaps, mac, inheritedFrom = if (mac) 1 else Int.MAX_VALUE)
        return made("intellij-$system", "IntelliJ IDEA's $system keymap", bound, mac, dropped)
    }

    // VS Code: its default keybindings for a system as VS Code lists them (Preferences: Open Default Keyboard
    // Shortcuts (JSON)). A later binding of a command is the one its menus show: the keys go last first.

    private fun vsCode(system: String): Made {
        val text = resource("vscode-$system.json").lines().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")
        val bindings = Json.parseToJsonElement(text) as JsonArray
        val byCommand = LinkedHashMap<String, MutableList<String>>()
        for (binding in bindings) {
            val fields = binding.jsonObject
            val command = fields.getValue("command").jsonPrimitive.content
            val whenever = fields["when"]?.jsonPrimitive?.content.orEmpty()
            // A binding off for good ("false"), or one each of whose alternatives needs a context outside the editor, is not the editor's.
            if (whenever.trim() == "false") continue
            if (whenever.isNotBlank() && whenever.split("||").all { alternative -> alternative.split("&&").map { it.trim() }.any { it in VS_CODE_ELSEWHERE } }) continue
            byCommand.getOrPut(command) { ArrayList() } += fields.getValue("key").jsonPrimitive.content
        }
        val mac = system == "macos"
        val dropped = ArrayList<String>()
        val bound = LinkedHashMap<String, List<KeyChord>>()
        for ((ours, theirs) in VS_CODE) {
            bound[ours] = theirs.flatMap { command ->
                byCommand[command].orEmpty().reversed().mapNotNull { key -> vsCodeChord(key, mac) ?: null.also { dropped += "$ours: $command $key" } }
            }.distinct()
        }
        return made("vscode-$system", "VS Code 1.149.0's $system keybindings", bound, mac, dropped)
    }

    /** Contexts of a binding's `when` that are not the code editor's text: a binding that needs one is not the editor's. */
    private val VS_CODE_ELSEWHERE = setOf("findInputFocussed", "replaceInputFocussed", "isWeb", "inReferenceSearchEditor", "terminalFocus", "listFocus")

    /** A VS Code key, "ctrl+k ctrl+c": Cmd is Ctrl on macOS and its ctrl the Control key; the Windows key is not bound. */
    private fun vsCodeChord(key: String, mac: Boolean): KeyChord? {
        val strokes = key.trim().split(' ').filter { it.isNotEmpty() }.map { stroke ->
            val parts = stroke.split('+').let { if (stroke.endsWith("++")) it.dropLast(2) + "+" else it }
            val name = parts.last()
            val modifiers = parts.dropLast(1).toSet()
            val code = VS_CODE_KEYS[name] ?: return null
            val ctrl = "ctrl" in modifiers
            val cmd = "cmd" in modifiers || "meta" in modifiers || "win" in modifiers
            if (!mac && cmd) return null
            KeyChord(code, control = if (mac) cmd else ctrl, shift = "shift" in modifiers, alt = "alt" in modifiers, macControl = mac && ctrl)
        }
        if (strokes.isEmpty() || strokes.size > 2) return null
        return if (strokes.size == 1) strokes[0] else strokes[0].copy(then = strokes[1])
    }

    private val VS_CODE_KEYS: Map<String, Int> = buildMap {
        for (c in 'a'..'z') put(c.toString(), KeyEvent.VK_A + (c - 'a'))
        for (d in 0..9) {
            put(d.toString(), KeyEvent.VK_0 + d)
            put("numpad$d", KeyEvent.VK_NUMPAD0 + d)
        }
        for (f in 1..24) put("f$f", if (f <= 12) KeyEvent.VK_F1 + f - 1 else KeyEvent.VK_F13 + f - 13)
        putAll(
            mapOf(
                "up" to KeyEvent.VK_UP, "down" to KeyEvent.VK_DOWN, "left" to KeyEvent.VK_LEFT, "right" to KeyEvent.VK_RIGHT,
                "pageup" to KeyEvent.VK_PAGE_UP, "pagedown" to KeyEvent.VK_PAGE_DOWN, "home" to KeyEvent.VK_HOME, "end" to KeyEvent.VK_END,
                "insert" to KeyEvent.VK_INSERT, "delete" to KeyEvent.VK_DELETE, "backspace" to KeyEvent.VK_BACK_SPACE, "tab" to KeyEvent.VK_TAB,
                "enter" to KeyEvent.VK_ENTER, "escape" to KeyEvent.VK_ESCAPE, "space" to KeyEvent.VK_SPACE,
                "numpad_add" to KeyEvent.VK_ADD, "numpad_subtract" to KeyEvent.VK_SUBTRACT, "numpad_multiply" to KeyEvent.VK_MULTIPLY,
                "numpad_divide" to KeyEvent.VK_DIVIDE, "numpad_decimal" to KeyEvent.VK_DECIMAL,
                "[" to KeyEvent.VK_OPEN_BRACKET, "]" to KeyEvent.VK_CLOSE_BRACKET, ";" to KeyEvent.VK_SEMICOLON, "'" to KeyEvent.VK_QUOTE,
                "," to KeyEvent.VK_COMMA, "." to KeyEvent.VK_PERIOD, "/" to KeyEvent.VK_SLASH, "\\" to KeyEvent.VK_BACK_SLASH,
                "`" to KeyEvent.VK_BACK_QUOTE, "-" to KeyEvent.VK_MINUS, "=" to KeyEvent.VK_EQUALS,
            ),
        )
    }

    private fun made(file: String, source: String, bound: Map<String, List<KeyChord>>, mac: Boolean, dropped: List<String>): Made {
        val header = "# Made from $source by KeyPresetsTest (src/test/resources/keymaps, IntelliJKeys). Do not edit.\n"
        return Made(file, header + IntelliJKeys.format(IntelliJKeys.preset(bound, ours, mac)), dropped)
    }

    fun clash(aGroup: String, a: KeyChord, bGroup: String, b: KeyChord): Boolean = IntelliJKeys.clash(aGroup, a, bGroup, b)

    private fun resource(name: String): String =
        KeyPresetSources::class.java.getResourceAsStream("/keymaps/$name")?.use { it.readBytes().decodeToString() } ?: error("no source $name")

    private val VS_CODE: Map<String, List<String>> = linkedMapOf(
        "undo" to listOf("undo"), "redo" to listOf("redo"),
        "cut" to listOf("editor.action.clipboardCutAction"), "copy" to listOf("editor.action.clipboardCopyAction"), "paste" to listOf("editor.action.clipboardPasteAction"),
        "select-all" to listOf("editor.action.selectAll"),
        "new" to listOf("workbench.action.files.newUntitledFile"), "open" to listOf("workbench.action.files.openFile", "workbench.action.files.openFileFolder"),
        "save" to listOf("workbench.action.files.save"), "save-as" to listOf("workbench.action.files.saveAs"),
        "quick-search" to listOf("workbench.action.quickOpen", "workbench.action.showCommands"),
        "next-tab" to listOf("workbench.action.nextEditor"), "previous-tab" to listOf("workbench.action.previousEditor"),
        "close-tab" to listOf("workbench.action.closeActiveEditor"), "preferences" to listOf("workbench.action.openSettings"),
        "shortcuts" to listOf("workbench.action.openGlobalKeybindings"),
        "larger-interface" to listOf("workbench.action.zoomIn"), "smaller-interface" to listOf("workbench.action.zoomOut"), "interface-as-set" to listOf("workbench.action.zoomReset"),
        "left-panels" to listOf("workbench.action.toggleSidebarVisibility"),
        "code/caret-left" to listOf("cursorLeft"), "code/caret-right" to listOf("cursorRight"),
        "code/caret-word-left" to listOf("cursorWordLeft"), "code/caret-word-right" to listOf("cursorWordEndRight"),
        "code/caret-up" to listOf("cursorUp"), "code/caret-down" to listOf("cursorDown"),
        "code/line-start" to listOf("cursorHome"), "code/line-end" to listOf("cursorEnd"),
        "code/page-up" to listOf("cursorPageUp"), "code/page-down" to listOf("cursorPageDown"),
        "code/document-start" to listOf("cursorTop"), "code/document-end" to listOf("cursorBottom"),
        "code/select-left" to listOf("cursorLeftSelect"), "code/select-right" to listOf("cursorRightSelect"),
        "code/select-word-left" to listOf("cursorWordLeftSelect"), "code/select-word-right" to listOf("cursorWordEndRightSelect"),
        "code/select-up" to listOf("cursorUpSelect"), "code/select-down" to listOf("cursorDownSelect"),
        "code/select-line-start" to listOf("cursorHomeSelect"), "code/select-line-end" to listOf("cursorEndSelect"),
        "code/select-page-up" to listOf("cursorPageUpSelect"), "code/select-page-down" to listOf("cursorPageDownSelect"),
        "code/select-document-start" to listOf("cursorTopSelect"), "code/select-document-end" to listOf("cursorBottomSelect"),
        "code/select-all" to listOf("editor.action.selectAll"),
        "code/scroll-up" to listOf("scrollLineUp"), "code/scroll-down" to listOf("scrollLineDown"),
        "code/wrap" to listOf("editor.action.toggleWordWrap"),
        "code/add-caret-above" to listOf("editor.action.insertCursorAbove"), "code/add-caret-below" to listOf("editor.action.insertCursorBelow"),
        "code/select-next-occurrence" to listOf("editor.action.addSelectionToNextFindMatch"), "code/unselect-occurrence" to listOf("cursorUndo"),
        "code/select-all-occurrences" to listOf("editor.action.selectHighlights"), "code/caret-per-line" to listOf("editor.action.insertCursorAtEndOfEachLineSelected"),
        "code/column-mode" to listOf("editor.action.toggleColumnSelection"), "code/one-caret" to listOf("removeSecondaryCursors"),
        "code/move-lines-up" to listOf("editor.action.moveLinesUpAction"), "code/move-lines-down" to listOf("editor.action.moveLinesDownAction"),
        "code/duplicate-lines" to listOf("editor.action.copyLinesDownAction"), "code/delete-lines" to listOf("editor.action.deleteLines"),
        "code/comment" to listOf("editor.action.commentLine"), "code/block-comment" to listOf("editor.action.blockComment"),
        "code/indent" to listOf("tab"), "code/outdent" to listOf("outdent"),
        "code/backspace" to listOf("deleteLeft"), "code/delete-word-before" to listOf("deleteWordLeft"),
        "code/delete" to listOf("deleteRight"), "code/delete-word-after" to listOf("deleteWordRight"),
        "code/cut" to listOf("editor.action.clipboardCutAction"), "code/copy" to listOf("editor.action.clipboardCopyAction"), "code/paste" to listOf("editor.action.clipboardPasteAction"),
        "code/undo" to listOf("undo"), "code/redo" to listOf("redo"),
        "code/collapse-fold" to listOf("editor.fold"), "code/expand-fold" to listOf("editor.unfold"),
        "code/collapse-all" to listOf("editor.foldAll"), "code/expand-all" to listOf("editor.unfoldAll"),
        "code/collapse-recursively" to listOf("editor.foldRecursively"), "code/expand-recursively" to listOf("editor.unfoldRecursively"),
        "code/fold-selection" to listOf("editor.createFoldingRangeFromSelection"),
        "code/go-to-definition" to listOf("editor.action.revealDefinition"), "code/find-usages" to listOf("references-view.findReferences"),
        "code/go-to-implementation" to listOf("editor.action.goToImplementation"), "code/parameter-info" to listOf("editor.action.triggerParameterHints"),
        "code/go-to-symbol" to listOf("workbench.action.showAllSymbols"), "code/file-structure" to listOf("workbench.action.gotoSymbol"),
        "code/rename" to listOf("editor.action.rename"),
        "code/find" to listOf("actions.find"), "code/replace" to listOf("editor.action.startFindReplaceAction"),
        "code/find-next" to listOf("editor.action.nextMatchFindAction"), "code/find-previous" to listOf("editor.action.previousMatchFindAction"),
        "code/find-in-files" to listOf("workbench.action.findInFiles"), "code/complete" to listOf("editor.action.triggerSuggest"),
        "code/show-intentions" to listOf("editor.action.quickFix"),
    )
}
