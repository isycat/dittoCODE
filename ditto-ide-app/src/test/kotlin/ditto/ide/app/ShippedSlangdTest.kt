package ditto.ide.app

import toolkit.files.filePath
import ditto.ide.code.Place
import ditto.ide.code.slang.Slangd
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The slangd dittoCODE ships (build/slangd, as packaging takes it), run on this system: started for a project, it gives
 * a shader's problems, its module found in another directory, and writes no file. `smokeSlangd` runs it alone.
 */
class ShippedSlangdTest {
    @Test
    fun theShippedSlangdGivesAShadersProblems() = runBlocking {
        val command = assertNotNull(Slangd.command(), "slangd ships: ${System.getProperty("ditto.ide.slangd")}")
        val root = Files.createTempDirectory("slangd")
        try {
            root.resolve("shaders").createDirectories()
            root.resolve("shaders/lighting.slang").writeText("module lighting;\npublic struct Light { public float3 colour; public float strength; }\n")
            val shader = root.resolve("materials/glow.slang").apply { parent.createDirectories() }
            shader.writeText("import lighting;\nfloat4 glow(Light light) {\n    return float4(light.colour * light.strenth, 1.0);\n}\n")
            val before = Files.walk(java.nio.file.Path.of(command).parent.parent).use { it.toList() }.toSet()
            val server = assertNotNull(Slangd.start(root.filePath))
            assertTrue(server.started(), "slangd started: ${server.failure}")
            val file = shader.toAbsolutePath().normalize()
            server.opened(file.filePath, shader.readText())
            val found = withTimeout(60_000) { server.problems(file.filePath).first { it.isNotEmpty() } }
            assertEquals(listOf("'strenth' is not a member of 'Light'."), found.map { it.message })
            assertEquals(Place(2, 39), found.single().start)
            server.close()
            assertEquals(before, Files.walk(java.nio.file.Path.of(command).parent.parent).use { it.toList() }.toSet(), "slangd wrote nothing beside itself")
        } finally {
            Slangd.closeAll()
            root.toFile().deleteRecursively()
        }
    }
}
