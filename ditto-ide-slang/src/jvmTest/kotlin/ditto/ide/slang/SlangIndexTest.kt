package ditto.ide.slang

import ditto.ide.GivenSources
import java.nio.file.Files
import toolkit.files.filePath
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What a shader declares and sees, for the shader editor's completion and going to definitions. */
class SlangIndexTest {
    private val scratch = Files.createTempDirectory("ditto-slang-index")
    private val assets = scratch.resolve("assets").also { it.resolve("shaders/game").createDirectories() }
    private val engine = scratch.resolve("engine").also { it.resolve("render").createDirectories() }

    @AfterEach
    fun cleanUp() {
        scratch.toFile().deleteRecursively()
    }

    private fun names(text: String) = SlangDeclarationReader.read(text).symbols.map { "${it.kind} ${it.owner?.let { o -> "$o." } ?: ""}${it.name}: ${it.type}" }

    @Test
    fun typesFunctionsFieldsGlobalsLocalsAndImportsAreRead() {
        val text = """
            import render.material;
            #include "common.slang"
            // struct Commented { float no; };
            static const float PI = 3.14159;
            struct Glow : IThing {
                [Color] float4 tint;
                float a, b;
                float3 warm(float3 c) { return c * tint.rgb; }
            };
            enum class Mode { Off, On = 2 };
            typealias Colour = float3;
            ConstantBuffer<Glow> glow;
            [shader("fragment")]
            float4 fragmentMain(MaterialOut input, bool front : SV_IsFrontFace) : SV_Target {
                float3 base = glow.warm(input.colour);
                for (int i = 0; i < 4; i++) base *= 0.5;
                return float4(base, 1.0);
            }
        """.trimIndent()
        assertEquals(
            listOf(
                "CONSTANT PI: float",
                "TYPE Glow: ",
                "FIELD Glow.tint: float4",
                "FIELD Glow.a: float",
                "FIELD Glow.b: float",
                "FUNCTION Glow.warm: float3",
                "VARIABLE c: float3",
                "TYPE Mode: ",
                "CONSTANT Mode.Off: Mode",
                "CONSTANT Mode.On: Mode",
                "TYPE Colour: ",
                "VARIABLE glow: ConstantBuffer<Glow>",
                "FUNCTION fragmentMain: float4",
                "VARIABLE input: MaterialOut",
                "VARIABLE front: bool",
                "VARIABLE base: float3",
                "VARIABLE i: int",
            ),
            names(text),
        )
        val read = SlangDeclarationReader.read(text)
        assertEquals(listOf("render.material", "common.slang"), read.imports)
        val base = read.symbols.single { it.name == "base" }
        assertEquals(15, base.line)
        assertTrue(text.indexOf("return float4(base") in base.scope!!, "a local is seen to its body's end")
        assertTrue(text.indexOf("float3 warm") !in base.scope!!)
    }

    @Test
    fun publicDeclarationsAsTheEnginesModulesWriteThemAreReadAsThemselves() {
        val text = """
            module view;
            __exported import render.common;
            public struct ViewConstants {
                public float4 camera;
                public float3 positionAt(float2 uv) { return camera.xyz; }
            };
            public static const float NEAR = 0.1;
        """.trimIndent()
        assertEquals(
            listOf(
                "TYPE ViewConstants: ",
                "FIELD ViewConstants.camera: float4",
                "FUNCTION ViewConstants.positionAt: float3",
                "VARIABLE uv: float2",
                "CONSTANT NEAR: float",
            ),
            names(text),
        )
        assertEquals(listOf("render.common"), SlangDeclarationReader.read(text).imports)
    }

