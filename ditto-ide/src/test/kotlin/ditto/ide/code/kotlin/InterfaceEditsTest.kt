package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The interface editor's edits of interface code: what each writes, and that everything else stays as written. */
class InterfaceEditsTest {
    private val hud = """
        package game

        import androidx.compose.foundation.layout.Column
        import androidx.compose.foundation.layout.Row
        import androidx.compose.material3.Text
        import androidx.compose.runtime.Composable
        import moonshine.compose.game.UiBehaviour

        class Hud : UiBehaviour() {
            @Composable
            override fun Content() {
                Column {
                    Text("Goals") // the first line
                    Row { Text("a"); Text("b") }
                    Row {}
                    for (i in 0 until 3) Text("${'$'}i")
                    if (wide)
                        Text("wide")
                    else Text("narrow")
                }
            }
        }

        @Composable
        fun Badge() = Text("badge")
    """.trimIndent() + "\n"

    /** [call] put beside the first place [at] is written in the HUD; the text it makes, and that the call is where it says. */
    private fun inserted(at: String?, call: String, vararg imports: String, source: String = hud): String? {
        val start = if (at == null) -1 else source.indexOf(at).also { check(it >= 0) { at } }
        val written = InterfaceEdits.insert("Hud.kt", source, start, at?.length ?: 0, call, imports.toList()) ?: return null
        val text = KotlinIntentions.apply(source, written.change)
        assertEquals(call.lines().map { it.trim() }, text.substring(written.at, written.at + written.length).lines().map { it.trim() }, "the call is where it says it is")
        return text
    }

    @Test
    fun aCallGoesAfterTheOneChosenOnALineOfItsOwnAndItsImportAmongTheOthers() {
        val text = assertNotNull(inserted("Text(\"Goals\")", "Counter(\"Label\", 0)", "features.Counter", "androidx.compose.material3.Text"))
        assert("            Text(\"Goals\") // the first line\n            Counter(\"Label\", 0)\n            Row { Text" in text) { text }
        assertEquals(hud, text.replace("            Counter(\"Label\", 0)\n", "").replace("import features.Counter\n", ""), "after the call and its comment, at its indent; nothing else moved")
        assertEquals(1, Regex("import features.Counter\n").findAll(text).count(), "what it needs is imported, once")
        assertEquals(1, Regex("import androidx.compose.material3.Text\n").findAll(text).count(), "and what the file has is not imported again")
        assert(text.indexOf("import features.Counter") > text.indexOf("import androidx.compose.runtime.Composable")) { "in the imports' order" }
    }

    @Test
    fun aCallWrittenWithWhatItHoldsKeepsItFurtherInWhereverItGoes() {
        val button = "Button(onClick = {}) {\n    Text(\"Button\")\n}"
        val text = assertNotNull(inserted("Text(\"Goals\")", button, "androidx.compose.material3.Button", "androidx.compose.material3.Text"))
        assert(
            "            Text(\"Goals\") // the first line\n            Button(onClick = {}) {\n                Text(\"Button\")\n            }\n            Row { Text" in text,
        ) { text }
        assertEquals(1, Regex("import androidx.compose.material3.Text\n").findAll(text).count())
        // Into braces deeper in, and into another function at its own depth.
        val deeper = assertNotNull(inserted("Row {}", button))
        assert("            Row {\n                Button(onClick = {}) {\n                    Text(\"Button\")\n                }\n            }\n" in deeper) { deeper }
        assertEquals("Button", InterfaceEdits.called(button))
        // A slider keeps a number: named anew where the function has a value already, wherever the call writes it.
        val slider = "var value by remember { mutableFloatStateOf(0.5f) }\nSlider(value, { value = it })"
        val once = hud.replace("Text(\"Goals\") // the first line", "val value = 3\n            Text(\"Goals\") // the first line")
        val twice = assertNotNull(InterfaceEdits.insert("Hud.kt", once, once.indexOf("Row {}"), "Row {}".length, slider, listOf("androidx.compose.material3.Slider")))
        val made = KotlinIntentions.apply(once, twice.change)
        assertEquals("Slider(value2, { value2 = it })", made.substring(twice.at, twice.at + twice.length))
        assert("            Row {\n                var value2 by remember { mutableFloatStateOf(0.5f) }\n                Slider(value2, { value2 = it })\n            }\n" in made) { made }
    }

