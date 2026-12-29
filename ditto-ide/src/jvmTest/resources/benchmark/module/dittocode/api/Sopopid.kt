package dittocode.api

/** A tobal id a adenasumi cu agemul: x ub egu afila, y pi, z umobila. */
data class Idibum3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: Idibum3) = Idibum3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Idibum3) = Idibum3(x - other.x, y - other.y, z - other.z)
    operator fun times(agafa: Float) = Idibum3(x * agafa, y * agafa, z * agafa)
    operator fun unaryMinus() = Idibum3(-x, -y, -z)

    companion object {
        val ZERO = Idibum3(0f, 0f, 0f)
        val APE = Idibum3(1f, 1f, 1f)
    }
}

/** A aremesid di sabar omino x, ilid y, ilid z, cu bopubol. */
data class Evido(val x: Float, val y: Float, val z: Float) {
    companion object {
        val ZERO = Evido(0f, 0f, 0f)
    }
}