    @Test
    fun completionOffersWhatIsInScopeAndTheMembersOfWhatIsBeforeADot() {
        val text = """
            struct Light { float3 colour; float intensity; };
            struct Inputs { Light light; float4 tint; };
            ConstantBuffer<Inputs> inputs;
            float3 shade(float3 albedo) {
                float3 lit = albedo * inputs.light.;
                return li
            }
        """.trimIndent()
        val symbols = SlangDeclarationReader.read(text).symbols
        val members = SlangCompletions.at(text, text.indexOf("inputs.light.") + "inputs.light.".length, symbols)
        assertEquals(listOf("colour", "intensity"), members.map { it.text }.sorted(), "a chain resolves field by field")

        val typed = SlangCompletions.at(text, text.indexOf("return li") + "return li".length, symbols)
        assertEquals("lit", typed.first().text, "the local before what else starts so")
        assertTrue(typed.any { it.text == "Light" }, "a type holding what was typed is offered too")

        val vector = text.replace("inputs.light.;", "inputs.tint.;")
        val swizzles = SlangCompletions.at(vector, vector.indexOf("inputs.tint.") + "inputs.tint.".length, SlangDeclarationReader.read(vector).symbols)
        assertTrue(swizzles.map { it.text }.containsAll(listOf("x", "w", "rgb", "xyz")), "a vector's components: ${swizzles.map { it.text }}")
    }

    @Test
    fun aNameGoesToWhereItWasDeclaredInTheShaderOrAModuleItImports() {
        assets.resolve("shaders/game/tints.slang").writeText("module tints;\nimport render.light;\npublic float3 warm(float3 c) { return c; }\n")
        engine.resolve("render/light.slang").writeText("module light;\nstruct Sun {\n    float3 direction;\n};\n")
        val shader = assets.resolve("shaders/game/glow.slang")
        val text = "import tints;\nSun sun;\nfloat3 f(float3 x) { return warm(sun.direction) + x; }\n"
        val index = SlangIndex(assets.filePath, listOf(engine.filePath))
        val symbols = index.visible(shader.filePath, text)

        val warm = assertNotNull(SlangCompletions.definition(text, text.indexOf("warm("), symbols))
        assertEquals(assets.resolve("shaders/game/tints.slang").filePath, warm.file)
        assertEquals(3, warm.line)
        val sun = assertNotNull(SlangCompletions.definition(text, text.indexOf("Sun sun"), symbols), "a type from a module the module imports")
        assertEquals(engine.resolve("render/light.slang").filePath, sun.file)
        val direction = assertNotNull(SlangCompletions.definition(text, text.indexOf("direction"), symbols), "a field, through its variable's type")
        assertEquals(3, direction.line)
        val x = assertNotNull(SlangCompletions.definition(text, text.lastIndexOf("x;"), symbols), "a parameter, in the shader itself")
        assertEquals(null, x.file)
        assertEquals(text.indexOf("float3 x") + "float3 ".length, x.at)
    }

    /** A module a program gives from memory is imported and gone to as one on disk, a module it imports too, and read again as it changes. */
    @Test
    fun aModuleGivenFromMemoryIsImportedAndGoneTo() {
        val shader = assets.resolve("shaders/game/glow.slang").filePath
        val text = "import render.common;\nfloat3 f(Sun sun) { return warm(sun.direction); }\n"
        val index = SlangIndex(assets.filePath, emptyList())
        val sun = "module sun;\nstruct Sun { float3 direction; };\n"
        try {
            val given = GivenSources.give("engine", mapOf("render/common.slang" to "module common;\nimport sun;\nfloat3 warm(float3 c) { return c; }\n", "render/sun.slang" to sun))
            val symbols = index.visible(shader, text)
            val warm = assertNotNull(SlangCompletions.definition(text, text.indexOf("warm("), symbols))
            assertEquals(given.resolve("render/common.slang") to 3, warm.file to warm.line)
            assertEquals(given.resolve("render/sun.slang"), assertNotNull(SlangCompletions.definition(text, text.indexOf("Sun sun"), symbols)).file)
            GivenSources.give("engine", mapOf("render/common.slang" to "module common;\n\n\nfloat3 warm(float3 c) { return c; }\n"))
            assertEquals(4, assertNotNull(SlangCompletions.definition(text, text.indexOf("warm("), index.visible(shader, text))).line)
            assertTrue(!Files.exists(java.nio.file.Path.of(given.text)), "nothing is written")
        } finally {
            GivenSources.give("engine", emptyMap())
        }
        assertEquals(null, SlangCompletions.definition(text, text.indexOf("warm("), index.visible(shader, text)))
    }
}
