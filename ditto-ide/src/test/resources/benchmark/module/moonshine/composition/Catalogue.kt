package moonshine.composition

import moonshine.api.Definition
import moonshine.api.Mesh
import moonshine.api.Transform
import kotlin.reflect.KClass

/** What a definition's type is: what it may list, and how the engine updates it. */
enum class KindCategory {
    /** Structure: components and other compositions, no update. */
    COMPOSITION,

    /** A passive thing: components only, no update. */
    OBJECT,

    /** An Object with no Kotlin object per instance: components only. */
    INSTANCED,

    /** An active thing: components and Behaviors, updated each frame. */
    ENTITY,
}

/**
 * Everything a world constructs or matches by class, which the game build finds and writes out (discovery,
 * docs/universal-composition.md): the constructors of the components, Behaviors, child compositions, instanced types
 * and Systems the engine makes, and the vanilla definitions. Game code never builds one; the engine's own tests do.
 */
class Catalogue {
    internal class Maker(val type: KClass<*>, val takesParameters: Boolean, val role: Role, val fits: ((List<Any?>) -> Boolean)? = null, val make: (List<Any?>) -> Any)

    enum class Role { COMPONENT, BEHAVIOR, COMPOSITION, INSTANCED }

    internal class Declared(val type: KClass<*>, val category: KindCategory, val definition: Definition, val parent: KClass<*>?)

    internal val makers = HashMap<KClass<*>, Maker>()
    internal val declared = HashMap<KClass<*>, Declared>()
    internal val systems = ArrayList<() -> Any>()

    init {
        // The engine's own components, which live in the world's columns rather than as objects.
        engine(Transform::class, takesParameters = false)
        engine(Mesh::class, takesParameters = true)
    }

    private fun engine(type: KClass<*>, takesParameters: Boolean) {
        makers[type] = Maker(type, takesParameters, Role.COMPONENT) { throw IllegalStateException("${type.simpleName} lives in the world's columns") }
    }

    /** A component type, constructed from an entry's parameters; [takesParameters] when its constructor has any. */
    fun <T : Any> component(type: KClass<T>, takesParameters: Boolean = false, make: (List<Any?>) -> T) = apply {
        makers[type] = Maker(type, takesParameters, Role.COMPONENT, make = make)
    }

    /** A Behavior type an Entity's definition may list. */
    fun <T : Any> behavior(type: KClass<T>, takesParameters: Boolean = false, make: (List<Any?>) -> T) = apply {
        makers[type] = Maker(type, takesParameters, Role.BEHAVIOR, make = make)
    }

    /** A composition type the engine constructs as a child of another composition. */
    fun <T : Any> composition(type: KClass<T>, takesParameters: Boolean = false, make: (List<Any?>) -> T) = apply {
        makers[type] = Maker(type, takesParameters, Role.COMPOSITION, make = make)
    }

    /** An instanced type, whose one object the engine constructs. */
    fun <T : Any> instanced(type: KClass<T>, make: () -> T) = apply {
        makers[type] = Maker(type, false, Role.INSTANCED) { make() }
    }

    /**
     * A component class of the game's own that its build found (an entity's component or Behaviour, made with
     * nothing), which every world the game runs in knows by its class's name: game code registers nothing.
     */
    fun gameComponent(type: KClass<*>, make: () -> Any) = apply {
        gameComponents += GameComponent(type, make)
    }

    /** One of [gameComponents]: its class, and how it is made. */
    class GameComponent(val type: KClass<*>, val make: () -> Any)

    /** The game's own component classes its build found, in the order found ([gameComponent]). */
    val gameComponents = ArrayList<GameComponent>()

    /**
     * A composition type of the game's own that its build found a level can place, made with nothing, as the editor
     * offers it to place ([placeable]). Its source file, by name, is [file] where known.
     */
    fun placeable(type: KClass<*>, file: String? = null) = apply {
        placeable += Placeable(type, file)
    }

    /** One of [placeable]: its class, and the name of the source file it is written in, where known. */
    class Placeable(val type: KClass<*>, val file: String?)

    /** The game's own composition types a level can place, in the order found ([placeable]). */
    val placeable = ArrayList<Placeable>()

    /** A System, constructed once per world. */
    fun system(make: () -> Any) = apply {
        systems += make
    }

    /**
     * A vanilla definition: [definition] of [category] for the game's class [type], which extends [parent]'s where the
     * parent class has a definition too.
     */
    fun define(type: KClass<*>, category: KindCategory, definition: Definition, parent: KClass<*>? = null) = apply {
        declared[type] = Declared(type, category, definition, parent)
    }

    /**
     * Where the constructors of types no line above names are found: on the JVM, the class's own constructors
     * ([Discovery]); on Native, the table the game build writes.
     */
    var constructors: ((KClass<*>) -> Constructor?)? = null

