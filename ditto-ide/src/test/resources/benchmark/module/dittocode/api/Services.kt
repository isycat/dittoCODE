package dittocode.api

/** The world's sound: one per world ([World.service]). */
interface Audio {
    /** Plays the sound asset at [sound], a path among the game's assets ("sounds/coin.wav"), at [at] in the world. */
    fun play(sound: String, at: Vector3)
}

/**
 * The world's game tasks: coroutines on the game thread that wait in game time, so pausing or slowing the game pauses
 * or slows them too. A [Behavior] launches its own ([Behavior.launch]); they are cancelled when it is detached.
 */
interface Tasks {
    /** Starts [block] for [owner] at once, running it until it first waits. */
    fun launch(owner: Any, block: suspend () -> Unit): Job

    /** Waits [duration] of game time; zero or less waits for the next frame. Only inside a task. */
    suspend fun delay(duration: kotlin.time.Duration)

    /** Waits for the next frame. Only inside a task. */
    suspend fun nextFrame()

    /** Cancels every task [owner] launched that is still running. */
    fun cancelAll(owner: Any)
}

/** A launched game task. Cancelling it resumes it at once with a cancellation, so its `finally` blocks run. */
interface Job {
    /** Whether it has yet to finish: return, fail or be cancelled. */
    val isActive: Boolean

    fun cancel()

    /** Waits until it finishes. Only inside a task. */
    suspend fun join()
}

/**
 * The world's material parameter collections, as Unreal's: values every material importing a collection reads at
 * once, which the game sets while it runs. A collection is a Slang module, `collections/weather.slang`; its value
 * `weather.wetness` is set as `set("weather.wetness", 0.8f)`, and a colour as its four numbers.
 */
interface MaterialCollections {
    /** Sets the value at [path], `<collection>.<field>`: one number, or as many as the field holds. */
    fun set(path: String, vararg value: Float)

    /** The value the game set at [path]; null where it set none, so the collection's default draws. */
    operator fun get(path: String): FloatArray?

    /** Goes back to the collection's default at [path]. */
    fun clear(path: String)
}
