package moonshine.api

/**
 * The definition of the game's own composition type [T], in vanilla authoring: one class beside the gameplay class,
 * which gameplay never names. The engine finds it and matches it by the instance's exact class.
 */
abstract class CompositionDefinition<T : Any> {
    abstract val definition: Definition
    protected fun define(block: DefinitionScope.() -> Unit): Definition = Definition.of(block)
}

/** The definition of the game's own Object or InstancedObject type [T], in vanilla authoring. */
abstract class ObjectDefinition<T : Any> {
    abstract val definition: Definition
    protected fun define(block: DefinitionScope.() -> Unit): Definition = Definition.of(block)
}

/** The definition of the game's own Entity type [T], in vanilla authoring. */
abstract class EntityDefinition<T : Any> {
    abstract val definition: Definition
    protected fun define(block: DefinitionScope.() -> Unit): Definition = Definition.of(block)
}