    @Test
    fun whatACallKeepsIsDeclaredOnTheLineBeforeItUnderANameTheFunctionDoesNotHave() {
        val field = "var text by remember { mutableStateOf(\"Text\") }\nBasicTextField(text, { text = it })"
        val needs = listOf("androidx.compose.foundation.text.BasicTextField", "androidx.compose.runtime.remember")
        val goals = "Text(\"Goals\")"

        /** The text [written] makes of [source], and the call it says it left there. */
        fun made(source: String, written: InterfaceEdits.Written?): Pair<String, String> {
            val text = KotlinIntentions.apply(source, assertNotNull(written).change)
            return text to text.substring(written.at, written.at + written.length)
        }
        // Beside a call: the declaration on the line before it at its indent, and the call itself the one left chosen.
        val (first, chosen) = made(hud, InterfaceEdits.insert("Hud.kt", hud, hud.indexOf(goals), goals.length, field, needs))
        assertEquals("BasicTextField(text, { text = it })", chosen)
        assert(
            "            Text(\"Goals\") // the first line\n            var text by remember { mutableStateOf(\"Text\") }\n            BasicTextField(text, { text = it })\n            Row { Text" in first,
        ) { first }
        assert("import androidx.compose.foundation.text.BasicTextField\n" in first && "import androidx.compose.runtime.remember\n" in first) { first }

        // A second one in the same function: the name is taken, so it is the next that is free, wherever the code writes it.
        val (second, again) = made(first, InterfaceEdits.insertBeside("Hud.kt", first, first.indexOf(goals), goals.length, true, field, needs))
        assertEquals("BasicTextField(text2, { text2 = it })", again)
        assert("        Column {\n            var text2 by remember { mutableStateOf(\"Text\") }\n            BasicTextField(text2, { text2 = it })\n            Text(\"Goals\") // the first line\n" in second) { second }
        val (third, more) = made(second, InterfaceEdits.insertInto("Hud.kt", second, second.indexOf("Row {}"), "Row {}".length, InterfaceEdits.Slot("content", true), field, needs))
        assertEquals("BasicTextField(text3, { text3 = it })", more)
        assert("            Row {\n                var text3 by remember { mutableStateOf(\"Text\") }\n                BasicTextField(text3, { text3 = it })\n            }\n" in third) { third }
        assertEquals(3, Regex("mutableStateOf\\(\"Text\"\\)").findAll(third).count(), "the text a field begins with is no name: it stays as written")

        // Another function has its own names: the same name is free there.
        val two = third.replace("fun Badge() = Text(\"badge\")", "fun Badge() {\n    Row {}\n}")
        val (fourth, other) = made(two, InterfaceEdits.insert("Hud.kt", two, two.lastIndexOf("Row {}"), "Row {}".length, field, needs))
        assertEquals("BasicTextField(text, { text = it })", other)
        assert("fun Badge() {\n    Row {\n        var text by remember { mutableStateOf(\"Text\") }\n        BasicTextField(text, { text = it })\n    }\n}" in fourth) { fourth }

        assertEquals("BasicTextField", InterfaceEdits.called(field), "it is named by its call, not by what it keeps")
        assertEquals("Box", InterfaceEdits.called("Box {\n}"))
        assertEquals("Counter", InterfaceEdits.called("Counter(\"Label\", 0)"))
    }

    @Test
    fun aCallGoesInsideOneThatTakesContentAfterWhatItHolds() {
        val text = assertNotNull(inserted("Column {", "Text(\"new\")"))
        assert("            else Text(\"narrow\")\n            Text(\"new\")\n        }\n" in text) { text }
        val empty = assertNotNull(inserted("Row {}", "Text(\"new\")"))
        assert("            Row {\n                Text(\"new\")\n            }\n" in empty) { empty }
        // Content written on one line is given lines, the semicolons that parted it going with it.
        val line = assertNotNull(inserted("Row { Text(\"a\"); Text(\"b\") }", "Text(\"new\")"))
        assert("            Row {\n                Text(\"a\")\n                Text(\"b\")\n                Text(\"new\")\n            }\n" in line) { line }
        val between = assertNotNull(inserted("Text(\"a\")", "Text(\"new\")"))
        assert("            Row {\n                Text(\"a\")\n                Text(\"new\")\n                Text(\"b\")\n            }\n" in between) { between }
    }

    @Test
    fun aCallPutIntoALazyListIsAnItemOfItAndBesideAnItemsContentItIsInThatItem() {
        val list = """
            @Composable
            fun Stock(names: List<String>) {
                LazyColumn(Modifier.fillMaxSize()) {
                    item { Text("Stock") }
                    items(names) { name ->
                        Text(name)
                    }
                }
            }
        """.trimIndent() + "\n"
        // Into the list: an item of its own after its others, the call chosen inside it.
        val into = assertNotNull(inserted("LazyColumn(Modifier.fillMaxSize()) {", "Text(\"new\")", source = list))
        assertEquals(list.replace("        }\n    }\n}", "        }\n        item {\n            Text(\"new\")\n        }\n    }\n}"), into)
        val component = assertNotNull(inserted("LazyColumn(Modifier.fillMaxSize()) {", "Panel {\n    Text(\"in\")\n}", source = list))
        assert("        item {\n            Panel {\n                Text(\"in\")\n            }\n        }\n    }\n}" in component) { component }
        // Moved into the list, from one of its items or from outside it, it is an item too.
        val start = list.indexOf("Text(name)")
        val moved = assertNotNull(InterfaceEdits.move("Hud.kt", list, start, "Text(name)".length, list.indexOf("LazyColumn("), "LazyColumn(Modifier.fillMaxSize()) {".length, InterfaceEdits.Place.INSIDE))
        val after = KotlinIntentions.apply(list, moved.change)
        assert("        items(names) { name ->\n        }\n        item {\n            Text(name)\n        }\n    }\n}" in after) { after }
        assertEquals("Text(name)", after.substring(moved.at, moved.at + moved.length), "the call moved is the one left chosen")
        // Beside what an item holds: in that item's content, as beside anything.
        val beside = assertNotNull(inserted("Text(name)", "Text(\"more\")", source = list))
        assertEquals(list.replace("            Text(name)\n", "            Text(name)\n            Text(\"more\")\n"), beside)
    }

