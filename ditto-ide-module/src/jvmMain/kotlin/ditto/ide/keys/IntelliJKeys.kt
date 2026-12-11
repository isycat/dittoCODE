package ditto.ide.keys

import com.isycat.editormodule.Command
import ditto.ide.CODE_KEYS
import ditto.ide.IdeKeys
import ditto.ide.codeChords
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.KeyStroke
import javax.xml.parsers.DocumentBuilderFactory
import toolkit.appshell.keys.KeyChord

/**
 * IntelliJ IDEA's keymaps read as dittoCODE's keys: its own (resources ditto/ide/keys/intellij, from
 * platform/platform-resources/src/keymaps), which the IntelliJ IDEA preset is made of, and a person's own keymap file
 * over them. For each of dittoCODE's commands with a counterpart there, all of the counterpart's keys, in IntelliJ's
 * order; a command without one keeps its keys, less any a counterpart's keys take.
 */
object IntelliJKeys {
    /** One key a program binds: a command (by id) or an action (by its keymap key), its group (an action's context, "" for commands) and its defaults on a system. */
    class Key(val id: String, val group: String, val defaults: (mac: Boolean) -> List<KeyChord>)

    /** dittoCODE's commands and actions, in the keys page's order. */
    val ditto: List<Key> by lazy {
        (Command.STANDARD + Command.LEFT_PANELS).map { command -> Key(command.id, "", { mac -> if (mac) command.macDefaults ?: command.defaults else command.defaults }) } +
            IdeKeys.all.map { action ->
                // A code command's own keys for the system asked about, not the one this runs on.
                Key(action.key, action.context.id, { mac -> if (action.context == CODE_KEYS) codeChords(action.id, mac) else action.defaults })
            }
    }

    /** A keymap file's keyboard shortcuts by action, as written ("control alt S", "control K , control C", "double shift"); an action listed with none has none. */
    fun read(xml: String): Map<String, List<String>> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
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

    /**
     * IntelliJ's own keymaps for [system] ("windows", "macos", "linux-xwin", "linux-gnome", "linux-kde"), the one it
     * uses first, then its parents.
     */
    fun chain(system: String): List<Map<String, List<String>>> = when (system) {
        "windows" -> listOf("default")
        "macos" -> listOf("macos", "default")
        "linux-xwin" -> listOf("xwin", "default")
        else -> listOf(system.removePrefix("linux-"), "xwin", "default")
    }.map { read(resource(it)) }

    /**
     * The keys [keymaps], a keymap then its parents, give dittoCODE's commands that have a counterpart, and the
     * shortcuts that have no key here (a Windows key), by command. On macOS ([mac]) the keys taken from the keymap at
     * [inheritedFrom] and after swap Ctrl and Meta first, as IntelliJ's macOS keymap takes `$default`'s
     * (MacOSDefaultKeymap.convertShortcutFromParent).
     */
    fun bound(keymaps: List<Map<String, List<String>>>, mac: Boolean, inheritedFrom: Int): Pair<Map<String, List<KeyChord>>, List<String>> {
        val dropped = ArrayList<String>()
        val bound = LinkedHashMap<String, List<KeyChord>>()
        for ((ours, theirs) in COUNTERPARTS) {
            val chords = theirs.flatMap { named ->
                // "A|B": A where a keymap of the chain has it, else B.
                val action = named.split('|').firstOrNull { one -> keymaps.any { one in it } } ?: named.split('|').last()
                val at = keymaps.indexOfFirst { action in it }
                if (at < 0) require(action in UNBOUND) { "the keymaps name no action $action (for $ours)" }
                val strokes = if (at < 0) emptyList() else keymaps[at].getValue(action)
                val keys = strokes.mapNotNull { stroke -> chord(stroke, mac, inherited = mac && at >= inheritedFrom) ?: null.also { dropped += "$ours: $action $stroke" } }
                // ModifierKeyDoubleClickHandler gives an action its gesture where the keymap gives it no keys.
                val gesture = GESTURES[action]?.takeIf { keys.isEmpty() }?.let { held -> KeyChord.doubleTap(if (mac) KeyEvent.VK_ALT else KeyEvent.VK_CONTROL, held) }
                keys + listOfNotNull(gesture)
            }
            bound[ours] = chords.distinct()
        }
        return bound to dropped
    }