    /**
     * A type's constructor as [constructors] finds it: whether it takes parameters, how to call it, and, where it is
     * known, whether it takes the values an entry gives it ([fits]), which the game build checks without calling it.
     */
    class Constructor(val takesParameters: Boolean, val make: (List<Any?>) -> Any, val fits: ((List<Any?>) -> Boolean)? = null)

    /**
     * The classes in a Direct type's hierarchy that each declare a level of its definition, top first, which say where
     * each of its entries comes from ([DefinedEntry.origin]): on the JVM, found from the classes ([Discovery]). Unset (on
     * Native, where no editor shows where entries come from), every level is taken as the type's own.
     */
    var definers: ((KClass<*>) -> List<KClass<*>>)? = null

    /** What a type found by [constructors] is, by the engine base class it extends; a component when none. */
    var roleOf: (KClass<*>) -> Role? = { null }

    /** The game's vanilla bindings, where it has them: how the engine calls the game's own base types. */
    var vanilla: Vanilla? = null

    internal fun maker(type: KClass<*>): Maker? = makers[type] ?: constructors?.invoke(type)?.let { found ->
        Maker(type, found.takesParameters, roleOf(type) ?: Role.COMPONENT, found.fits, found.make).also { makers[type] = it }
    }

    internal fun takesParameters(type: KClass<*>): Boolean = maker(type)?.takesParameters ?: false

    /**
     * Whether one text written for [type] (`RobotArm::class("left")`) is its key, as the engine reads a definition,
     * rather than a parameter it is made with (`Mesh::class("models/dog.glb")`): so where it takes no parameters.
     */
    fun keyedByText(type: KClass<*>): Boolean = !takesParameters(vanilla?.engineComponent(type) ?: type)

    /**
     * Where the types no line above names are found by their stable id: on the JVM, among the game's classes
     * ([Discovery]); on Native, the table the game build writes.
     */
    var typeNamed: ((String) -> KClass<*>?)? = null

    /**
     * The composition type a level file names by [id], its stable id ([idOf]): one this catalogue makes or defines, or
     * one [typeNamed] finds; null for none, or for a type that is not a composition.
     */
    fun compositionNamed(id: String): KClass<*>? {
        val type = makers.keys.firstOrNull { it.qualifiedName == id } ?: declared.keys.firstOrNull { it.qualifiedName == id }
            ?: typeNamed?.invoke(id) ?: return null
        return type.takeIf { maker(it)?.role == Role.COMPOSITION || it in declared }
    }

    /** [type]'s stable id, which level files name it by: its Kotlin qualified name (docs/universal-composition.md). */
    fun idOf(type: KClass<*>): String = type.qualifiedName ?: throw IllegalArgumentException("$type has no qualified name, so a level cannot name it")

    /**
     * A composition of [type] made with no parameters, as a level file places one. A type whose constructors all take
     * some is made by the code that makes it, so this says so.
     */
    fun makeAlone(type: KClass<*>): Any {
        val maker = maker(type) ?: throw DefinitionException("${type.simpleName} has no constructor the engine can call")
        if (maker.takesParameters && maker.fits?.invoke(emptyList()) != true) {
            throw DefinitionException("${type.simpleName} is made with parameters, so a level cannot place it: code makes one, as `${type.simpleName}(...) into world at position`")
        }
        return maker.make(emptyList())
    }
}

/**
 * A game's vanilla bindings as the engine uses them (moonshine-bindings): what each of the game's own types is, and
 * how a world calls the game's instances. A world calls Direct instances (`moonshine-api`'s types) as ever beside them.
 */
interface Vanilla {
    /** What [type] is by the game base type it extends, as its bindings name it: a Behavior, a composition, instanced. */
    fun roleOf(type: KClass<*>): Catalogue.Role?

    /**
     * What a definition of [type] defines, by the bound base type it extends: a composition, an object, an entity or an
     * instanced type; null for a type no bound base covers.
     */
    fun categoryOf(type: KClass<*>): KindCategory?

    /** Whether [type] extends a bound System base type: a System the engine constructs once per world. */
    fun isSystem(type: KClass<*>): Boolean

    /** What is wrong with the bindings, each in words naming the member or type; a game's build fails on any. */
    fun problems(): List<String>

    /**
     * The engine's component the game's component type [type] is bound to (the game's `Transform` to moonshine's),
     * which a definition listing the game's type holds; null for a type bound to none.
     */
    fun engineComponent(type: KClass<*>): KClass<*>?

    /** How [world] calls the game's instances; [direct] calls those of `moonshine-api`'s types. */
    fun hooks(world: CompositionWorld, direct: Hooks): Hooks
}

/** A definition that does not resolve, naming the class and the entry. */
class DefinitionException(message: String) : IllegalArgumentException(message)
