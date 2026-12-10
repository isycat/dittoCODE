package dittocode.composition

import dittocode.api.Composition
import dittocode.api.Entity
import dittocode.api.InstancedObject
import dittocode.api.Mesh
import dittocode.api.Object
import dittocode.api.ObjectInstance
import dittocode.api.Transform
import dittocode.api.Vector3
import dittocode.api.World
import kotlin.reflect.KClass

/**
 * The engine's record of one world: every kind and its packed instances, the hierarchy and placement of compositions
 * within compositions, and the order events are delivered in (docs/universal-composition.md, "The store"). It works on
 * the game's own objects through [hooks], so Direct and vanilla types share it.
 *
 * Every change takes the same path, whether gameplay, the editor or loading asks for it. A change asked for while an
 * event is delivered takes effect once that change's events are all delivered; events never nest. A destroyed
 * instance leaves queries at once and its storage at the end of the frame, so code may destroy what it is iterating.
 */
class CompositionStore(
    private val catalogue: Catalogue,
    /** How the store calls the game for each event. */
    val hooks: Hooks,
    /** The side of the cells [objectsNear] finds compositions by, in metres. */
    cellSize: Float = 8f,
) {
    private val grid = Grid(cellSize)

    /** The world game code is handed with each instance. */
    lateinit var face: World
        internal set

    private val kinds = ArrayList<Kind>()
    private val kindByClass = HashMap<KClass<*>, Kind>()
    private val resolvedByClass = HashMap<KClass<*>, ResolvedDefinition>()

    // Slots: the stable identity of an instance, which survives its kind packing its columns.
    private var slotKind = arrayOfNulls<Kind>(64)
    private var slotIndex = IntArray(64)
    internal var slotGeneration = IntArray(64)
    private var doomed = BooleanArray(64)
    private var freeSlots = IntArray(64)
    private var freeCount = 0
    private var slotCount = 0

    // The hierarchy and each child's placement relative to its parent (or to the world, per absolute property), by slot.
    private var parent = IntArray(64)
    private var firstChild = IntArray(64)
    private var lastChild = IntArray(64)
    private var nextSibling = IntArray(64)
    private var lpx = FloatArray(64)
    private var lpy = FloatArray(64)
    private var lpz = FloatArray(64)
    private var lqx = FloatArray(64)
    private var lqy = FloatArray(64)
    private var lqz = FloatArray(64)
    private var lqw = FloatArray(64)
    private var lsx = FloatArray(64)
    private var lsy = FloatArray(64)
    private var lsz = FloatArray(64)
    private var absolute = ByteArray(64)

    /** Rises each time the instance in a slot is placed anew. */
    private var placements = IntArray(64)

    /**
     * Rises whenever an instance comes into the world or leaves it: an engine system keeping a list of what it draws or
     * simulates looks the list over only when this changed.
     */
    var structure = 0L
        private set

    /** Events being delivered, and changes being made: a change asked for during an event waits in [requests]. */
    private var delivering = 0
    private var changing = 0
    private val requests = ArrayDeque<Request>()

    // Subscribers, swapped whole as they come and go, so one may close during delivery.
    private var createdListeners = emptyArray<(Any) -> Unit>()
    private var destroyedListeners = emptyArray<(Any) -> Unit>()

    private var systemList: List<Any> = emptyList()

    /** The Systems this world updates each frame, in the order the game declares them. */
    val systems: List<Any> get() = systemList

    private val cursor = InstanceCursor(this)
    private val allQueries = HashMap<KClass<*>, KindSequence<Any>>()
    private val withQueries = HashMap<List<KClass<*>>, KindSequence<Any>>()
    private val instanceQueries = HashMap<KClass<*>, InstanceSequence>()
    private val scratch = FloatArray(4)

    private sealed class Request {
        class Create(val obj: Any, val position: Vector3?, val prepare: HeldVisitor?, val parent: Any?) : Request()
        class Destroy(val obj: Any) : Request()
        class CreateAll(val type: KClass<*>, val poses: FloatArray) : Request()
        class DestroyInstance(val slot: Int, val generation: Int) : Request()
        class Move(val obj: Any, val to: CompositionStore) : Request()
    }

    /** A composition's content, made and resolved before anything of its parent is committed. */
    private class Planned(val obj: Any, val kind: Kind, val entry: Resolved, val children: Array<Planned>)

    /** Constructs the game's Systems and hands them this world: once, as the world starts. */
    fun start() {
        check(systemList.isEmpty()) { "this world has started" }
        systemList = catalogue.systems.map { make -> make().also(hooks::attachSystem) }
    }

    // ---- Changes ----

    /**
     * Puts [obj] and everything its definition contains into the world at [position]. [prepare], where given, is shown
     * each component object and Behavior as it is made, with its entries' path ([visitHeld]), before anything hears of
     * the instance: where a level gives an instance its own values, so its hooks see them. Beneath [parent], an
     * instance in this world, it stands at [position] from it, moves with it and goes when it goes, as what its
     * definition contains does.
     */
    fun create(obj: Any, position: Vector3?, prepare: HeldVisitor? = null, parent: Any? = null): Any {
        // A class with no definition, or one that does not resolve, fails here, also when the create waits.
        val kind = kindOf(obj)
        checkNotLive(obj, kind)
        require(parent == null || slotOf(parent) >= 0) { "${parent!!::class.simpleName} is not in this world, so nothing can be made beneath it" }
        if (delivering > 0) {
            requests.addLast(Request.Create(obj, position, prepare, parent))
            return obj
        }
        change { createNow(obj, kind, position?.x ?: 0f, position?.y ?: 0f, position?.z ?: 0f, prepare, parent) }
        return obj
    }

    /** [parent]'s slot, where it is an instance live in this world, as a composition is made beneath; else -1. */
    private fun slotOf(parent: Any): Int =
        hooks.placementOf(parent)?.takeIf { it.store === this && it.kind != null && !doomed[it.slot] }?.slot ?: -1

    fun destroy(obj: Any): Boolean {
        val placement = hooks.placementOf(obj)?.takeIf { it.store === this } ?: return false
        if (placement.kind == null || doomed[placement.slot]) return false
        if (delivering > 0) {
            doomed[placement.slot] = true
            requests.addLast(Request.Destroy(obj))
            return true
        }
        change { destroyNow(placement.slot) }
        return true
    }

    fun createAll(type: KClass<*>, positions: List<Vector3>) {
        val floats = positions.size * POSE_FLOATS
        // Written into the store's own array, grown as needed, so creating makes nothing once it has grown. Hooks
        // creating more while the array is being read from take arrays of their own.
        val poses = if (delivering > 0) FloatArray(floats) else {
            if (posesScratch.size < floats) posesScratch = FloatArray(floats)
            posesScratch
        }
        for (p in positions.indices) {
            val at = p * POSE_FLOATS
            poses[at] = positions[p].x; poses[at + 1] = positions[p].y; poses[at + 2] = positions[p].z
            poses[at + 3] = 0f; poses[at + 4] = 0f; poses[at + 5] = 0f
            poses[at + 6] = 1f; poses[at + 7] = 1f; poses[at + 8] = 1f; poses[at + 9] = 1f
        }
        createAllPosed(type, poses, floats)
    }

    /** The poses [createAll] writes, kept from one call to the next. */
    private var posesScratch = FloatArray(0)

    /**
     * Puts one instance of the instanced [type] into the world at each pose of [poses], [POSE_FLOATS] floats each:
     * position (x, y, z), rotation as a unit quaternion (x, y, z, w), and scale along each axis (x, y, z). As painted foliage or a level's
     * scattered rocks come in, whole, in one go.
     */
    fun createAllPosed(type: KClass<*>, poses: FloatArray) {
        require(poses.size % POSE_FLOATS == 0) { "poses come ${POSE_FLOATS} floats to an instance: ${poses.size} floats" }
        createAllPosed(type, poses, poses.size)
    }

    /** As [createAllPosed], from the first [floats] of [poses]. */
    private fun createAllPosed(type: KClass<*>, poses: FloatArray, floats: Int) {
        val kind = instancedKind(type)
        if (delivering > 0) {
            requests.addLast(Request.CreateAll(type, poses.copyOf(floats)))
            return
        }
        change { createAllNow(kind, poses, floats) }
    }

    internal fun destroyInstance(slot: Int, generation: Int): Boolean {
        if (slotGeneration[slot] != generation || slotKind[slot] == null || doomed[slot]) return false
        if (delivering > 0) {
            doomed[slot] = true
            requests.addLast(Request.DestroyInstance(slot, generation))
            return true
        }
        change { destroyNow(slot) }
        return true
    }

    /**
     * Moves [obj], live here, to [to], its state and contents intact and no hook of its own called: this world's
     * subscribers see each of them destroyed, [to]'s each created. Asked for during an event, it waits for its end.
     */
    fun move(obj: Any, to: CompositionStore) {
        val placement = hooks.placementOf(obj)?.takeIf { it.store === this } ?: return
        if (placement.kind == null) return
        check(!doomed[placement.slot]) { "${obj::class.simpleName} is being destroyed" }
        if (to === this) return
        if (delivering > 0) {
            requests.addLast(Request.Move(obj, to))
            return
        }
        change { moveNow(placement.slot, to) }
    }

    private inline fun change(block: () -> Unit) {
        changing++
        try {
            block()
        } finally {
            changing--
        }
        if (changing == 0) settle()
    }

    /** Makes the changes asked for during events, in the order asked, each with its own events. */
    private fun settle() {
        while (delivering == 0 && changing == 0) {
            val request = requests.removeFirstOrNull() ?: return
            changing++
            try {
                when (request) {
                    is Request.Create -> createNow(request.obj, kindOf(request.obj), request.position?.x ?: 0f, request.position?.y ?: 0f, request.position?.z ?: 0f, request.prepare, request.parent)
                    is Request.Destroy -> hooks.placementOf(request.obj)?.let { if (it.store === this && it.kind != null) destroyNow(it.slot) }
                    is Request.CreateAll -> createAllNow(instancedKind(request.type), request.poses)
                    is Request.DestroyInstance -> if (slotGeneration[request.slot] == request.generation && slotKind[request.slot] != null) destroyNow(request.slot)
                    is Request.Move -> hooks.placementOf(request.obj)?.let { if (it.store === this && it.kind != null && !doomed[it.slot]) moveNow(it.slot, request.to) }
                }
            } finally {
                changing--
            }
        }
    }

    private fun checkNotLive(obj: Any, kind: Kind) {
        check(kind.category != KindCategory.INSTANCED) { "${obj::class.simpleName} is instanced: `${obj::class.simpleName}::class into world at positions`" }
        val held = hooks.placementOf(obj) ?: return
        check(held.kind == null) {
            if (held.store === this) "${obj::class.simpleName} is already in this world" else "${obj::class.simpleName} is in another world: give it this one to move it"
        }
    }

    private fun createNow(obj: Any, kind: Kind, x: Float, y: Float, z: Float, prepare: HeldVisitor? = null, parent: Any? = null) {
        checkNotLive(obj, kind)
        // A parent gone while the create waited takes the request with it, as it would have taken what it made.
        val parentSlot = if (parent == null) -1 else slotOf(parent).also { if (it < 0) return }
        // Everything it contains is made and resolved first, so a failure leaves nothing half made.
        val children = plan(kind)
        commit(obj, kind, null, parentSlot, x, y, z, children, if (prepare == null) null else emptyList(), prepare)
    }

    private fun plan(kind: Kind): Array<Planned> {
        val children = kind.definition.children
        if (children.isEmpty()) return NOTHING_PLANNED
        return Array(children.size) { c ->
            val entry = children[c]
            val obj = make(entry)
            val childKind = kindOf(obj)
            checkNotLive(obj, childKind)
            Planned(obj, childKind, entry, plan(childKind))
        }
    }

    private fun commit(
        obj: Any,
        kind: Kind,
        entry: Resolved?,
        parentSlot: Int,
        x: Float,
        y: Float,
        z: Float,
        children: Array<Planned>,
        path: List<EntryStep>? = null,
        prepare: HeldVisitor? = null,
    ) {
        // The components and Behaviors are made into the next index before it is taken, so one failing takes nothing.
        kind.reserve()
        val i = kind.count
        try {
            makeComponents(kind, i)
            val behaviors = kind.definition.behaviors
            for (b in behaviors.indices) kind.behaviors[b][i] = make(behaviors[b].first)
            if (prepare != null) visitOwn(kind, i, path!!, prepare)
        } catch (failure: Throwable) {
            kind.clear(i)
            throw failure
        }
        val slot = newSlot()
        kind.add(slot)
        structure++
        slotKind[slot] = kind
        slotIndex[slot] = i
        val placement = Placement(this, slot).also {
            it.kind = kind
            it.index = i
        }
        kind.objects[i] = obj
        kind.placements[i] = placement
        kind.models?.let { it[i] = kind.defaultModel }
        link(slot, parentSlot)
        if (parentSlot < 0) {
            kind.px[i] = x; kind.py[i] = y; kind.pz[i] = z
            placed(slot)
        } else {
            placeLocally(slot, entry, x, y, z)
        }
        hold(kind, i, placement)
        hooks.attach(obj, placement, if (parentSlot < 0) null else slotKind[parentSlot]!!.objects[slotIndex[parentSlot]])
        for (b in kind.behaviors.indices) hooks.attachBehavior(kind.behaviors[b][i]!!, obj)
        // A composition's contents come into the world before it, each with its events.
        if (prepare == null) {
            for (child in children) commit(child.obj, child.kind, child.entry, slot, 0f, 0f, 0f, child.children)
        } else {
            val steps = childSteps(kind)
            for (c in children.indices) children[c].let { commit(it.obj, it.kind, it.entry, slot, 0f, 0f, 0f, it.children, path!! + steps[c], prepare) }
        }
        delivering++
        try {
            for (b in kind.behaviors.indices) hooks.behaviorAttached(kind.behaviors[b][i]!!)
            hooks.created(obj)
            val listeners = createdListeners
            for (l in listeners.indices) listeners[l](obj)
        } finally {
            delivering--
        }
    }

    private fun createAllNow(kind: Kind, poses: FloatArray, floats: Int = poses.size) {
        for (p in 0 until floats / POSE_FLOATS) {
            val at = p * POSE_FLOATS
            kind.reserve()
            val i = kind.count
            try {
                makeComponents(kind, i)
            } catch (failure: Throwable) {
                kind.clear(i)
                throw failure
            }
            val slot = newSlot()
            kind.add(slot)
            slotKind[slot] = kind
            slotIndex[slot] = i
            kind.models?.let { it[i] = kind.defaultModel }
            link(slot, -1)
            kind.px[i] = poses[at]; kind.py[i] = poses[at + 1]; kind.pz[i] = poses[at + 2]
            kind.qx[i] = poses[at + 3]; kind.qy[i] = poses[at + 4]; kind.qz[i] = poses[at + 5]; kind.qw[i] = poses[at + 6]
            kind.sx[i] = poses[at + 7]; kind.sy[i] = poses[at + 8]; kind.sz[i] = poses[at + 9]
            placed(slot)
            structure++
            delivering++
            try {
                hooks.instanceCreated(kind.typeObject!!, cursor.at(kind, i))
            } finally {
                delivering--
            }
        }
    }

    private fun destroyNow(slot: Int) {
        // The instance and its contents leave queries first; then its own event, then its contents', each after the change.
        doom(slot)
        deliverDestroyed(slot)
        letGo(slot)
        unlink(slot)
    }

    /** Takes the instance in [slot] and its contents out of queries; their storage goes at the end of the frame ([compact]). */
    private fun doom(slot: Int) {
        val kind = slotKind[slot]!!
        val i = slotIndex[slot]
        doomed[slot] = true
        structure++
        grid.remove(slot)
        if (!kind.dead[i]) {
            kind.dead[i] = true
            kind.deadCount++
        }
        var child = firstChild[slot]
        while (child >= 0) {
            doom(child)
            child = nextSibling[child]
        }
    }

    private fun deliverDestroyed(slot: Int) {
        val kind = slotKind[slot]!!
        delivering++
        try {
            val i = slotIndex[slot]
            if (kind.typeObject == null) {
                val obj = kind.objects[i]!!
                hooks.destroyed(obj)
                val listeners = destroyedListeners
                for (l in listeners.indices) listeners[l](obj)
                for (b in kind.behaviors.indices) hooks.behaviorDetached(kind.behaviors[b][i]!!)
            } else {
                hooks.instanceDestroyed(kind.typeObject, cursor.at(kind, i))
            }
        } finally {
            delivering--
        }
        var child = firstChild[slot]
        while (child >= 0) {
            deliverDestroyed(child)
            child = nextSibling[child]
        }
    }

    /** Lets the placements of the instance in [slot] and its contents go: reading them now says they were destroyed. */
    private fun letGo(slot: Int) {
        val kind = slotKind[slot]!!
        if (kind.typeObject == null) {
            kind.placements[slotIndex[slot]]?.kind = null
            hold(kind, slotIndex[slot], null)
        }
        var child = firstChild[slot]
        while (child >= 0) {
            letGo(child)
            child = nextSibling[child]
        }
    }

    /** Tells the components of the instance at [i] that are [HeldComponent]s where it stands: at [placement], or nowhere. */
    private fun hold(kind: Kind, i: Int, placement: Placement?) {
        for (column in kind.components) (column[i] as? HeldComponent)?.heldBy(placement)
    }

    private fun makeComponents(kind: Kind, i: Int) {
        val components = kind.definition.components
        for (c in components.indices) {
            val column = kind.columnOf[c]
            if (column >= 0) kind.components[column][i] = make(components[c])
        }
    }

    private fun make(entry: Resolved): Any {
        val maker = catalogue.maker(entry.type) ?: throw DefinitionException("${entry.type.simpleName} has no constructor the engine can call")
        return maker.make(entry.parameters).also { made ->
            (made as? HeldComponent)?.madeIn(face)
            val settings = entry.settings ?: return@also
            settings(made)
        }
    }

    // ---- Frames ----

    /** Updates the Systems, then every Entity and its Behaviors; what was destroyed leaves storage after. */
    fun update(dt: Float) {
        compact()
        for (s in systemList.indices) hooks.systemUpdate(systemList[s], dt)
        val kindCount = kinds.size
        for (k in 0 until kindCount) {
            val kind = kinds[k]
            if (kind.category != KindCategory.ENTITY) continue
            val count = kind.count
            for (i in 0 until count) {
                if (kind.dead[i]) continue
                hooks.update(kind.objects[i]!!, dt)
                for (b in kind.behaviors.indices) if (!kind.dead[i]) hooks.behaviorUpdate(kind.behaviors[b][i]!!, dt)
            }
        }
        compact()
    }

    /** Packs each kind's columns over the instances destroyed since the last time. */
    internal fun compact() {
        for (k in kinds.indices) {
            val kind = kinds[k]
            if (kind.deadCount == 0) continue
            var i = 0
            while (i < kind.count) {
                if (!kind.dead[i]) {
                    i++
                    continue
                }
                freeSlot(kind.slots[i])
                val last = kind.count - 1
                if (i != last) {
                    kind.moveInstance(last, i)
                    slotIndex[kind.slots[i]] = i
                }
                kind.clear(last)
                kind.count--
            }
            kind.deadCount = 0
        }
    }

    // ---- Kinds ----

    private fun kindOf(obj: Any): Kind {
        val type = obj::class
        kindByClass[type]?.let { return it }
        return register(Kind(kinds.size, resolvedFor(type, obj), null, obj))
    }

    private fun instancedKind(type: KClass<*>): Kind {
        kindByClass[type]?.let { return it }
        val maker = catalogue.maker(type)?.takeIf { it.role == Catalogue.Role.INSTANCED }
            ?: throw DefinitionException("${type.simpleName} is not an instanced type the game declares")
        val typeObject = maker.make(emptyList())
        return register(Kind(kinds.size, resolvedFor(type, typeObject), typeObject, typeObject))
    }

    /**
     * [type]'s definition as this world resolved it, its entries in the order written, each marked with the class it
     * comes from; null for a type the world has not taken an instance of.
     */
    fun entriesOf(type: KClass<*>): List<DefinedEntry>? = resolvedByClass[type]?.listed(catalogue)

    private fun resolvedFor(type: KClass<*>, obj: Any?): ResolvedDefinition {
        resolvedByClass[type]?.let { return it }
        val resolved = catalogue.resolvedOf(type, obj) { parent -> resolvedFor(parent, null) }
        // Its first instance has run every level of its class: the definition is whole, and kept for the next.
        if (type !in catalogue.declared) (obj as? Composition)?.definition?.complete() ?: (obj as? InstancedObject)?.definition?.complete()
        resolvedByClass[type] = resolved
        return resolved
    }

    private fun register(kind: Kind): Kind {
        kinds += kind
        kindByClass[kind.type] = kind
        if (kind.typeObject == null) {
            for (query in allQueries.values) if (query.type!!.isInstance(kind.witness)) query.kinds += kind
            for ((types, query) in withQueries) if (kind.lists(types)) query.kinds += kind
        } else {
            for (query in instanceQueries.values) if (query.type.isInstance(kind.witness)) query.kinds += kind
        }
        return kind
    }

    private fun Kind.lists(types: List<KClass<*>>) = types.all { type -> componentTypes.any { it == type } }

    // ---- Queries ----

    /** Every instance of [type] and its subclasses: one sequence per type, kept; iterating it allocates one iterator. */
    fun allOf(type: KClass<*>): Sequence<Any> = allQueries.getOrPut(type) {
        KindSequence<Any>(type).also { query -> for (kind in kinds) if (kind.typeObject == null && type.isInstance(kind.witness)) query.kinds += kind }
    }

    /** Every instance whose definition lists all of [components]. */
    fun withAll(components: List<KClass<*>>): Sequence<Any> = withQueries[components] ?: KindSequence<Any>(null).also { query ->
        for (kind in kinds) if (kind.typeObject == null && kind.lists(components)) query.kinds += kind
        withQueries[components.toList()] = query
    }

    /** Every instance of the instanced [type], each handed out as the one reused [ObjectInstance] for its step. */
    fun instancesOf(type: KClass<*>): Sequence<ObjectInstance> = instanceQueries.getOrPut(type) {
        InstanceSequence(type, cursor).also { query -> for (kind in kinds) if (kind.typeObject != null && type.isInstance(kind.typeObject)) query.kinds += kind }
    }

    /** Every composition within [radius] of ([x], [y], [z]), read from the grid cells the sphere reaches. */
    fun objectsNear(x: Float, y: Float, z: Float, radius: Float): List<Any> {
        val found = ArrayList<Any>()
        val r2 = radius * radius
        val x0 = grid.cell(x - radius); val x1 = grid.cell(x + radius)
        val y0 = grid.cell(y - radius); val y1 = grid.cell(y + radius)
        val z0 = grid.cell(z - radius); val z1 = grid.cell(z + radius)
        val cells = (x1 - x0 + 1).toLong() * (y1 - y0 + 1) * (z1 - z0 + 1)
        if (cells > size) {
            // A sphere over more cells than there are instances: reading each instance once is less.
            for (k in kinds.indices) {
                val kind = kinds[k]
                if (kind.typeObject != null) continue
                for (i in 0 until kind.count) if (!kind.dead[i] && within(kind, i, x, y, z, r2)) found += kind.objects[i]!!
            }
            return found
        }
        for (cx in x0..x1) for (cy in y0..y1) for (cz in z0..z1) {
            var slot = grid.first(cx, cy, cz)
            while (slot >= 0) {
                val kind = slotKind[slot]!!
                val i = slotIndex[slot]
                if (within(kind, i, x, y, z, r2)) found += kind.objects[i]!!
                slot = grid.after(slot)
            }
        }
        return found
    }

    private fun within(kind: Kind, i: Int, x: Float, y: Float, z: Float, r2: Float): Boolean {
        val dx = kind.px[i] - x
        val dy = kind.py[i] - y
        val dz = kind.pz[i] - z
        return dx * dx + dy * dy + dz * dz <= r2
    }

    fun onCreated(fn: (Any) -> Unit): AutoCloseable {
        createdListeners += fn
        return AutoCloseable { createdListeners = createdListeners.without(fn) }
    }

    fun onDestroyed(fn: (Any) -> Unit): AutoCloseable {
        destroyedListeners += fn
        return AutoCloseable { destroyedListeners = destroyedListeners.without(fn) }
    }

    private fun Array<(Any) -> Unit>.without(fn: (Any) -> Unit): Array<(Any) -> Unit> {
        val at = indexOfFirst { it === fn }
        return if (at < 0) this else (take(at) + drop(at + 1)).toTypedArray()
    }

    /** [obj]'s component of [type] keyed [key], or null when its definition lists none. */
    fun componentOf(obj: Any, type: KClass<*>, key: String?): Any? {
        val placement = hooks.placementOf(obj)?.takeIf { it.store === this } ?: return null
        val kind = placement.kind ?: return null
        return componentAt(kind, placement.index, type, key, placement)
    }

    /**
     * The instance in [slot] of [generation], as a [ComponentVisitor] names it and [generationAt] tells, as a handle that
     * stays valid until it is destroyed; null where the slot holds no live instance of an instanced type
     * ([createAllPosed]), or holds another since. For an engine system acting on an instance one of its components
     * stands for, as an effect that plays out takes its instance with it.
     */
    fun instanceAt(slot: Int, generation: Int): ObjectInstance? {
        val kind = slotKind.getOrNull(slot) ?: return null
        if (kind.category != KindCategory.INSTANCED || slotGeneration[slot] != generation || kind.dead[slotIndex[slot]]) return null
        return KeptInstance(this, slot, generation)
    }

    /** Which of the instances [slot] has held is in it now: what tells one met there from another that came after it. */
    fun generationAt(slot: Int): Int = slotGeneration.getOrElse(slot) { -1 }

    /**
     * The component of [type] the instance in [slot] holds, as a [ComponentVisitor] names it (an instanced type's
     * instances too); null where it holds none or the slot holds nothing live.
     */
    fun componentAt(slot: Int, type: KClass<*>): Any? {
        val kind = slotKind.getOrNull(slot) ?: return null
        val i = slotIndex[slot]
        if (kind.dead[i]) return null
        for (c in kind.components.indices) {
            val component = kind.components[c][i] ?: continue
            if (type.isInstance(component)) return component
        }
        return null
    }

    /** The type of the composition in [slot], as a [ComponentVisitor] names it, an instanced kind's instances' too; null where the slot holds nothing. */
    fun typeAt(slot: Int): KClass<*>? = slotKind.getOrNull(slot)?.type

    /** The slot of the composition that holds the one in [slot], as a [ComponentVisitor] names it; -1 for none. */
    fun parentSlot(slot: Int): Int = if (slotKind.getOrNull(slot) == null) -1 else parent[slot]

    /**
     * One step from a composition to an entry it lists: the entry's [type], its [key], and, for an unkeyed entry,
     * which of its definition's unkeyed entries of that type it is ([nth], from 0).
     */
    class EntryStep(val type: KClass<*>, val key: String?, val nth: Int)

    fun interface HeldVisitor {
        /** [component] is held at [path], the entries from the composition visited to it. */
        fun held(path: List<EntryStep>, component: Any)
    }

    /**
     * Each component object and Behavior [obj] and the compositions its definition contains hold (not the engine's
     * own components, which live in columns), with the entries leading to it: what a level saving an instance's changes to its entries reads. It
     * makes a list per component, so it is for loading and saving, not for frames.
     */
    fun visitHeld(obj: Any, visitor: HeldVisitor) {
        val placement = hooks.placementOf(obj)?.takeIf { it.store === this && it.kind != null } ?: return
        visitHeld(placement.slot, emptyList(), visitor)
    }

    /**
     * Each composition [obj]'s definition contains directly, with the entry it stands for, in the definition's order:
     * for the composition editor, which picks them where they are drawn. Not for frames.
     */
    fun visitContained(obj: Any, visitor: (EntryStep, Any) -> Unit) {
        val placement = hooks.placementOf(obj)?.takeIf { it.store === this && it.kind != null } ?: return
        val kind = slotKind[placement.slot] ?: return
        val steps = childSteps(kind)
        var child = firstChild[placement.slot]
        var c = 0
        while (child >= 0 && c < steps.size) {
            slotKind[child]?.objects?.getOrNull(slotIndex[child])?.let { visitor(steps[c], it) }
            child = nextSibling[child]
            c++
        }
    }

    private fun visitHeld(slot: Int, path: List<EntryStep>, visitor: HeldVisitor) {
        val kind = slotKind[slot] ?: return
        visitOwn(kind, slotIndex[slot], path, visitor)
        // A composition's contents stand in its definition's order, the order they were made in.
        val steps = childSteps(kind)
        var child = firstChild[slot]
        var c = 0
        while (child >= 0 && c < steps.size) {
            visitHeld(child, path + steps[c], visitor)
            child = nextSibling[child]
            c++
        }
    }

    /** The step to each child composition [kind]'s definition contains, in its order. */
    private fun childSteps(kind: Kind): List<EntryStep> {
        val children = kind.definition.children
        val types = Array(children.size) { children[it].type }
        val keys = Array(children.size) { children[it].key }
        return List(children.size) { EntryStep(types[it], keys[it], nthOf(it, types, keys)) }
    }

    /** The components and Behaviors of the instance at [i] of [kind] itself, not of what it contains. */
    private fun visitOwn(kind: Kind, i: Int, path: List<EntryStep>, visitor: HeldVisitor) {
        val types = kind.componentTypes
        val keys = kind.componentKeys
        for (e in types.indices) {
            val column = kind.columnOf[e]
            if (column < 0) continue
            val component = kind.components[column][i] ?: continue
            visitor.held(path + EntryStep(types[e], keys[e], nthOf(e, types, keys)), component)
        }
        val behaviors = kind.definition.behaviors
        if (behaviors.isNotEmpty()) {
            val behaviorTypes = Array(behaviors.size) { behaviors[it].first.type }
            val behaviorKeys = Array(behaviors.size) { behaviors[it].first.key }
            for (b in behaviors.indices) {
                val behavior = kind.behaviors[b][i] ?: continue
                visitor.held(path + EntryStep(behaviorTypes[b], behaviorKeys[b], nthOf(b, behaviorTypes, behaviorKeys)), behavior)
            }
        }
    }

    private fun nthOf(at: Int, types: Array<KClass<*>>, keys: Array<String?>): Int {
        if (keys[at] != null) return 0
        var nth = 0
        for (e in 0 until at) if (types[e] == types[at] && keys[e] == null) nth++
        return nth
    }

    internal fun componentAt(kind: Kind, i: Int, type: KClass<*>, key: String?, transform: Transform): Any? {
        val entry = kind.entryOf(type, key)
        if (entry < 0) return null
        return when (type) {
            Transform::class -> transform
            Mesh::class -> MeshView(this, kind.slots[i], slotGeneration[kind.slots[i]])
            else -> kind.components[kind.columnOf[entry]][i]
        }
    }

    /**
     * Tells [obj], an instance of this world, that [other] touched it, or one of their triggers, or parted ([event]),
     * as an engine system finds it (physics): an event like any other, so what game code asks during it waits for its
     * end. Nothing for an instance that has gone.
     */
    fun contact(obj: Any, other: Any, event: Contact) {
        val placement = hooks.placementOf(obj)?.takeIf { it.store === this } ?: return
        if (placement.kind == null || doomed[placement.slot]) return
        change {
            delivering++
            try {
                hooks.contact(obj, other, event)
            } finally {
                delivering--
            }
        }
    }

    /** How many live instances the world holds. */
    val size: Int get() = kinds.sumOf { it.count - it.deadCount }

    /** One instance drawn with a mesh, as [visitMeshes] hands it to an engine system. */
    fun interface MeshVisitor {
        /**
         * The instance in [slot] of [generation], whose placement stamp is [stamp], draws [model] at position
         * ([px], [py], [pz]), rotation ([qx], [qy], [qz], [qw]) and scale ([sx], [sy], [sz]), in the world.
         */
        fun mesh(slot: Int, generation: Int, stamp: Int, model: String, px: Float, py: Float, pz: Float, qx: Float, qy: Float, qz: Float, qw: Float, sx: Float, sy: Float, sz: Float)
    }

    /** Hands [visitor] every live instance whose definition lists a mesh, read from the columns: nothing is made. */
    fun visitMeshes(visitor: MeshVisitor) {
        for (k in kinds.indices) {
            val kind = kinds[k]
            val models = kind.models ?: continue
            for (i in 0 until kind.count) {
                if (kind.dead[i]) continue
                val slot = kind.slots[i]
                visitor.mesh(slot, slotGeneration[slot], placements[slot], models[i]!!, kind.px[i], kind.py[i], kind.pz[i], kind.qx[i], kind.qy[i], kind.qz[i], kind.qw[i], kind.sx[i], kind.sy[i], kind.sz[i])
            }
        }
    }

    /**
     * Hands [visitor] [obj] and each composition it holds, however deep, that draws a mesh: what an editor picks and
     * outlines it by. Nothing for an instance of another world, or one that has gone.
     */
    fun visitMeshesOf(obj: Any, visitor: MeshVisitor) {
        val placement = hooks.placementOf(obj)?.takeIf { it.store === this && it.kind != null } ?: return
        visitMeshesOf(placement.slot, visitor)
    }

    private fun visitMeshesOf(slot: Int, visitor: MeshVisitor) {
        val kind = slotKind[slot] ?: return
        val i = slotIndex[slot]
        val model = kind.models?.get(i)
        if (model != null && !kind.dead[i]) {
            visitor.mesh(slot, slotGeneration[slot], placements[slot], model, kind.px[i], kind.py[i], kind.pz[i], kind.qx[i], kind.qy[i], kind.qz[i], kind.qw[i], kind.sx[i], kind.sy[i], kind.sz[i])
        }
        var child = firstChild[slot]
        while (child >= 0) {
            visitMeshesOf(child, visitor)
            child = nextSibling[child]
        }
    }

    /** One component of an instance, as [visitComponents] hands it to an engine system. */
    fun interface ComponentVisitor {
        /**
         * The instance in [slot] holds [component] and stands at position ([px], [py], [pz]), rotation ([qx], [qy],
         * [qz], [qw]) and scale ([sx], [sy], [sz]), in the world.
         */
        fun component(slot: Int, component: Any, px: Float, py: Float, pz: Float, qx: Float, qy: Float, qz: Float, qw: Float, sx: Float, sy: Float, sz: Float)
    }

    /**
     * Hands [visitor] each live instance's every component that is a [type], as the engine's systems read their own
     * (the renderer its lights), read from the columns: nothing is made. Pass a class reference kept once, as
     * `Foo::class` makes one each time it runs on Native.
     */
    fun visitComponents(type: KClass<*>, visitor: ComponentVisitor) {
        for (k in kinds.indices) {
            val kind = kinds[k]
            for (c in kind.components.indices) {
                val column = kind.components[c]
                // Every instance of a kind holds the same class in a column: the first one live says whether it is one.
                var first = 0
                while (first < kind.count && kind.dead[first]) first++
                if (first == kind.count || !type.isInstance(column[first])) continue
                for (i in first until kind.count) {
                    if (kind.dead[i]) continue
                    visitor.component(kind.slots[i], column[i]!!, kind.px[i], kind.py[i], kind.pz[i], kind.qx[i], kind.qy[i], kind.qz[i], kind.qw[i], kind.sx[i], kind.sy[i], kind.sz[i])
                }
            }
        }
    }

    /** Which of two components an engine system takes, as [bestComponent] asks it. */
    fun interface ComponentPreference {
        /** Whether [candidate] is taken over [best], the one taken so far: null when none is. */
        fun better(candidate: Any, best: Any?): Boolean
    }

    /**
     * The live component that is a [type] [preference] takes over every other and over [over], visiting instances in
     * the order they came; [over] when it takes none. As the game's active camera is found, making nothing.
     */
    fun bestComponent(type: KClass<*>, over: Any?, preference: ComponentPreference): Any? {
        var best = over
        for (k in kinds.indices) {
            val kind = kinds[k]
            for (c in kind.components.indices) {
                val column = kind.components[c]
                var first = 0
                while (first < kind.count && kind.dead[first]) first++
                if (first == kind.count || !type.isInstance(column[first])) continue
                for (i in first until kind.count) {
                    if (!kind.dead[i] && preference.better(column[i]!!, best)) best = column[i]
                }
            }
        }
        return best
    }

    // ---- Slots, hierarchy and placement ----

    internal fun kindAt(slot: Int): Kind? = slotKind[slot]
    internal fun stampOf(slot: Int): Int = placements[slot]

    internal fun parentPlacement(slot: Int): Placement? {
        val above = parent[slot]
        if (above < 0) return null
        val kind = slotKind[above] ?: return null
        return if (kind.typeObject == null) kind.placements[slotIndex[above]] else null
    }
    internal fun indexAt(slot: Int): Int = slotIndex[slot]

    private fun newSlot(): Int {
        val slot = if (freeCount > 0) freeSlots[--freeCount] else slotCount++
        if (slot >= parent.size) growSlots()
        doomed[slot] = false
        return slot
    }

    private fun freeSlot(slot: Int) {
        slotGeneration[slot]++
        slotKind[slot] = null
        doomed[slot] = false
        if (freeCount == freeSlots.size) freeSlots = freeSlots.copyOf(freeCount * 2)
        freeSlots[freeCount++] = slot
    }

    private fun growSlots() {
        val size = parent.size * 2
        slotKind = slotKind.copyOf(size)
        slotIndex = slotIndex.copyOf(size)
        slotGeneration = slotGeneration.copyOf(size)
        doomed = doomed.copyOf(size)
        parent = parent.copyOf(size)
        firstChild = firstChild.copyOf(size)
        lastChild = lastChild.copyOf(size)
        nextSibling = nextSibling.copyOf(size)
        lpx = lpx.copyOf(size); lpy = lpy.copyOf(size); lpz = lpz.copyOf(size)
        lqx = lqx.copyOf(size); lqy = lqy.copyOf(size); lqz = lqz.copyOf(size); lqw = lqw.copyOf(size)
        lsx = lsx.copyOf(size); lsy = lsy.copyOf(size); lsz = lsz.copyOf(size)
        absolute = absolute.copyOf(size)
        placements = placements.copyOf(size)
    }

    private fun link(slot: Int, parentSlot: Int) {
        parent[slot] = parentSlot
        firstChild[slot] = -1
        lastChild[slot] = -1
        nextSibling[slot] = -1
        absolute[slot] = 0
        if (parentSlot < 0) return
        if (lastChild[parentSlot] < 0) firstChild[parentSlot] = slot else nextSibling[lastChild[parentSlot]] = slot
        lastChild[parentSlot] = slot
    }

    private fun unlink(slot: Int) {
        val above = parent[slot]
        if (above < 0) return
        var previous = -1
        var at = firstChild[above]
        while (at >= 0 && at != slot) {
            previous = at
            at = nextSibling[at]
        }
        if (at < 0) return
        if (previous < 0) firstChild[above] = nextSibling[slot] else nextSibling[previous] = nextSibling[slot]
        if (lastChild[above] == slot) lastChild[above] = previous
        parent[slot] = -1
    }

    /**
     * Sets a child's placement from its definition entry, or for one game code made beneath its parent, at ([x], [y],
     * [z]) from it; then places it in the world.
     */
    private fun placeLocally(slot: Int, entry: Resolved?, x: Float, y: Float, z: Float) {
        val position = entry?.position
        val rotation = entry?.rotation
        val scale = entry?.scale
        lpx[slot] = position?.value?.x ?: x
        lpy[slot] = position?.value?.y ?: y
        lpz[slot] = position?.value?.z ?: z
        if (rotation != null) {
            quaternionOf(rotation.value, scratch)
            lqx[slot] = scratch[0]; lqy[slot] = scratch[1]; lqz[slot] = scratch[2]; lqw[slot] = scratch[3]
        } else {
            lqx[slot] = 0f; lqy[slot] = 0f; lqz[slot] = 0f; lqw[slot] = 1f
        }
        lsx[slot] = scale?.value?.x ?: 1f
        lsy[slot] = scale?.value?.y ?: 1f
        lsz[slot] = scale?.value?.z ?: 1f
        absolute[slot] = ((if (position?.absolute == true) ABSOLUTE_POSITION else 0) or
            (if (rotation?.absolute == true) ABSOLUTE_ROTATION else 0) or
            (if (scale?.absolute == true) ABSOLUTE_SCALE else 0)).toByte()
        place(slot)
    }

    /** Places the child in [slot] in the world from its parent's placement and its own. */
    private fun place(slot: Int) {
        val above = parent[slot]
        val pk = slotKind[above]!!
        val pi = slotIndex[above]
        val kind = slotKind[slot]!!
        val i = slotIndex[slot]
        val flags = absolute[slot].toInt()
        val pqx = pk.qx[pi]; val pqy = pk.qy[pi]; val pqz = pk.qz[pi]; val pqw = pk.qw[pi]
        val psx = pk.sx[pi]; val psy = pk.sy[pi]; val psz = pk.sz[pi]
        if (flags and ABSOLUTE_POSITION != 0) {
            kind.px[i] = lpx[slot]; kind.py[i] = lpy[slot]; kind.pz[i] = lpz[slot]
        } else {
            rotate(pqx, pqy, pqz, pqw, lpx[slot] * psx, lpy[slot] * psy, lpz[slot] * psz)
            kind.px[i] = pk.px[pi] + scratch[0]; kind.py[i] = pk.py[pi] + scratch[1]; kind.pz[i] = pk.pz[pi] + scratch[2]
        }
        if (flags and ABSOLUTE_ROTATION != 0) {
            kind.qx[i] = lqx[slot]; kind.qy[i] = lqy[slot]; kind.qz[i] = lqz[slot]; kind.qw[i] = lqw[slot]
        } else {
            multiply(pqx, pqy, pqz, pqw, lqx[slot], lqy[slot], lqz[slot], lqw[slot])
            kind.qx[i] = scratch[0]; kind.qy[i] = scratch[1]; kind.qz[i] = scratch[2]; kind.qw[i] = scratch[3]
        }
        // A parent scaled unevenly scales its child along the parent's axes, each by its own: the per-axis product
        // dittocode's transforms take, exact where the child is not turned within it.
        if (flags and ABSOLUTE_SCALE != 0) {
            kind.sx[i] = lsx[slot]; kind.sy[i] = lsy[slot]; kind.sz[i] = lsz[slot]
        } else {
            kind.sx[i] = psx * lsx[slot]; kind.sy[i] = psy * lsy[slot]; kind.sz[i] = psz * lsz[slot]
        }
        placed(slot)
    }

    /** Notes that the instance in [slot] was placed anew: its stamp rises, and a composition is filed under its grid cell. */
    private fun placed(slot: Int) {
        placements[slot]++
        val kind = slotKind[slot]!!
        if (kind.typeObject != null) return
        val i = slotIndex[slot]
        grid.place(slot, kind.px[i], kind.py[i], kind.pz[i])
    }

    private fun placeChildren(slot: Int) {
        var child = firstChild[slot]
        while (child >= 0) {
            place(child)
            placeChildren(child)
            child = nextSibling[child]
        }
    }

    internal fun move(kind: Kind, i: Int, x: Float, y: Float, z: Float) {
        kind.px[i] = x; kind.py[i] = y; kind.pz[i] = z
        val slot = kind.slots[i]
        placed(slot)
        val above = parent[slot]
        if (above >= 0) {
            if (absolute[slot].toInt() and ABSOLUTE_POSITION != 0) {
                lpx[slot] = x; lpy[slot] = y; lpz[slot] = z
            } else {
                // The offset from the parent, in its frame: so the child keeps following it from here.
                val pk = slotKind[above]!!
                val pi = slotIndex[above]
                rotate(-pk.qx[pi], -pk.qy[pi], -pk.qz[pi], pk.qw[pi], x - pk.px[pi], y - pk.py[pi], z - pk.pz[pi])
                lpx[slot] = scratch[0] / pk.sx[pi]; lpy[slot] = scratch[1] / pk.sy[pi]; lpz[slot] = scratch[2] / pk.sz[pi]
            }
        }
        placeChildren(slot)
    }

    internal fun turn(kind: Kind, i: Int, rotation: dittocode.api.Euler) {
        quaternionOf(rotation, scratch)
        turn(kind, i, scratch[0], scratch[1], scratch[2], scratch[3])
    }

    internal fun turn(kind: Kind, i: Int, x: Float, y: Float, z: Float, w: Float) {
        kind.qx[i] = x; kind.qy[i] = y; kind.qz[i] = z; kind.qw[i] = w
        val slot = kind.slots[i]
        val above = parent[slot]
        if (above >= 0) {
            if (absolute[slot].toInt() and ABSOLUTE_ROTATION != 0) {
                lqx[slot] = x; lqy[slot] = y; lqz[slot] = z; lqw[slot] = w
            } else {
                val pk = slotKind[above]!!
                val pi = slotIndex[above]
                multiply(-pk.qx[pi], -pk.qy[pi], -pk.qz[pi], pk.qw[pi], x, y, z, w)
                lqx[slot] = scratch[0]; lqy[slot] = scratch[1]; lqz[slot] = scratch[2]; lqw[slot] = scratch[3]
            }
        }
        placed(slot)
        placeChildren(slot)
    }

    internal fun resize(kind: Kind, i: Int, x: Float, y: Float, z: Float) {
        kind.sx[i] = x; kind.sy[i] = y; kind.sz[i] = z
        val slot = kind.slots[i]
        val above = parent[slot]
        if (above >= 0) {
            if (absolute[slot].toInt() and ABSOLUTE_SCALE != 0) {
                lsx[slot] = x; lsy[slot] = y; lsz[slot] = z
            } else {
                val pk = slotKind[above]!!
                val pi = slotIndex[above]
                lsx[slot] = x / pk.sx[pi]; lsy[slot] = y / pk.sy[pi]; lsz[slot] = z / pk.sz[pi]
            }
        }
        placed(slot)
        placeChildren(slot)
    }

    /** ([vx], [vy], [vz]) turned by the unit quaternion ([x], [y], [z], [w]), into [scratch]. */
    private fun rotate(x: Float, y: Float, z: Float, w: Float, vx: Float, vy: Float, vz: Float) {
        val tx = 2f * (y * vz - z * vy)
        val ty = 2f * (z * vx - x * vz)
        val tz = 2f * (x * vy - y * vx)
        scratch[0] = vx + w * tx + (y * tz - z * ty)
        scratch[1] = vy + w * ty + (z * tx - x * tz)
        scratch[2] = vz + w * tz + (x * ty - y * tx)
    }

    /** The product of quaternions a and b (b turned first, then a), into [scratch]. */
    private fun multiply(ax: Float, ay: Float, az: Float, aw: Float, bx: Float, by: Float, bz: Float, bw: Float) {
        scratch[0] = aw * bx + ax * bw + ay * bz - az * by
        scratch[1] = aw * by - ax * bz + ay * bw + az * bx
        scratch[2] = aw * bz + ax * by - ay * bx + az * bw
        scratch[3] = aw * bw - ax * bx - ay * by - az * bz
    }

    // ---- Moving between worlds ----

    /** An instance on its way to another world, with everything it holds. */
    private class Moving(
        val obj: Any,
        val transform: FloatArray,
        val local: FloatArray,
        val absolute: Byte,
        val model: String?,
        val components: Array<Any?>,
        val behaviors: Array<Any?>,
        val children: List<Moving>,
    )

    private fun moveNow(slot: Int, to: CompositionStore) {
        val moving = pack(slot)
        doom(slot)
        delivering++
        try {
            announce(moving, destroyedListeners, contentsFirst = false)
        } finally {
            delivering--
        }
        letGo(slot)
        unlink(slot)
        to.change {
            to.unpack(moving, -1)
            to.delivering++
            try {
                to.announce(moving, to.createdListeners, contentsFirst = true)
            } finally {
                to.delivering--
            }
        }
    }

    private fun announce(moving: Moving, listeners: Array<(Any) -> Unit>, contentsFirst: Boolean) {
        if (contentsFirst) for (child in moving.children) announce(child, listeners, true)
        for (l in listeners.indices) listeners[l](moving.obj)
        if (!contentsFirst) for (child in moving.children) announce(child, listeners, false)
    }

    private fun pack(slot: Int): Moving {
        val kind = slotKind[slot]!!
        val i = slotIndex[slot]
        val children = ArrayList<Moving>()
        var child = firstChild[slot]
        while (child >= 0) {
            children += pack(child)
            child = nextSibling[child]
        }
        return Moving(
            kind.objects[i]!!,
            floatArrayOf(kind.px[i], kind.py[i], kind.pz[i], kind.qx[i], kind.qy[i], kind.qz[i], kind.qw[i], kind.sx[i], kind.sy[i], kind.sz[i]),
            floatArrayOf(lpx[slot], lpy[slot], lpz[slot], lqx[slot], lqy[slot], lqz[slot], lqw[slot], lsx[slot], lsy[slot], lsz[slot]),
            absolute[slot],
            kind.models?.get(i),
            Array(kind.components.size) { kind.components[it][i] },
            Array(kind.behaviors.size) { kind.behaviors[it][i] },
            children,
        )
    }

    private fun unpack(moving: Moving, parentSlot: Int) {
        val kind = kindOf(moving.obj)
        val slot = newSlot()
        val i = kind.add(slot)
        structure++
        slotKind[slot] = kind
        slotIndex[slot] = i
        val placement = Placement(this, slot).also {
            it.kind = kind
            it.index = i
        }
        kind.objects[i] = moving.obj
        kind.placements[i] = placement
        link(slot, parentSlot)
        val t = moving.transform
        kind.px[i] = t[0]; kind.py[i] = t[1]; kind.pz[i] = t[2]
        kind.qx[i] = t[3]; kind.qy[i] = t[4]; kind.qz[i] = t[5]; kind.qw[i] = t[6]
        kind.sx[i] = t[7]; kind.sy[i] = t[8]; kind.sz[i] = t[9]
        val l = moving.local
        lpx[slot] = l[0]; lpy[slot] = l[1]; lpz[slot] = l[2]
        lqx[slot] = l[3]; lqy[slot] = l[4]; lqz[slot] = l[5]; lqw[slot] = l[6]
        lsx[slot] = l[7]; lsy[slot] = l[8]; lsz[slot] = l[9]
        absolute[slot] = moving.absolute
        placed(slot)
        kind.models?.let { it[i] = moving.model }
        for (c in moving.components.indices) kind.components[c][i] = moving.components[c]
        for (b in moving.behaviors.indices) kind.behaviors[b][i] = moving.behaviors[b]
        hold(kind, i, placement)
        hooks.attach(moving.obj, placement, if (parentSlot < 0) null else slotKind[parentSlot]!!.objects[slotIndex[parentSlot]])
        for (child in moving.children) unpack(child, slot)
    }

    private companion object {
        const val ABSOLUTE_POSITION = 1
        const val ABSOLUTE_ROTATION = 2
        const val ABSOLUTE_SCALE = 4
        val NOTHING_PLANNED = emptyArray<Planned>()
    }
}

/** Floats to an instance's pose in [CompositionStore.createAllPosed]: position, rotation quaternion, scale along each axis. */
const val POSE_FLOATS = 10