    /**
     * The keys of [keys] a keymap sets: each [bound] binds, as bound, then each it leaves alone whose own keys one
     * bound takes (the same keys in its group, or a two-key chord's first key anywhere), with its keys less those.
     */
    fun preset(bound: Map<String, List<KeyChord>>, keys: List<Key>, mac: Boolean): Map<String, List<KeyChord>> {
        val byId = keys.associateBy { it.id }
        for (id in bound.keys) require(id in byId) { "no key $id" }
        val taken = bound.flatMap { (id, chords) -> chords.map { byId.getValue(id).group to it } }
        val result = LinkedHashMap<String, List<KeyChord>>()
        for (key in keys) {
            result[key.id] = bound[key.id] ?: key.defaults(mac).filterNot { chord -> taken.any { (group, other) -> clash(group, other, key.group, chord) } }
                .takeIf { it != key.defaults(mac) } ?: continue
        }
        return result
    }

    /** [chords] as a keys file's lines, "id = chord, chord", as [KeyPresets.parse] reads them. */
    fun format(chords: Map<String, List<KeyChord>>): String = buildString {
        for ((id, keys) in chords) append(id).append(" = ").append(keys.joinToString(", ")).append('\n')
    }

    /**
     * Whether [a] in [aGroup] and [b] in [bGroup] cannot both run: the same keys in one group, or one starting the other
     * where both can be heard at once, in one group or where either is a program command ("", heard everywhere), as the
     * host's InputRouter waits on a two-key chord's first key.
     */
    fun clash(aGroup: String, a: KeyChord, bGroup: String, b: KeyChord): Boolean =
        (aGroup == bGroup && a == b) ||
            ((aGroup == bGroup || aGroup.isEmpty() || bGroup.isEmpty()) && !a.doubleTap && !b.doubleTap && (a.then == null) != (b.then == null) && a.first == b.first)

    /** [stroke] as a chord: Ctrl is Cmd on macOS, and Meta its Control; those [inherited] from a parent keymap swap them first. */
    private fun chord(stroke: String, mac: Boolean, inherited: Boolean): KeyChord? {
        if (stroke.startsWith("double ")) {
            // "shift SHIFT": the modifier tapped twice.
            val key = KeyStroke.getKeyStroke(swingStroke(stroke.removePrefix("double ")))?.keyCode ?: return null
            return KeyChord.doubleTap(key)
        }
        val strokes = stroke.split(" , ").map { KeyStroke.getKeyStroke(swingStroke(it)) ?: return null }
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

    /**
     * [stroke] as Swing's KeyStroke reads one: modifiers in lower case, the key's name in upper case. IntelliJ's own
     * keymaps write "control alt S", the files it saves for a person "ctrl alt s".
     */
    private fun swingStroke(stroke: String): String {
        val words = stroke.trim().split(' ').filter { it.isNotEmpty() }
        return (words.dropLast(1).map { it.lowercase() } + words.last().uppercase()).joinToString(" ")
    }

    private fun resource(name: String): String =
        IntelliJKeys::class.java.getResourceAsStream("intellij/$name.xml")?.use { it.readBytes().decodeToString() } ?: error("no IntelliJ keymap $name")

    // Which command is which: dittoCODE's id, then IntelliJ's actions, in the order their keys come.

    private val COUNTERPARTS: Map<String, List<String>> = linkedMapOf(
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
        "code/go-to-definition" to listOf("GotoDeclaration"), "code/find-usages" to listOf("FindUsages"), "code/go-to-implementation" to listOf("GotoImplementation"), "code/parameter-info" to listOf("ParameterInfo"), "code/go-to-symbol" to listOf("GotoSymbol"), "code/file-structure" to listOf("FileStructurePopup"), "code/rename" to listOf("RenameElement"),
        "code/introduce-variable" to listOf("IntroduceVariable"), "code/extract-function" to listOf("ExtractMethod"), "code/inline" to listOf("Inline"),
        "code/find" to listOf("Find"), "code/replace" to listOf("Replace"), "code/find-next" to listOf("FindNext"), "code/find-previous" to listOf("FindPrevious"),
        "code/find-in-files" to listOf("FindInPath"), "code/complete" to listOf("CodeCompletion"), "code/show-intentions" to listOf("ShowIntentionActions"),
    )

    /** IntelliJ's actions dittoCODE maps that no keymap gives keys (their gestures come from [GESTURES]). */
    private val UNBOUND = setOf("EditorCloneCaretAbove", "EditorCloneCaretBelow", "EditorToggleUseSoftWraps")

    /**
     * What IntelliJ's ModifierKeyDoubleClickHandler binds in its own code, with the multi-caret modifier (Ctrl, on macOS
     * Option) tapped twice and held: the key then pressed, by action.
     */
    private val GESTURES = mapOf("EditorCloneCaretAbove" to KeyEvent.VK_UP, "EditorCloneCaretBelow" to KeyEvent.VK_DOWN)
}
