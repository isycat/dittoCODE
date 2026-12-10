package ditto.ide.textmate

import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Makes TextMate colouring ready off the interface's thread, a language at a time as a code editor first asks for it,
 * so none holds the interface while it is: the grammars found (VS Code's own and its extensions', read from disk, which
 * takes seconds on a cold disk), the language's grammar read, every expression in it compiled, the tokenizer run over a
 * sample of the language, and where joni cannot read one of its expressions, Oniguruma started; all of it once the
 * program's first window has drawn (toolkit.ui.FirstPicture). Until a language is ready, a code editor shows its text plain, as VS Code shows a file's text before its
 * colours come.
 */
object TextMateWarmup {
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "ditto-ide-textmate").apply {
            isDaemon = true
            // Normal, as every Java thread must be: a safepoint waits for each, and one below normal holds the program.
            priority = Thread.NORM_PRIORITY
        }
    }

    private val ready = SharedCount()

    /**
     * Counts the languages made ready, so a code editor showing a stand-in looks again. Compose state, read on the
     * interface's thread.
     */
    val readyCount: Int get() = ready.value

    /**
     * Makes [language] (an id, as `kotlin`) ready off the interface's thread: the grammars found, its expressions
     * compiled, Oniguruma started where it needs it, and [grammar], the one the interface will colour with, made and run
     * over a sample of the language; then [done].
     */
    fun warm(language: String, grammar: () -> Grammar?, done: () -> Unit) = worker.execute {
        try {
            // Once the program's first window has drawn (toolkit.ui.FirstPicture): compiling a grammar's expressions
            // beside it took the cores the window is made and drawn on, the JIT's compiles of joni's loops among them.
            // Held with the spelling's reading of the project, the IDE's window drew 1324 -> 1120 ms and its file was
            // analysed 5414 -> 5099 ms (12-07, cloud, medians of 8 starts).
            toolkit.ui.FirstPicture.await()
            val grammars = Grammars.installed
            val scope = grammars.scopeOf(language)
            if (scope != null) {
                var native = false
                var embeds = false
                for (each in listOf(scope) + grammars.injectionsOf(scope)) {
                    grammars.raw(each)?.let { raw ->
                        eachExpression(raw) { if (OnigScanner.compile(it) == null) native = true }
                        if (includesOthers(raw)) embeds = true
                    }
                }
                // A grammar that takes in others' (Markdown's code blocks) may meet one Oniguruma reads at any line.
                if (native || embeds) Oniguruma.warm()
                val made = grammar()
                var state: StateStack? = null
                for (line in SAMPLES[language].orEmpty().lines()) state = made?.tokenizeLine(line, state)?.state
            }
        } catch (_: Exception) {
            // What failed here fails again where the editor reads the language, which then shows it plain.
        } finally {
            done()
            ready.add()
        }
    }

    /** Waits for every language asked for before now to be ready, as tests and work off the interface's thread may. */
    fun settle() {
        // The worker takes its tasks in turn: this one runs once those before it are done.
        worker.submit {}.get()
    }

    /**
     * Each expression a raw grammar holds, but those with back-references, which become expressions only as the text
     * they refer to is read.
     */
    private fun eachExpression(raw: Any?, visit: (String) -> Unit) {
        when (raw) {
            is Map<*, *> -> for ((key, value) in raw) {
                if (value is String && (key == "match" || key == "begin" || key == "end" || key == "while")) {
                    if (!BACK_REFERENCE.containsMatchIn(value)) visit(value)
                } else {
                    eachExpression(value, visit)
                }
            }
            is List<*> -> for (value in raw) eachExpression(value, visit)
        }
    }

    /** Whether a raw grammar includes another grammar, as `"include": "source.kotlin"` does, beyond its own rules. */
    private fun includesOthers(raw: Any?): Boolean = when (raw) {
        is Map<*, *> -> raw.any { (key, value) -> key == "include" && value is String && !value.startsWith("#") && !value.startsWith("$") || includesOthers(value) }
        is List<*> -> raw.any(::includesOthers)
        else -> false
    }

    private val BACK_REFERENCE = Regex("""\\\d""")

    /** A little of each language, the tokenizer run over it so its first lines on screen read at speed. */
    private val SAMPLES = mapOf(
        "kotlin" to """
            package com.example.sample

            import kotlin.math.max

            /** A doc comment with a [link] and @param tags. */
            @Suppress("UNUSED")
            class Sample<T : Any>(private val value: T, var count: Int = 0) : Comparable<Sample<T>> {
                override fun compareTo(other: Sample<T>): Int = count.compareTo(other.count)
                fun text(): String = "value ${'$'}value, count ${'$'}{count + 1}\n" + '\t' + ""${'"'}raw${'"'}""
                companion object { const val LIMIT = 0x7F_FF; val ratio = 1.5e3f }
            }
            // A line comment
            fun main() { val s = Sample("a"); if (s.count > 0 && s is Comparable<*>) println(max(1, 2)) else when (s.count) { 1 -> {} else -> {} } }
        """.trimIndent(),
        "rust" to """
            //! Crate docs
            use std::collections::HashMap;

            /// A doc comment
            #[derive(Debug, Clone)]
            pub struct Point<'a, T: Copy> { x: T, name: &'a str }

            impl<'a, T: Copy + std::fmt::Display> Point<'a, T> {
                pub fn new(x: T, name: &'a str) -> Self { Self { x, name } }
                fn show(&self) -> String { format!("{} {}", self.x, self.name) }
            }

            fn main() {
                let mut map: HashMap<&str, u32> = HashMap::new();
                map.insert("a", 0xFF_u32);
                let s = r#"raw "string""#; let c = 'c'; let b = b'b';
                match map.get("a") { Some(&v) if v > 1 => println!("{v}"), _ => {} }
                /* block */ unsafe { std::ptr::null::<u8>(); }
                macro_rules! m { (${'$'}e:expr) => { ${'$'}e }; }
            }
        """.trimIndent(),
        "json" to """
            {
              "name": "sample",
              "values": [1, -2.5e3, true, false, null],
              "nested": { "escaped": "a\"b\\cA", "url": "https://example.com" }
            }
        """.trimIndent(),
        "yaml" to """
            %YAML 1.2
            ---
            # A comment
            name: sample
            anchors: &anchor
              key: 'single'
              other: "double \" quoted"
              number: 12.5
              flag: true
              empty: ~
            list:
              - one
              - { a: 1, b: [2, 3] }
              - *anchor
            text: |
              a block
              of text
            folded: >-
              folded text
            ...
        """.trimIndent(),
        "toml" to """
            #:schema https://example.com/schema.json
            # A comment
            title = "sample \"quoted\" \u00E9"
            literal = 'C:\path'
            numbers = [1, -2.5e3, 0x7F, inf, nan]
            when = 1979-05-27T07:32:00Z
            text = ""${'"'}
            multi-line""${'"'}

            [table.sub]
            "quoted key".dotted = { inline = true, list = [1, 2] }

            [[array]]
            name = 'one'
        """.trimIndent(),
        "markdown" to """
            # Heading
            ## Second *heading*

            Some **bold**, _italic_, `code`, ~~struck~~ text with a [link](https://example.com "title") and <https://auto.link>.

            > A quote
            > - with a list

            1. One
            2. Two
               - nested
            - [ ] task

            | a | b |
            |---|:-:|
            | 1 | 2 |

            ```
            plain fence
            ```

            ---
            <div>html</div>
            ![image](a.png)
        """.trimIndent(),
        "slang" to """
            // A shader
            #include "common.slang"
            import sample.lighting;

            struct Light { float3 position; float4 color; };
            ConstantBuffer<Light> light;
            Texture2D<float4> albedo : register(t0);
            SamplerState linearSampler;

            [shader("fragment")]
            float4 fragmentMain(float2 uv : TEXCOORD0, float3 normal : NORMAL) : SV_Target
            {
                float4 base = albedo.Sample(linearSampler, uv);
                float shade = saturate(dot(normalize(normal), normalize(light.position)));
                for (int i = 0; i < 4; ++i) { shade *= 0.5f + 1e-3; }
                return base * light.color * shade;
            }
        """.trimIndent(),
    )
}

