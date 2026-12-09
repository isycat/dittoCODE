package ditto.ide.structure

import kotlin.test.Test
import kotlin.test.assertEquals

/** Each language's outline, as IntelliJ's structure view and VS Code's Outline give it, with each name's range. */
class StructureTest {
    /** The outline as indented lines: kind, name, detail; each name's range checked to lie in its node's. */
    private fun outline(provider: StructureProvider, text: String, name: String = "file"): String = buildString {
        fun write(nodes: List<StructureNode>, depth: Int) {
            for (node in nodes) {
                append("  ".repeat(depth)).append(node.kind.name.lowercase()).append(' ').append(node.name)
                if (node.detail.isNotEmpty()) append(" | ").append(node.detail)
                append('\n')
                check(node.start <= node.nameStart && node.nameEnd <= node.end) { "${node.name}: name outside its range" }
                write(node.children, depth + 1)
            }
        }
        write(provider.structure(text, name), 0)
    }

    /** The text each top node's name range covers, where going to it puts the caret. */
    private fun names(provider: StructureProvider, text: String): List<String> = provider.structure(text, "file").map { text.substring(it.nameStart, it.nameEnd) }

    @Test
    fun goingToANodePutsTheCaretAtItsName() {
        assertEquals(listOf("Title", "One `code`"), names(MarkdownStructure, "# Title\n# One `code`"))
        assertEquals(listOf("\"a\""), names(JsonStructure, "{\"a\": 1}"))
        // A value that does not read stays in its key's node, so its problem shows on the key.
        assertEquals(9, JsonStructure.structure("{\"a\": tru, \"b\": 1}", "a.json").first().end)
        assertEquals(listOf("a", "b"), names(TomlStructure, "a = 1\n[b]"))
        assertEquals(listOf("Box", "make", "Names"), names(KotlinStructure, "class Box\nfun make() {}\ntypealias Names = Int"))
    }

    @Test
    fun markdownsHeadingsNestByLevel() {
        val text = """
            # Title
            text
            ## One `code`
            ### Deep
            ## Two
            #### Skipped a level
            # Second
        """.trimIndent()
        assertEquals("""
            heading Title | H1
              heading One code | H2
                heading Deep | H3
              heading Two | H2
                heading Skipped a level | H4
            heading Second | H1
        """.trimIndent() + "\n", outline(MarkdownStructure, text))
    }

    @Test
    fun jsonsKeysNestWithTheirValuesKinds() {
        val text = """
            {
              // A comment.
              "name": "ditto",
              "count": 3,
              "nested": { "on": true, "none": null },
              "list": [1, {"a": 1}, [2]],
              "broken":
            }
        """.trimIndent()
        assertEquals("""
            string name | "ditto"
            number count | 3
            object nested
              boolean on | true
              null none | null
            array list
              object 1
                number a | 1
              array 2
            key broken
        """.trimIndent() + "\n", outline(JsonStructure, text))
    }

    @Test
    fun yamlsKeysAndItemsNest() {
        val text = """
            name: ditto
            jobs:
              build:
                steps:
                  - run: one
                  - plain
                  - uses: two
            count: 3
            ---
            second: true
        """.trimIndent()
        assertEquals("""
            module Document 1
              string name | ditto
              object jobs
                object build
                  array steps
                    object 0
                      string run | one
                    object 2
                      string uses | two
              number count | 3
            module Document 2
              boolean second | true
        """.trimIndent() + "\n", outline(YamlStructure, text))
    }

    @Test
    fun tomlsTablesNestByTheirKeys() {
        val text = """
            title = "x"
            owner.name = 'me'

            [a.b]
            c = 1
            d = { e = true }

            [[bin]]
            name = "one"

            [[bin]]
            name = "two"

            [a]
            f = [1, { g = 2 }]
        """.trimIndent()
        assertEquals("""
            string title | "x"
            table owner
              string name | 'me'
            table a
              table b
                number c | 1
                table d
                  boolean e | true
              array f | 
                table 1
                  number g | 2
            array bin
              table 0
                string name | "one"
              table 1
                string name | "two"
        """.trimIndent().replace("f | \n", "f\n") + "\n", outline(TomlStructure, text))
    }

    @Test
    fun kotlinsDeclarationsNestInTheirContainers() {
        val text = """
            package p

            typealias Names = List<String>

            const val LIMIT = 3

            class Box(val size: Int, var name: String, other: Int) : Base() {
                constructor() : this(0, "", 0)
                private val inner = 1
                fun String.shout(times: Int = 1): String { fun local() {}; return this }
                companion object {
                    fun make(vararg items: Int) = Box()
                }
            }

            interface Shape
            enum class Colour { RED, GREEN { override fun toString() = "g" } }
            object Single
            val String.loud get() = uppercase()
        """.trimIndent()
        assertEquals("""
            type_alias Names |  = List<String>
            constant LIMIT
            class Box
              property size | : Int
              variable name | : String
              constructor constructor | ()
              property inner
              function String.shout | (times: Int): String
              object companion object
                function make | (vararg items: Int)
            interface Shape
            enum Colour
              enum_entry RED
              enum_entry GREEN
                function toString | ()
            object Single
            property String.loud
        """.trimIndent() + "\n", outline(KotlinStructure, text))
    }