    @Test
    fun aCallThatTakesContentIsWrittenWithItsBracesAtTheIndentOfItsPlace() {
        val text = assertNotNull(inserted("Row {}", "Box {\n}", "androidx.compose.foundation.layout.Box"))
        assert("            Row {\n                Box {\n                }\n            }\n" in text) { text }
    }

    @Test
    fun aLoopOrABranchWithoutBracesIsGivenThemToHoldBoth() {
        val loop = assertNotNull(inserted("Text(\"\$i\")", "Text(\"new\")"))
        assert("            for (i in 0 until 3) {\n                Text(\"\$i\")\n                Text(\"new\")\n            }\n" in loop) { loop }
        val then = assertNotNull(inserted("Text(\"wide\")", "Text(\"new\")"))
        assert("            if (wide) {\n                Text(\"wide\")\n                Text(\"new\")\n            } else Text(\"narrow\")\n" in then) { then }
        val otherwise = assertNotNull(inserted("Text(\"narrow\")", "Text(\"new\")"))
        assert("            else {\n                Text(\"narrow\")\n                Text(\"new\")\n            }\n" in otherwise) { otherwise }
    }

    @Test
    fun withNothingChosenItGoesAtTheEndOfTheFirstComposableFunction() {
        val text = assertNotNull(inserted(null, "Text(\"new\")"))
        assert("            else Text(\"narrow\")\n        }\n        Text(\"new\")\n    }\n" in text) { text }
        val empty = "import androidx.compose.runtime.Composable\n\n@Composable\nfun Empty() {\n}\n"
        assertEquals("import androidx.compose.runtime.Composable\n\n@Composable\nfun Empty() {\n    Text(\"new\")\n}\n", inserted(null, "Text(\"new\")", source = empty))
    }

    private val calls = """
        @Composable
        fun Panel() {
            Counter("Goals", count, Modifier.padding(4.dp))
            Counter(label = "Kicks", count = kicks)
            Row { Text("a") }
            Row() { Text("b") }
            Text(
                "long",
                color = Color.White,
            )
        }
    """.trimIndent() + "\n"

    /** The [calls] after [edit] on the call written as [at], and that the call is still where it says. */
    private fun edited(at: String, edit: (start: Int, length: Int) -> InterfaceEdits.Written?): String? {
        val written = edit(calls.indexOf(at).also { check(it >= 0) }, at.length) ?: return null
        val text = KotlinIntentions.apply(calls, written.change)
        assertEquals(calls.indexOf(at), written.at)
        assert(text.substring(written.at, written.at + written.length).let { it.startsWith(at.substringBefore('(').substringBefore(' ')) && (it.endsWith(")") || it.endsWith("}")) }) { text.substring(written.at, written.at + written.length) }
        return text
    }

    @Test
    fun whatACallIsGivenIsReadInTheOrderWritten() {
        fun given(at: String) = InterfaceEdits.arguments("Panel.kt", calls, calls.indexOf(at), at.length)?.map { (it.name ?: "") + "=" + it.text }
        assertEquals(listOf("=\"Goals\"", "=count", "=Modifier.padding(4.dp)"), given("Counter(\"Goals\", count, Modifier.padding(4.dp))"))
        assertEquals(listOf("label=\"Kicks\"", "count=kicks"), given("Counter(label = \"Kicks\", count = kicks)"))
        assertEquals(emptyList(), given("Row { Text(\"a\") }"), "content in braces is not among them")
        assertEquals(listOf("=\"long\"", "color=Color.White"), given("Text(\n        \"long\",\n        color = Color.White,\n    )"))
        assertNull(InterfaceEdits.arguments("Panel.kt", calls, 0, 3))
    }

    @Test
    fun aValueWrittenBringsTheImportsItNeedsAndTheCallIsFoundBelowThem() {
        val file = "package game\n\nimport androidx.compose.runtime.Composable\nimport androidx.compose.ui.unit.dp\n\n" + calls
        val kicks = "Counter(label = \"Kicks\", count = kicks)"
        val at = file.indexOf(kicks)
        val colour = "androidx.compose.ui.graphics.Color"
        val added = assertNotNull(InterfaceEdits.addArgument("Panel.kt", file, at, kicks.length, "tint", "Color(0xFF336699)", listOf(colour, "androidx.compose.ui.unit.dp")))
        val text = KotlinIntentions.apply(file, added.change)
        assertEquals(
            file.replace("import androidx.compose.runtime.Composable\n", "import androidx.compose.runtime.Composable\nimport $colour\n").replace("count = kicks)", "count = kicks, tint = Color(0xFF336699))"),
            text,
            "what the file imports already is not imported again",
        )
        assertEquals("Counter(label = \"Kicks\", count = kicks, tint = Color(0xFF336699))", text.substring(added.at, added.at + added.length))
        val set = assertNotNull(InterfaceEdits.setArgument("Panel.kt", file, at, kicks.length, 1, "Tone.Loud.ordinal", listOf("game.Tone", "sounds.Tone")))
        val written = KotlinIntentions.apply(file, set.change)
        assert("import sounds.Tone\n" in written && "import game.Tone" !in written) { "its own package's needs no import:\n$written" }
        assertEquals("Counter(label = \"Kicks\", count = Tone.Loud.ordinal)", written.substring(set.at, set.at + set.length))
    }

