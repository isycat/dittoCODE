package ditto.ide

/**
 * What a language says of what is at a place, as resting the pointer on it or Inspect shows it; each part null where it
 * has nothing to say.
 */
data class Inspection(
    /** Its type, written or inferred: of a value, an expression or a call's result. */
    val type: String? = null,
    /** The declaration it stands for, as code, without its body. */
    val declaration: String? = null,
    /** Where that is declared: its package and file. */
    val place: String? = null,
    /** What the declaration's own documentation says. */
    val documentation: String? = null,
) {
    val empty: Boolean get() = type.isNullOrBlank() && declaration.isNullOrBlank() && place.isNullOrBlank() && documentation.isNullOrBlank()

    companion object
}