    @Test
    fun markdownsFrontMatterIsNoHeadingAndAClosingRunNeedsASpace() {
        assertEquals("heading Title | H1\n", outline(MarkdownStructure, "---\ntitle: x\n---\n# Title\n"))
        assertEquals(listOf("C#", "Done"), names(MarkdownStructure, "# C#\n# Done ##\n"))
    }

    @Test
    fun tomlsImplicitTablesHoldTheirTablesAndAHalfTypedHeaderKeepsItsKeys() {
        val text = "[a.b]\nc = 1\n\n[pack\nname = \"x\"\n"
        val nodes = TomlStructure.structure(text, "Cargo.toml")
        assertEquals(text.indexOf("c = 1") + 5, nodes.first { it.name == "a" }.end)
        assertEquals("table a\n  table b\n    number c | 1\ntable [pack\n  string name | \"x\"\n", outline(TomlStructure, text))
    }

    @Test
    fun aKotlinScriptsDeclarationsAreItsFiles() {
        assertEquals("constant LIMIT\nfunction greet | ()\n", outline(KotlinStructure, "plugins { }\nconst val LIMIT = 1\nfun greet() {}\n", "build.gradle.kts"))
    }

    @Test
    fun kotlinsVisibilityIsAsItsModifiersSay() {
        val nodes = KotlinStructure.structure("class A(private val b: Int) {\n    protected fun c() {}\n    internal val d = 1\n    fun e() {}\n}\n", "A.kt")
        assertEquals(StructureVisibility.PUBLIC, nodes.single().visibility)
        assertEquals(listOf(StructureVisibility.PRIVATE, StructureVisibility.PROTECTED, StructureVisibility.INTERNAL, StructureVisibility.PUBLIC), nodes.single().children.map { it.visibility })
    }

    @Test
    fun rustsItemsAsRustAnalyzerOutlinesThem() {
        val text = """
            // é is two bytes, so offsets after it are counted as the text's own.
            mod shapes {
                pub struct Circle { radius: f64 }
                impl Circle {
                    pub fn area(&self) -> f64 { 3.14 * self.radius * self.radius }
                }
                enum Colour { Red, Green(u8) }
                // region: helpers
                const LIMIT: u32 = 3;
                macro_rules! twice { () => {} }
            }
        """.trimIndent()
        assertEquals("""
            module shapes
              struct Circle
                field radius | f64
              impl impl Circle
                function area | fn(&self) -> f64
              enum Colour
                enum_entry Red
                enum_entry Green
              constant LIMIT | u32
                region helpers
              macro twice
        """.trimIndent() + "\n", outline(RustStructure, text))
        // A comment before an item is its syntax node's first token, so rust-analyzer puts the region inside it.
        assertEquals(listOf("shapes"), names(RustStructure, text))
    }

    @Test
    fun slangsTypesHoldTheirMembers() {
        val text = """
            import lighting;

            struct Light {
                float3 colour;
                float strength;
                float3 lit(float3 albedo) { float k = strength; return colour * albedo * k; }
            }

            enum Mode { Lit, Unlit }

            static const float LIMIT = 4.0;

            [shader("fragment")]
            float4 shade(Light light, float2 uv : TEXCOORD) : SV_Target {
                float3 c = light.lit(float3(uv, 0));
                return float4(c, 1.0);
            }
        """.trimIndent()
        assertEquals("""
            struct Light
              field colour | float3
              field strength | float
              function lit | float3 (float3 albedo)
            enum Mode
              enum_entry Lit
              enum_entry Unlit
            constant LIMIT | float
            function shade | float4 (Light light, float2 uv : TEXCOORD)
        """.trimIndent() + "\n", outline(SlangStructure, text))
    }

    @Test
    fun noReaderThrowsOnTextHalfTyped() {
        val samples = mapOf(
            MarkdownStructure to "---\nx: 1\n---\n# A `b`\nSetext\n===\n## C ##\n",
            JsonStructure to "{ \"a\": [1, {\"b\": tru}], // c\n \"d\": {\"e\": null} }",
            YamlStructure to "a: 1\nb:\n  - c: [1, 2]\n  - {d: e}\n---\nf: &x g\nh: *x\n",
            TomlStructure to "a = 1\n[b.c]\nd = { e = [1, { f = 2 }] }\n[[g]]\nh = 'i'\n",
            SlangStructure to "struct A { float b; float c(int d) { return d; } }\nenum E { F, G }\nfloat4 h(A a) : SV_Target { return 1; }\n",
            RustStructure to "mod a { struct B { c: u8 } impl B { fn d(&self) -> u8 { 1 } } enum E { F(u8) } }\n// région: g\n",
            KotlinStructure to "class A(val b: Int) { fun c(d: Int): Int = d\n companion object { val e = 1 } }\nenum class F { G { } }\n",
        )
        for ((provider, text) in samples) for (end in 0..text.length) provider.structure(text.substring(0, end), "file")
    }
}