    @Test
    fun anArgumentIsWrittenOverAddedByNameAndTakenAway() {
        val goals = "Counter(\"Goals\", count, Modifier.padding(4.dp))"
        assertEquals(calls.replace("\"Goals\"", "\"Saves\""), edited(goals) { s, l -> InterfaceEdits.setArgument("Panel.kt", calls, s, l, 0, "\"Saves\"") })
        assertEquals(calls.replace("count, Modifier", "count * 2, Modifier"), edited(goals) { s, l -> InterfaceEdits.setArgument("Panel.kt", calls, s, l, 1, "count * 2") })
        assertNull(edited(goals) { s, l -> InterfaceEdits.setArgument("Panel.kt", calls, s, l, 3, "0") }, "it has no fourth")

        val kicks = "Counter(label = \"Kicks\", count = kicks)"
        assertEquals(calls.replace("count = kicks)", "count = kicks, modifier = Modifier)"), edited(kicks) { s, l -> InterfaceEdits.addArgument("Panel.kt", calls, s, l, "modifier", "Modifier") })
        assertEquals(calls.replace("Row { Text(\"a\") }", "Row(modifier = Modifier) { Text(\"a\") }"), edited("Row { Text(\"a\") }") { s, l -> InterfaceEdits.addArgument("Panel.kt", calls, s, l, "modifier", "Modifier") })
        assertEquals(calls.replace("Row() {", "Row(modifier = Modifier) {"), edited("Row() { Text(\"b\") }") { s, l -> InterfaceEdits.addArgument("Panel.kt", calls, s, l, "modifier", "Modifier") })

        assertEquals(calls.replace("label = \"Kicks\", ", ""), edited(kicks) { s, l -> InterfaceEdits.removeArgument("Panel.kt", calls, s, l, 0) })
        assertEquals(calls.replace(", count = kicks", ""), edited(kicks) { s, l -> InterfaceEdits.removeArgument("Panel.kt", calls, s, l, 1) })
        assertEquals(calls.replace(", Modifier.padding(4.dp)", ""), edited(goals) { s, l -> InterfaceEdits.removeArgument("Panel.kt", calls, s, l, 2) }, "the last given by its place")
        assertNull(edited(goals) { s, l -> InterfaceEdits.removeArgument("Panel.kt", calls, s, l, 0) }, "one before others given by place would change what they mean")
    }

    @Test
    fun oneOfTheValuesACallTakesAnyNumberOfIsWrittenAtItsPlaceAndTakenAway() {
        val goals = "Counter(\"Goals\", count, Modifier.padding(4.dp))"
        val kicks = "Counter(label = \"Kicks\", count = kicks)"
        assertEquals(calls.replace("Modifier.padding(4.dp))", "Modifier.padding(4.dp), last)"), edited(goals) { s, l -> InterfaceEdits.addItem("Panel.kt", calls, s, l, 3, "last") })
        assertEquals(calls.replace("\"Goals\", count", "\"Goals\", second, count"), edited(goals) { s, l -> InterfaceEdits.addItem("Panel.kt", calls, s, l, 1, "second") })
        assertEquals(calls.replace("Counter(\"Goals\"", "Counter(first, \"Goals\""), edited(goals) { s, l -> InterfaceEdits.addItem("Panel.kt", calls, s, l, 0, "first") })
        assertEquals(calls.replace("Counter(label", "Counter(first, label"), edited(kicks) { s, l -> InterfaceEdits.addItem("Panel.kt", calls, s, l, 0, "first") }, "before what is given by name")
        assertEquals(calls.replace("Row() {", "Row(first) {"), edited("Row() { Text(\"b\") }") { s, l -> InterfaceEdits.addItem("Panel.kt", calls, s, l, 0, "first") })
        assertNull(edited(goals) { s, l -> InterfaceEdits.addItem("Panel.kt", calls, s, l, 4, "far") }, "no place past the one after the last")
        assertNull(edited(kicks) { s, l -> InterfaceEdits.addItem("Panel.kt", calls, s, l, 1, "named") }, "nor one after what is given by name")

        assertEquals(calls.replace("\"Goals\", count", "count"), edited(goals) { s, l -> InterfaceEdits.removeItem("Panel.kt", calls, s, l, 0) }, "the others are each one place nearer")
        assertEquals(calls.replace("\"Goals\", count", "\"Goals\""), edited(goals) { s, l -> InterfaceEdits.removeItem("Panel.kt", calls, s, l, 1) })
        assertEquals(calls.replace(", Modifier.padding(4.dp)", ""), edited(goals) { s, l -> InterfaceEdits.removeItem("Panel.kt", calls, s, l, 2) })
        assertNull(edited(kicks) { s, l -> InterfaceEdits.removeItem("Panel.kt", calls, s, l, 0) }, "one given by name is no item")
        assertNull(edited(goals) { s, l -> InterfaceEdits.removeItem("Panel.kt", calls, s, l, 3) })
    }

