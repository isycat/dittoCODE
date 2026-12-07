package moonshine.composition

import moonshine.api.Euler
import moonshine.api.Transform
import moonshine.api.Vector3
import kotlin.reflect.KClass
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The engine's [Transform] of one instance: its link to the world's record, so reaching that record from a game object
 * takes no lookup. Its values live in the world's columns; reading them makes only the value read.
 */
class Placement internal constructor(internal val store: CompositionStore, internal val slot: Int) : Transform {
    internal var kind: Kind? = null
    internal var index = -1

    private fun live(): Kind = kind ?: throw IllegalStateException("this instance was destroyed")

    override var position: Vector3
        get() = live().let { Vector3(it.px[index], it.py[index], it.pz[index]) }
        set(value) {
            store.move(live(), index, value.x, value.y, value.z)
        }

    /** The rotation in the world, as Euler angles. */
    var rotation: Euler
        get() = live().let { eulerOf(it.qx[index], it.qy[index], it.qz[index], it.qw[index]) }
        set(value) {
            store.turn(live(), index, value)
        }

    /**
     * Rises each time the instance is placed anew, by game code, an engine system, or a composition holding it
     * moving: an engine system keeping something placed where it stands (a physics body) looks again only when it rose.
     */
    val stamp: Int get() = store.stampOf(slot)

    /** The placement of the composition holding this one, or null for one placed in the world itself. */
    val parent: Placement? get() = if (kind == null) null else store.parentPlacement(slot)

    /**
     * Places the instance at position ([px], [py], [pz]) turned by quaternion ([qx], [qy], [qz], [qw]) in the world,
     * making nothing, as an engine system moving it does (physics showing its body).
     */
    fun setPose(px: Float, py: Float, pz: Float, qx: Float, qy: Float, qz: Float, qw: Float) {
        val kind = live()
        store.turn(kind, index, qx, qy, qz, qw)
        store.move(kind, index, px, py, pz)
    }

    /** The instance's component of exactly [type] (the first, where its definition lists several), or null. */
    fun component(type: KClass<*>): Any? {
        val kind = kind ?: return null
        return store.componentAt(kind, index, type, null, this)
    }

    /** The world the instance is in, or was in until it went. */
    val world: moonshine.api.World get() = store.face

    /** The composition this places, while it is in its world. */
    val composition: Any? get() = kind?.let { it.objects[index] }

    /** Whether the instance is still in its world. */
    val isLive: Boolean get() = kind != null

    // Where the instance stands in the world, read without making a value, as an engine system reads it each frame:
    // position, rotation as a quaternion, and scale along each axis.
    val px: Float get() = live().px[index]
    val py: Float get() = live().py[index]
    val pz: Float get() = live().pz[index]
    val qx: Float get() = live().qx[index]
    val qy: Float get() = live().qy[index]
    val qz: Float get() = live().qz[index]
    val qw: Float get() = live().qw[index]

    val sx: Float get() = live().sx[index]
    val sy: Float get() = live().sy[index]
    val sz: Float get() = live().sz[index]

    /** The scale along each of its own axes, in the world. */
    var scale: moonshine.api.Vector3
        get() = live().let { moonshine.api.Vector3(it.sx[index], it.sy[index], it.sz[index]) }
        set(value) {
            store.resize(live(), index, value.x, value.y, value.z)
        }
}

private const val DEGREES = (PI / 180.0).toFloat()

/** [euler] (x, then y, then z, degrees) as a quaternion into [out] (x, y, z, w). */
internal fun quaternionOf(euler: Euler, out: FloatArray) {
    val hx = euler.x * DEGREES * 0.5f
    val hy = euler.y * DEGREES * 0.5f
    val hz = euler.z * DEGREES * 0.5f
    val cx = cos(hx); val sx = sin(hx)
    val cy = cos(hy); val sy = sin(hy)
    val cz = cos(hz); val sz = sin(hz)
    // qz * qy * qx: x is applied first.
    out[0] = sx * cy * cz - cx * sy * sz
    out[1] = cx * sy * cz + sx * cy * sz
    out[2] = cx * cy * sz - sx * sy * cz
    out[3] = cx * cy * cz + sx * sy * sz
}

/** The unit quaternion ([x], [y], [z], [w]) as the [Euler] a definition writes (x, then y, then z, degrees). */
fun eulerOf(x: Float, y: Float, z: Float, w: Float): Euler {
    val sinX = 2f * (w * x + y * z)
    val cosX = 1f - 2f * (x * x + y * y)
    val sinY = (2f * (w * y - z * x)).coerceIn(-1f, 1f)
    val sinZ = 2f * (w * z + x * y)
    val cosZ = 1f - 2f * (y * y + z * z)
    return Euler(
        kotlin.math.atan2(sinX, cosX) / DEGREES,
        kotlin.math.asin(sinY) / DEGREES,
        kotlin.math.atan2(sinZ, cosZ) / DEGREES,
    )
}
