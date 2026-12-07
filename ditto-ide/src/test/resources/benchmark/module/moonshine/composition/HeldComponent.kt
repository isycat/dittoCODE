package moonshine.composition

/**
 * A component told where the composition holding it stands: one of the engine's that places what it stands for, as a
 * camera places a view, whether an entity holds it or a composition. The world tells it as the composition comes into
 * it or moves to another world, and tells it null as the composition leaves.
 */
interface HeldComponent {
    fun heldBy(placement: Placement?)

    /**
     * Told the world that made it, as it is made and before its definition's values are set on it: so a value set by
     * path (an asset among the game's) is found through that world's services.
     */
    fun madeIn(world: moonshine.api.World) {}
}