    @Test
    fun whereACallCannotBePutNothingIsWritten() {
        assertNull(inserted("Text(\"badge\")", "Text(\"new\")"), "the whole of a function written as one expression")
        assertNull(InterfaceEdits.insert("Hud.kt", hud, hud.indexOf("class Hud"), 5, "Text(\"new\")", emptyList()), "no call is written there")
    }

    private val cards = """
        package game

        @Composable
        fun Screen() {
            Card("Scores", title = { Text("t") }) {
                Text("a")
            }
            Card("Empty")
            Panel
        }
    """.trimIndent() + "\n"

    /** [call] put into the content the call written as [at] gives its parameter [slot]. */
    private fun slotted(at: String, slot: String, last: Boolean, call: String): String? {
        val written = InterfaceEdits.insertInto("Screen.kt", cards, cards.indexOf(at).also { check(it >= 0) }, at.length, InterfaceEdits.Slot(slot, last), call, emptyList()) ?: return null
        val text = KotlinIntentions.apply(cards, written.change)
        assertEquals(call, text.substring(written.at, written.at + written.length), "the call is where it says it is")
        return text
    }

    @Test
    fun aCallGoesIntoTheContentAParameterIsGivenAndGivesItBracesWhereItHasNone() {
        val whole = "Card(\"Scores\", title = { Text(\"t\") }) {\n        Text(\"a\")\n    }"
        val last = assertNotNull(slotted(whole, "content", true, "Text(\"new\")"))
        assert("    Card(\"Scores\", title = { Text(\"t\") }) {\n        Text(\"a\")\n        Text(\"new\")\n    }\n    Card(\"Empty\")" in last) { last }
        val named = assertNotNull(slotted(whole, "title", false, "Text(\"new\")"))
        assert("    Card(\"Scores\", title = {\n        Text(\"t\")\n        Text(\"new\")\n    }) {\n        Text(\"a\")\n" in named) { named }
        // None given yet: braces after the call for the last parameter, by name in the parentheses for another.
        val after = assertNotNull(slotted("Card(\"Empty\")", "content", true, "Text(\"new\")"))
        assert("    Card(\"Empty\") {\n        Text(\"new\")\n    }\n    Panel\n" in after) { after }
        val byName = assertNotNull(slotted("Card(\"Empty\")", "title", false, "Text(\"new\")"))
        assert("    Card(\"Empty\", title = {\n        Text(\"new\")\n    })\n    Panel\n" in byName) { byName }
        assertEquals(
            listOf("title" to 1, null to 1),
            InterfaceEdits.contents("Screen.kt", cards, cards.indexOf(whole), whole.length)!!.map { it.parameter to it.holds },
        )
        assertEquals(emptyList(), InterfaceEdits.contents("Screen.kt", cards, cards.indexOf("Card(\"Empty\")"), 13)!!.map { it.parameter })
    }

    private val shop = """
        package game

        @Composable
        fun Shop(open: Boolean) {
            Column {
                // What it is called.
                // In two lines.
                Title("Shop") // the name

                Row(Modifier.padding(4.dp)) {
                    Icon()
                    Price(
                        amount = 3,
                        note = ${'"'}""
                            three
                              coins
                        ${'"'}"".trimIndent(),
                    )
                }

                Row { Icon(); Price(1); Text("each") }
                if (open) Text("open")
                Footer()
            }
        }
    """.trimIndent() + "\n"

    /** The shop's code after [edit] of the first place [at] is written; that what it says it wrote is [call] there. Null where it refuses. */
    private fun shopAfter(at: String, call: String? = at, edit: (start: Int, length: Int) -> InterfaceEdits.Written?): String? {
        val start = shop.indexOf(at).also { check(it >= 0) { at } }
        val written = edit(start, at.length) ?: return null
        val text = KotlinIntentions.apply(shop, written.change)
        if (call != null) assertEquals(call, text.substring(written.at, written.at + written.length).lines().first(), "what it wrote is where it says")
        return text
    }

    private fun at(what: String) = shop.indexOf(what).also { check(it >= 0) { what } }

    @Test
    fun aCallIsTakenOutWithItsLinesItsCommentsAndTheEmptyLineItLeaves() {
        val title = assertNotNull(shopAfter("Title(\"Shop\")", null) { start, length -> InterfaceEdits.remove("Shop.kt", shop, start, length) })
        assert("    Column {\n        Row(Modifier.padding(4.dp)) {\n" in title) { title }
        val row = assertNotNull(shopAfter("Row(Modifier.padding(4.dp)) {", null) { start, length -> InterfaceEdits.remove("Shop.kt", shop, start, length) })
        assert("        Title(\"Shop\") // the name\n\n        Row { Icon(); Price(1); Text(\"each\") }\n" in row) { row }
        val footer = assertNotNull(shopAfter("Footer()", null) { start, length -> InterfaceEdits.remove("Shop.kt", shop, start, length) })
        assert("        if (open) Text(\"open\")\n    }\n}\n" in footer) { footer }
        assertEquals(shop.replace("        Footer()\n", ""), footer, "nothing else moved")
        // Among others on a line, with what parted it from the next; the last of them, from the one before.
        fun line(what: String) = shopAfter(what, null) { start, length -> InterfaceEdits.remove("Shop.kt", shop, start, length) }
        assert("        Row { Price(1); Text(\"each\") }\n" in assertNotNull(InterfaceEdits.remove("Shop.kt", shop, at("Icon(); Price(1)"), 6)?.let { KotlinIntentions.apply(shop, it.change) })) { "the first" }
        assert("        Row { Icon(); Text(\"each\") }\n" in assertNotNull(line("Price(1)"))) { "the middle" }
        assert("        Row { Icon(); Price(1) }\n" in assertNotNull(line("Text(\"each\")"))) { "the last" }
        // The one thing a branch does is not taken from it.
        assertNull(line("Text(\"open\")"))
    }

