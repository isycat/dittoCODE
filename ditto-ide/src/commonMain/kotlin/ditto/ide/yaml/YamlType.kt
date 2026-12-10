package ditto.ide.yaml

import kotlinx.atomicfu.atomic

private val made = atomic(0)

/** A kind of YAML token or tree node, as IntelliJ IDEA's YAML plugin names them (its YAMLElementType). */
class YamlType(val name: String) {
    /** Its number, below 64: which tokens and nodes are kept as (YamlKinds). */
    val number: Int = made.getAndIncrement()

    /** Its own bit, so a set of kinds is a mask (YamlTypes): there are fewer than 64. */
    val bit: Long

    init {
        check(number < 64) { "more than 64 YAML kinds" }
        bit = 1L shl number
    }

    override fun toString(): String = name
}
