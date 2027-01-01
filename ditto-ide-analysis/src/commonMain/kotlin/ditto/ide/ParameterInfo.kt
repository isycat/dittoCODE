package ditto.ide

/**
 * What a call can be given, as IntelliJ's Parameter Info shows it: each of the callee's [signatures] (its overloads), the
 * one the call's arguments fit [chosen].
 */
class ParameterInfo(val signatures: List<Signature>, val chosen: Int = 0) {
    /**
     * One signature: its parameters as [text] shows them (`width: Int, height: Int = 0`, empty for none), each one's
     * [parameters] range in it, and which of them the argument at the caret goes to ([active]; -1 for none).
     */
    class Signature(val text: String, val parameters: List<IntRange>, val active: Int)
}