    /** From where [first] begins in the shop's code, the characters to where [last] ends, the first place it is after that. */
    private fun through(first: String, last: String): Pair<Int, Int> {
        val start = at(first)
        return start to shop.indexOf(last, start).also { check(it >= 0) { last } } + last.length - start
    }

    @Test
    fun severalWrittenOneAfterAnotherAreTakenTogetherAsOneIs() {
        fun after(run: Pair<Int, Int>, edit: (Int, Int) -> InterfaceEdits.Written?) = edit(run.first, run.second)?.let { KotlinIntentions.apply(shop, it.change) }
        // The title and the row under it, with the title's comments and the empty lines the two leave.
        val top = through("Title(\"Shop\")", "trimIndent(),\n            )\n        }")
        assertEquals(2, InterfaceEdits.statements("Shop.kt", shop, top.first, top.second))
        val gone = assertNotNull(after(top) { start, length -> InterfaceEdits.remove("Shop.kt", shop, start, length) })
        assert("    Column {\n        Row { Icon(); Price(1); Text(\"each\") }\n        if (open) Text(\"open\")\n" in gone) { gone }
        // Those among others on a line, with what parted them from the next, or from the one before.
        val two = through("Icon(); Price(1)", "Price(1)")
        assertEquals(2, InterfaceEdits.statements("Shop.kt", shop, two.first, two.second))
        assert("        Row { Text(\"each\") }\n" in assertNotNull(after(two) { start, length -> InterfaceEdits.remove("Shop.kt", shop, start, length) }))
        val end = through("Price(1)", "Text(\"each\")")
        assert("        Row { Icon() }\n" in assertNotNull(after(end) { start, length -> InterfaceEdits.remove("Shop.kt", shop, start, length) }))
        val all = through("Icon(); Price(1)", "Text(\"each\")")
        assertEquals(3, InterfaceEdits.statements("Shop.kt", shop, all.first, all.second))
        assert("        Row {}\n" in assertNotNull(after(all) { start, length -> InterfaceEdits.remove("Shop.kt", shop, start, length) }))
        // Written again after themselves, the last of them: both, as written.
        val inner = through("Icon()\n", "trimIndent(),\n            )")
        val twice = assertNotNull(after(inner) { start, length -> InterfaceEdits.duplicate("Shop.kt", shop, start, length) })
        val written = shop.substring(inner.first, inner.first + inner.second)
        assert("            )\n            $written\n        }\n" in twice) { twice }
        // Moved together, comments and all, to stand after another, and into another, a line further in.
        val after = assertNotNull(after(top) { start, length -> InterfaceEdits.move("Shop.kt", shop, start, length, at("Footer()"), 8, InterfaceEdits.Place.AFTER) })
        assert("    Column {\n        Row { Icon(); Price(1); Text(\"each\") }\n        if (open) Text(\"open\")\n        Footer()\n        // What it is called.\n        // In two lines.\n        Title(\"Shop\") // the name\n\n        Row(Modifier.padding(4.dp)) {\n            Icon()\n" in after) { after }
        assert(after.endsWith("            )\n        }\n    }\n}\n")) { after }
        val bottom = through("if (open) Text(\"open\")", "Footer()")
        val into = assertNotNull(after(bottom) { start, length -> InterfaceEdits.move("Shop.kt", shop, start, length, at("Row(Modifier.padding(4.dp)) {"), 29, InterfaceEdits.Place.INSIDE) })
        assert("            )\n            if (open) Text(\"open\")\n            Footer()\n        }\n\n        Row { Icon(); Price(1); Text(\"each\") }\n    }\n}\n" in into) { into }
        // Where they stand already, or by one of themselves: nothing.
        assertNull(after(bottom) { start, length -> InterfaceEdits.move("Shop.kt", shop, start, length, at("Row { Icon()"), 5, InterfaceEdits.Place.AFTER) }, "they stand after it already")
        assertNull(after(top) { start, length -> InterfaceEdits.move("Shop.kt", shop, start, length, at("Price(\n"), 6, InterfaceEdits.Place.AFTER) }, "it is one of what they hold")
        // Put in a container together, which stands where they stood, under the comments that were the first's.
        val boxed = assertNotNull(after(bottom) { start, length -> InterfaceEdits.wrap("Shop.kt", shop, start, length, "Box", emptyList()) })
        assert("        Row { Icon(); Price(1); Text(\"each\") }\n        Box {\n            if (open) Text(\"open\")\n            Footer()\n        }\n    }\n}\n" in boxed) { boxed }
        // What was counted is found again where a change left it: from the first's beginning to the last's end.
        val moved = assertNotNull(InterfaceEdits.move("Shop.kt", shop, top.first, top.second, at("Footer()"), 8, InterfaceEdits.Place.AFTER))
        val length = assertNotNull(InterfaceEdits.through("Shop.kt", after, moved.at, 2))
        val both = after.substring(moved.at, moved.at + length)
        assert(both.startsWith("Title(\"Shop\") // the name\n\n        Row(Modifier.padding(4.dp)) {") && both.endsWith("            )\n        }")) { both }
        assertEquals("Title(\"Shop\")", after.substring(moved.at, moved.at + assertNotNull(InterfaceEdits.through("Shop.kt", after, moved.at, 1))))
        assertNull(InterfaceEdits.through("Shop.kt", after, moved.at, 3), "nothing follows the two")
        assertNull(InterfaceEdits.through("Shop.kt", after, moved.at + 1, 1), "no statement begins there")
        // One call alone is no run, nor are two that different braces hold.
        assertNull(InterfaceEdits.statements("Shop.kt", shop, at("Footer()"), 8))
        val apart = through("Title(\"Shop\")", "Icon()")
        assertNull(InterfaceEdits.statements("Shop.kt", shop, apart.first, apart.second))
    }

