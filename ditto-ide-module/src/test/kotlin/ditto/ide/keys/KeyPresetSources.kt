package ditto.ide.keys

import com.isycat.editormodule.Command
import ditto.ide.IdeKeys
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.KeyStroke
import javax.xml.parsers.DocumentBuilderFactory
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

    /** One of dittoCODE's keys: a program command (by id) or a code editor action (by its keymap key), with its defaults on a system. */
    class Ours(val id: String, val group: String, val defaults: (mac: Boolean) -> List<KeyChord>)

    /** dittoCODE's commands and actions, in the keys page's order. */
    val ours: List<Ours> by lazy {
        (Command.STANDARD + Command.LEFT_PANELS).map { command -> Ours(command.id, "", { mac -> if (mac) command.macDefaults ?: command.defaults else command.defaults }) } +
            IdeKeys.all.map { action ->
                // A code command's own keys for the system the preset is for, not the one the test runs on.
                Ours(action.key, action.context.id, { mac -> if (action.context == ditto.ide.CODE_KEYS) ditto.ide.codeChords(action.id, mac) else action.defaults })
            }
    }

    // IntelliJ IDEA: platform/platform-resources/src/keymaps. A keymap names its parent; on macOS the keys it takes
    // from its parent swap Ctrl and Meta (MacOSDefaultKeymap.convertShortcutFromParent).

    private fun intellij(system: String): Made {
        val chain = when (system) {
            "windows" -> listOf("default")
            "macos" -> listOf("macos", "default")
            "linux-xwin" -> listOf("xwin", "default")
            else -> listOf(system.removePrefix("linux-"), "xwin", "default")
        }
        val keymaps = chain.map { readIntellij(resource("intellij-$it.xml")) }
        val mac = system == "macos"
        val dropped = ArrayList<String>()
        val bound = LinkedHashMap<String, List<KeyChord>>()
        for ((ours, theirs) in INTELLIJ) {
            val chords = theirs.flatMap { named ->
                // "A|B": A where a keymap of the chain has it, else B.
                val action = named.split('|').firstOrNull { one -> keymaps.any { one in it } } ?: named.split('|').last()
                val at = keymaps.indexOfFirst { action in it }
                if (at < 0) require(action in INTELLIJ_UNBOUND) { "IntelliJ's $system keymaps name no action $action (for $ours)" }
                val strokes = if (at < 0) emptyList() else keymaps[at].getValue(action)
                val keys = strokes.mapNotNull { stroke -> intellijChord(stroke, mac, inherited = mac && at > 0) ?: null.also { dropped += "$ours: $action $stroke" } }
                // ModifierKeyDoubleClickHandler gives an action its gesture where the keymap gives it no keys.
                val gesture = INTELLIJ_GESTURES[action]?.takeIf { keys.isEmpty() }?.let { held -> KeyChord.doubleTap(if (mac) KeyEvent.VK_ALT else KeyEvent.VK_CONTROL, held) }
                keys + listOfNotNull(gesture)
            }
            bound[ours] = chords.distinct()
        }
        return made("intellij-$system", "IntelliJ IDEA's $system keymap", bound, mac, dropped)
    }

    /** An IntelliJ keymap file's keyboard shortcuts by action, as written ("control alt S", "control K , control C", "double shift"). */
    private fun readIntellij(text: String): Map<String, List<String>> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream())
        val actions = document.documentElement.getElementsByTagName("action")
        return (0 until actions.length).associate { i ->
            val action = actions.item(i) as org.w3c.dom.Element
            val shortcuts = action.childNodes
            action.getAttribute("id") to (0 until shortcuts.length).mapNotNull { j ->
                val shortcut = shortcuts.item(j) as? org.w3c.dom.Element ?: return@mapNotNull null
                when (shortcut.tagName) {
                    "keyboard-shortcut" -> shortcut.getAttribute("first-keystroke") + shortcut.getAttribute("second-keystroke").takeIf { it.isNotEmpty() }?.let { " , $it" }.orEmpty()
                    "keyboard-gesture-shortcut" -> if (shortcut.getAttribute("modifier") == "dblClick") "double " + shortcut.getAttribute("keystroke") else null
                    else -> null
                }
            }
        }
    }

    /** [stroke] as a chord: Ctrl is Cmd on macOS, and Meta its Control; those [inherited] from the parent keymap swap them first. */
    private fun intellijChord(stroke: String, mac: Boolean, inherited: Boolean): KeyChord? {
        if (stroke.startsWith("double ")) {
            // "shift SHIFT": the modifier tapped twice.
            val key = KeyStroke.getKeyStroke(stroke.removePrefix("double "))?.keyCode ?: return null
            return KeyChord.doubleTap(key)
        }
        val strokes = stroke.split(" , ").map { KeyStroke.getKeyStroke(it.trim()) ?: return null }
        val chords = strokes.map { one ->
            val modifiers = one.modifiers
            var ctrl = modifiers and InputEvent.CTRL_DOWN_MASK != 0
            var meta = modifiers and InputEvent.META_DOWN_MASK != 0
            if (inherited) ctrl = meta.also { meta = ctrl }
            val shift = modifiers and InputEvent.SHIFT_DOWN_MASK != 0
            val alt = modifiers and InputEvent.ALT_DOWN_MASK != 0
            when {
                mac -> KeyChord(one.keyCode, control = meta, shift = shift, alt = alt, macControl = ctrl)
                meta -> return null
                else -> KeyChord(one.keyCode, control = ctrl, shift = shift, alt = alt)
            }
        }
        return if (chords.size == 1) chords[0] else chords[0].copy(then = chords[1])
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

    /**
     * The preset file: each of dittoCODE's keys the counterparts bind, as [bound] has them, then each the counterparts
     * leave alone whose own keys one of them takes (the same keys in its context, or a two-key chord's first key
     * anywhere), with its keys less those.
     */
    private fun made(file: String, source: String, bound: Map<String, List<KeyChord>>, mac: Boolean, dropped: List<String>): Made {
        val byId = ours.associateBy { it.id }
        for (id in bound.keys) require(id in byId) { "dittoCODE has no key $id" }
        val taken = bound.flatMap { (id, chords) -> chords.map { byId.getValue(id).group to it } }
        val lines = StringBuilder("# Made from $source by KeyPresetsTest (src/test/resources/keymaps). Do not edit.\n")
        for (key in ours) {
            val chords = bound[key.id] ?: key.defaults(mac).filterNot { chord -> taken.any { (group, other) -> clash(group, other, key.group, chord) } }
                .takeIf { it != key.defaults(mac) } ?: continue
            lines.append(key.id).append(" = ").append(chords.joinToString(", ")).append('\n')
        }
        return Made(file, lines.toString(), dropped)
    }

    /** Whether [a] in [aGroup] and [b] in [bGroup] cannot both run: the same keys in one group, or one starting the other anywhere. */
    fun clash(aGroup: String, a: KeyChord, bGroup: String, b: KeyChord): Boolean =
        (aGroup == bGroup && a == b) ||
            (!a.doubleTap && !b.doubleTap && (a.then == null) != (b.then == null) && a.first == b.first)

    private fun resource(name: String): String =
        KeyPresetSources::class.java.getResourceAsStream("/keymaps/$name")?.use { it.readBytes().decodeToString() } ?: error("no source $name")

    // Which command is which: dittoCODE's id, then the counterpart's, in the order their keys come.

    private val INTELLIJ: Map<String, List<String>> = linkedMapOf(
        "undo" to listOf("\$Undo"), "redo" to listOf("\$Redo"), "cut" to listOf("\$Cut"), "copy" to listOf("\$Copy"), "paste" to listOf("\$Paste"),
        "select-all" to listOf("\$SelectAll"), "save" to listOf("SaveAll"),
        "quick-search" to listOf("SearchEverywhere", "GotoAction"),
        "next-tab" to listOf("NextTab"), "previous-tab" to listOf("PreviousTab"), "close-tab" to listOf("CloseContent"),
        "preferences" to listOf("ShowSettings"),
        "larger-interface" to listOf("ZoomInIdeAction"), "smaller-interface" to listOf("ZoomOutIdeAction"), "interface-as-set" to listOf("ResetIdeScaleAction"),
        "left-panels" to listOf("ActivateProjectToolWindow"),
        "code/caret-left" to listOf("EditorLeft"), "code/caret-right" to listOf("EditorRight"),
        "code/caret-word-left" to listOf("EditorPreviousWord"), "code/caret-word-right" to listOf("EditorNextWord"),
        "code/caret-up" to listOf("EditorUp"), "code/caret-down" to listOf("EditorDown"),
        "code/line-start" to listOf("EditorLineStart"), "code/line-end" to listOf("EditorLineEnd"),
        "code/page-up" to listOf("EditorPageUp"), "code/page-down" to listOf("EditorPageDown"),
        "code/document-start" to listOf("EditorTextStart"), "code/document-end" to listOf("EditorTextEnd"),
        "code/select-left" to listOf("EditorLeftWithSelection"), "code/select-right" to listOf("EditorRightWithSelection"),
        "code/select-word-left" to listOf("EditorPreviousWordWithSelection"), "code/select-word-right" to listOf("EditorNextWordWithSelection"),
        "code/select-up" to listOf("EditorUpWithSelection"), "code/select-down" to listOf("EditorDownWithSelection"),
        "code/select-line-start" to listOf("EditorLineStartWithSelection"), "code/select-line-end" to listOf("EditorLineEndWithSelection"),
        "code/select-page-up" to listOf("EditorPageUpWithSelection"), "code/select-page-down" to listOf("EditorPageDownWithSelection"),
        "code/select-document-start" to listOf("EditorTextStartWithSelection"), "code/select-document-end" to listOf("EditorTextEndWithSelection"),
        "code/select-all" to listOf("\$SelectAll"),
        "code/scroll-up" to listOf("EditorScrollUp"), "code/scroll-down" to listOf("EditorScrollDown"),
        "code/wrap" to listOf("EditorToggleUseSoftWraps"),
        "code/add-caret-above" to listOf("EditorCloneCaretAbove"), "code/add-caret-below" to listOf("EditorCloneCaretBelow"),
        "code/select-next-occurrence" to listOf("SelectNextOccurrence"), "code/unselect-occurrence" to listOf("UnselectPreviousOccurrence"),
        "code/select-all-occurrences" to listOf("SelectAllOccurrences"), "code/caret-per-line" to listOf("EditorAddCaretPerSelectedLine"),
        "code/column-mode" to listOf("EditorToggleColumnMode"), "code/one-caret" to listOf("EditorEscape"),
        "code/move-lines-up" to listOf("MoveLineUp"), "code/move-lines-down" to listOf("MoveLineDown"),
        "code/duplicate-lines" to listOf("EditorDuplicate"), "code/delete-lines" to listOf("EditorDeleteLine"),
        "code/comment" to listOf("CommentByLineComment"), "code/block-comment" to listOf("CommentByBlockComment"),
        "code/new-line" to listOf("EditorEnter"), "code/line-break" to listOf("EditorStartNewLine"),
        "code/indent" to listOf("EditorTab"), "code/outdent" to listOf("EditorUnindentSelection"),
        "code/backspace" to listOf("EditorBackSpace"), "code/delete-word-before" to listOf("EditorDeleteToWordStart"),
        "code/delete" to listOf("EditorDelete|\$Delete"), "code/delete-word-after" to listOf("EditorDeleteToWordEnd"),
        "code/cut" to listOf("\$Cut"), "code/copy" to listOf("\$Copy"), "code/paste" to listOf("\$Paste"),
        "code/undo" to listOf("\$Undo"), "code/redo" to listOf("\$Redo"),
        "code/collapse-fold" to listOf("CollapseRegion"), "code/expand-fold" to listOf("ExpandRegion"),
        "code/collapse-all" to listOf("CollapseAllRegions"), "code/expand-all" to listOf("ExpandAllRegions"),
        "code/collapse-recursively" to listOf("CollapseRegionRecursively"), "code/expand-recursively" to listOf("ExpandRegionRecursively"),
        "code/fold-selection" to listOf("CollapseSelection"),
        "code/go-to-definition" to listOf("GotoDeclaration"), "code/find-usages" to listOf("FindUsages"), "code/rename" to listOf("RenameElement"),
        "code/introduce-variable" to listOf("IntroduceVariable"), "code/extract-function" to listOf("ExtractMethod"), "code/inline" to listOf("Inline"),
        "code/find" to listOf("Find"), "code/replace" to listOf("Replace"), "code/find-next" to listOf("FindNext"), "code/find-previous" to listOf("FindPrevious"),
        "code/find-in-files" to listOf("FindInPath"), "code/complete" to listOf("CodeCompletion"), "code/show-intentions" to listOf("ShowIntentionActions"),
    )

    /** IntelliJ's actions dittoCODE maps that no keymap gives keys (their gestures come from [INTELLIJ_GESTURES]). */
    private val INTELLIJ_UNBOUND = setOf("EditorCloneCaretAbove", "EditorCloneCaretBelow", "EditorToggleUseSoftWraps")

    /**
     * What IntelliJ's ModifierKeyDoubleClickHandler binds in its own code, with the multi-caret modifier (Ctrl, on macOS
     * Option) tapped twice and held: the key then pressed, by action.
     */
    private val INTELLIJ_GESTURES = mapOf("EditorCloneCaretAbove" to KeyEvent.VK_UP, "EditorCloneCaretBelow" to KeyEvent.VK_DOWN)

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
        "code/rename" to listOf("editor.action.rename"),
        "code/find" to listOf("actions.find"), "code/replace" to listOf("editor.action.startFindReplaceAction"),
        "code/find-next" to listOf("editor.action.nextMatchFindAction"), "code/find-previous" to listOf("editor.action.previousMatchFindAction"),
        "code/find-in-files" to listOf("workbench.action.findInFiles"), "code/complete" to listOf("editor.action.triggerSuggest"),
        "code/show-intentions" to listOf("editor.action.quickFix"),
    )
}
