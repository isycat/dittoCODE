// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.parser.delimiter

import ditto.commonmark.node.Text

/** Makes nodes of delimiter runs, as `*` and `**` make emphasis. */
interface DelimiterProcessor {
    val openingCharacter: Char
    val closingCharacter: Char
    val minLength: Int

    /** How many delimiters of each run it used, 0 for none. */
    fun process(openingRun: DelimiterRun, closingRun: DelimiterRun): Int
}

interface DelimiterRun {
    fun canOpen(): Boolean
    fun canClose(): Boolean
    fun length(): Int
    fun originalLength(): Int
    val opener: Text
    val closer: Text
    fun getOpeners(length: Int): Iterable<Text>
    fun getClosers(length: Int): Iterable<Text>
}