    @Test
    fun theOnlyThingBetweenBracesLeavesThemEmpty() {
        val one = "@Composable\nfun A() {\n    Row { Text(\"a\") }\n    Row { it -> Text(\"b\") }\n    Box {\n        Text(\"c\")\n    }\n}\n"
        fun without(what: String) = InterfaceEdits.remove("A.kt", one, one.indexOf(what), what.length)?.let { KotlinIntentions.apply(one, it.change) }
        assert("    Row {}\n" in assertNotNull(without("Text(\"a\")")))
        assert("    Row { it -> }\n" in assertNotNull(without("Text(\"b\")")))
        assert("    Box {\n    }\n" in assertNotNull(without("Text(\"c\")")))
    }

    @Test
    fun aCallIsWrittenAgainAfterItselfWithAllItHolds() {
        val title = assertNotNull(shopAfter("Title(\"Shop\")") { start, length -> InterfaceEdits.duplicate("Shop.kt", shop, start, length) })
        assert("        Title(\"Shop\") // the name\n        Title(\"Shop\")\n\n" in title) { title }
        val row = assertNotNull(shopAfter("Row(Modifier.padding(4.dp)) {") { start, length -> InterfaceEdits.duplicate("Shop.kt", shop, start, length) })
        val whole = shop.substring(at("Row(Modifier.padding(4.dp)) {"), at("        }\n\n        Row { Icon()") + 9)
        assertEquals(2, Regex(Regex.escape(whole)).findAll(row).count(), "all it holds, as written, the string of several lines too")
        val price = assertNotNull(shopAfter("Price(1)") { start, length -> InterfaceEdits.duplicate("Shop.kt", shop, start, length) })
        assert("        Row {\n            Icon()\n            Price(1)\n            Price(1)\n            Text(\"each\")\n        }\n" in price) { price }
    }

    @Test
    fun aCallMovesBeforeAfterOrIntoAnotherWithItsCommentsAndItsNewIndent() {
        fun moved(what: String, to: String, place: InterfaceEdits.Place, slot: InterfaceEdits.Slot? = null) =
            shopAfter(what, what.lines().first()) { start, length -> InterfaceEdits.move("Shop.kt", shop, start, length, at(to), to.length, place, slot) }
        // Down past its neighbour: its comments go with it, and the empty line it stood before stays one.
        val down = assertNotNull(moved("Title(\"Shop\")", "Row { Icon(); Price(1); Text(\"each\") }", InterfaceEdits.Place.AFTER))
        assert("    Column {\n        Row(Modifier.padding(4.dp)) {\n" in down) { down }
        assert("        Row { Icon(); Price(1); Text(\"each\") }\n        // What it is called.\n        // In two lines.\n        Title(\"Shop\") // the name\n        if (open)" in down) { down }
        // Into another, a line further in, after what it holds; the string of several lines it gives is left as it is.
        val into = assertNotNull(moved("Footer()", "Row(Modifier.padding(4.dp)) {", InterfaceEdits.Place.INSIDE))
        assert("            )\n            Footer()\n        }\n" in into && "        if (open) Text(\"open\")\n    }\n" in into) { into }
        val out = assertNotNull(moved("Price(\n", "Title(\"Shop\")", InterfaceEdits.Place.BEFORE))
        assert(
            "    Column {\n        Price(\n            amount = 3,\n            note = \"\"\"\n                    three\n                      coins\n                \"\"\".trimIndent(),\n        )\n        // What it is called.\n" in out,
        ) { out }
        assert("        Row(Modifier.padding(4.dp)) {\n            Icon()\n        }\n" in out) { out }
        // Among those written together on a line, each keeps what parts it from the next.
        val swapped = assertNotNull(moved("Text(\"each\")", "Icon(); Price(1)", InterfaceEdits.Place.BEFORE))
        assert("        Row { Text(\"each\"); Icon(); Price(1) }\n" in swapped) { swapped }
        val later = assertNotNull(shopAfter("Icon(); Price(1)", "Icon()") { start, _ -> InterfaceEdits.move("Shop.kt", shop, start, 6, at("Price(1)"), 8, InterfaceEdits.Place.AFTER) })
        assert("        Row { Price(1); Icon(); Text(\"each\") }\n" in later) { later }
        // Into one that takes content and has no braces yet, given the parameter that takes it.
        val braces = assertNotNull(moved("Footer()", "Title(\"Shop\")", InterfaceEdits.Place.INSIDE, InterfaceEdits.Slot("content", last = true)))
        assert("        Title(\"Shop\") {\n            Footer()\n        } // the name\n" in braces) { braces }
        // Where it stands already, into itself, into what takes nothing, or out of a branch: nothing.
        assertNull(moved("Footer()", "Footer()", InterfaceEdits.Place.AFTER))
        assertNull(moved("Row(Modifier.padding(4.dp)) {", "Icon()", InterfaceEdits.Place.AFTER))
        assertNull(moved("Footer()", "Title(\"Shop\")", InterfaceEdits.Place.INSIDE))
        assertNull(moved("Text(\"open\")", "Footer()", InterfaceEdits.Place.AFTER))
        assertNull(moved("Title(\"Shop\")", "Row(Modifier.padding(4.dp)) {", InterfaceEdits.Place.BEFORE), "it stands before it already")
    }

