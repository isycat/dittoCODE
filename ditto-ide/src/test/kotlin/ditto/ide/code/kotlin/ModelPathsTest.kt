package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A renamed model is renamed where definitions name it, and nowhere else. */
class ModelPathsTest {
    private val source = """
        package game

        import moonshine.api.*

        // models/coin.glb is the coin.
        class Coin(val value: Int) : Object() {
            override val definition = define {
                + Mesh::class("models/coin.glb")
                + Arm::class("left") {
                    + Mesh::class("models/arm.glb") at Vector3(1.0, 0.0, 0.0)
                }
            }
            val label = "models/coin.glb"
        }
    """.trimIndent()

    @Test
    fun meshEntriesFollowTheirModels() {
        val renamed = ModelPaths.renamed("Coin.kt", source, mapOf("models/coin.glb" to "models/money/coin.glb", "models/arm.glb" to "models/arms/left.glb"))
        assertEquals(
            source
                .replace("+ Mesh::class(\"models/coin.glb\")", "+ Mesh::class(\"models/money/coin.glb\")")
                .replace("\"models/arm.glb\"", "\"models/arms/left.glb\""),
            renamed,
        )
    }

    @Test
    fun aComponentsAssetNamedByPathFollowsIt() {
        val lamp = """
            class Lamp : Object() {
                override val definition = define {
                    + ConvexCollider::class with { collision = assetAt<ModelCollision>("prefabs/Lamp.collision") }
                }
                val note = "prefabs/Lamp.collision"
            }
        """.trimIndent()
        assertEquals(
            lamp.replace("assetAt<ModelCollision>(\"prefabs/Lamp.collision\")", "assetAt<ModelCollision>(\"shapes/Lamp.collision\")"),
            ModelPaths.renamed("Lamp.kt", lamp, mapOf("prefabs/Lamp.collision" to "shapes/Lamp.collision")),
        )
    }

    @Test
    fun aFileNamingNoneIsLeftAlone() {
        assertNull(ModelPaths.renamed("Coin.kt", source, mapOf("models/other.glb" to "models/else.glb")))
        assertNull(ModelPaths.renamed("Coin.kt", "val label = \"models/coin.glb\"", mapOf("models/coin.glb" to "models/money/coin.glb")))
    }
}
