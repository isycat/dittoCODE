package moonshine.api

/** A point or a direction in metres: x to the right, y up, z forward. */
data class Vector3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: Vector3) = Vector3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vector3) = Vector3(x - other.x, y - other.y, z - other.z)
    operator fun times(scale: Float) = Vector3(x * scale, y * scale, z * scale)
    operator fun unaryMinus() = Vector3(-x, -y, -z)

    companion object {
        val ZERO = Vector3(0f, 0f, 0f)
        val ONE = Vector3(1f, 1f, 1f)
    }
}

/** A rotation as turns about x, then y, then z, in degrees. */
data class Euler(val x: Float, val y: Float, val z: Float) {
    companion object {
        val ZERO = Euler(0f, 0f, 0f)
    }
}