    @Test
    fun aCallIsWrittenBeforeOrAfterAnotherWhateverThatHolds() {
        fun beside(to: String, before: Boolean) =
            shopAfter(to, "Badge()") { start, length -> InterfaceEdits.insertBeside("Shop.kt", shop, start, length, before, "Badge()", listOf("parts.Badge")) }
        // Before one: above the comments that are its own.
        val above = assertNotNull(beside("Title(\"Shop\")", before = true))
        assert("    Column {\n        Badge()\n        // What it is called.\n        // In two lines.\n        Title(\"Shop\") // the name\n" in above) { above }
        assert(above.startsWith("package game\n\nimport parts.Badge\n")) { above }
        // After one that holds others: after its closing brace, not among what it holds.
        val under = assertNotNull(beside("Row(Modifier.padding(4.dp)) {", before = false))
        assert("            )\n        }\n        Badge()\n\n        Row { Icon(); Price(1); Text(\"each\") }\n" in under) { under }
        // After one with a comment on its line: the comment stays with it.
        val after = assertNotNull(beside("Title(\"Shop\")", before = false))
        assert("        Title(\"Shop\") // the name\n        Badge()\n\n        Row(Modifier.padding(4.dp)) {\n" in after) { after }
        // Before the first thing another holds: inside that, at its indent.
        val first = assertNotNull(beside("Icon()", before = true))
        assert("        Row(Modifier.padding(4.dp)) {\n            Badge()\n            Icon()\n" in first) { first }
        // By the one thing a branch does, braces are given to hold both; with no call named, nothing.
        val branch = assertNotNull(beside("Text(\"open\")", before = true))
        assert("        if (open) {\n            Badge()\n            Text(\"open\")\n        }\n" in branch) { branch }
        assertNull(InterfaceEdits.insertBeside("Shop.kt", shop, -1, 0, true, "Badge()", emptyList()))
    }

    @Test
    fun aCallIsPutInsideAContainerThatStandsWhereItStood() {
        val title = assertNotNull(shopAfter("Title(\"Shop\")", "Box {") { start, length -> InterfaceEdits.wrap("Shop.kt", shop, start, length, "Box", listOf("androidx.compose.foundation.layout.Box")) })
        assert("        // In two lines.\n        Box {\n            Title(\"Shop\")\n        } // the name\n" in title) { title }
        assert(title.startsWith("package game\n\nimport androidx.compose.foundation.layout.Box\n")) { title }
        val row = assertNotNull(shopAfter("Row(Modifier.padding(4.dp)) {", "Column {") { start, length -> InterfaceEdits.wrap("Shop.kt", shop, start, length, "Column", emptyList()) })
        assert("        Column {\n            Row(Modifier.padding(4.dp)) {\n                Icon()\n                Price(\n                    amount = 3,\n                    note = \"\"\"\n                    three\n" in row) { row }
        assert("                      coins\n                \"\"\".trimIndent(),\n                )\n            }\n        }\n" in row) { "the string's own lines are left as written: " + row }
        val one = assertNotNull(shopAfter("Price(1)", "Box { Price(1) }") { start, length -> InterfaceEdits.wrap("Shop.kt", shop, start, length, "Box", emptyList()) })
        assert("        Row { Icon(); Box { Price(1) }; Text(\"each\") }\n" in one) { one }
        val branch = assertNotNull(shopAfter("Text(\"open\")", "Box { Text(\"open\") }") { start, length -> InterfaceEdits.wrap("Shop.kt", shop, start, length, "Box", emptyList()) })
        assert("        if (open) Box { Text(\"open\") }\n" in branch) { branch }
    }
}