/**
 * Which languages of one registry's are ready to colour on the interface's thread, each made ready by [TextMateWarmup]
 * as it is first asked for, its grammar made by [grammar] then, so the interface finds it compiled.
 */
class ReadyGrammars(private val grammar: (String) -> Grammar?) {
    private val ready = ConcurrentHashMap.newKeySet<String>()
    private val asked = ConcurrentHashMap.newKeySet<String>()

    /** Whether [language] is ready; if not, it is made ready off the interface's thread. */
    fun ready(language: String): Boolean {
        if (language in ready) return true
        if (asked.add(language)) TextMateWarmup.warm(language, { grammar(language) }) { ready += language }
        return false
    }
}

/**
 * A count any thread adds to and the interface reads as Compose state. The state is made by the interface's thread at
 * its first read, never by the thread that adds: Compose state made on another thread while the interface composes is
 * newer than the snapshot it composes in, and reading it there throws.
 */
internal class SharedCount {
    private var count = 0

    @Volatile
    private var shown: MutableIntState? = null

    /** The count, as Compose state: read on the interface's thread, what reads it reads again once it is added to. */
    val value: Int
        get() = (shown ?: synchronized(this) { shown ?: mutableIntStateOf(count).also { shown = it } }).intValue

    /** Adds one, from any thread. */
    fun add() {
        var now = 0
        val state = synchronized(this) { now = ++count; shown }
        // Read by no one yet, there is no one to tell: the first read starts from the count.
        if (state != null) Snapshot.withMutableSnapshot { state.intValue = now }
    }
}
