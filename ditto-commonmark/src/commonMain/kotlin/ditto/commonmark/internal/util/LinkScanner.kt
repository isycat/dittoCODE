// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal.util

import ditto.commonmark.parser.beta.Scanner

object LinkScanner {
    /** Scans a link label's content to its closing `]`, which it stops before; false where it cannot be a label. */
    fun scanLinkLabelContent(scanner: Scanner): Boolean {
        while (scanner.hasNext()) {
            when (scanner.peek()) {
                '\\' -> {
                    scanner.next()
                    if (isEscapable(scanner.peek())) scanner.next()
                }
                ']' -> return true
                '[' -> return false
                else -> scanner.next()
            }
        }
        return true
    }

    fun scanLinkDestination(scanner: Scanner): Boolean {
        if (!scanner.hasNext()) return false
        if (scanner.next('<')) {
            while (scanner.hasNext()) {
                when (scanner.peek()) {
                    '\\' -> {
                        scanner.next()
                        if (isEscapable(scanner.peek())) scanner.next()
                    }
                    '\n', '<' -> return false
                    '>' -> {
                        scanner.next()
                        return true
                    }
                    else -> scanner.next()
                }
            }
            return false
        }
        return scanLinkDestinationWithBalancedParens(scanner)
    }

    fun scanLinkTitle(scanner: Scanner): Boolean {
        if (!scanner.hasNext()) return false
        val endDelimiter = when (scanner.peek()) {
            '"' -> '"'
            '\'' -> '\''
            '(' -> ')'
            else -> return false
        }
        scanner.next()
        if (!scanLinkTitleContent(scanner, endDelimiter)) return false
        if (!scanner.hasNext()) return false
        scanner.next()
        return true
    }

    fun scanLinkTitleContent(scanner: Scanner, endDelimiter: Char): Boolean {
        while (scanner.hasNext()) {
            val c = scanner.peek()
            if (c == '\\') {
                scanner.next()
                if (isEscapable(scanner.peek())) scanner.next()
            } else if (c == endDelimiter) {
                return true
            } else if (endDelimiter == ')' && c == '(') {
                return false
            } else {
                scanner.next()
            }
        }
        return true
    }

    private fun scanLinkDestinationWithBalancedParens(scanner: Scanner): Boolean {
        var parens = 0
        var empty = true
        while (scanner.hasNext()) {
            val c = scanner.peek()
            when (c) {
                ' ' -> return !empty && parens == 0
                '\\' -> {
                    scanner.next()
                    if (isEscapable(scanner.peek())) scanner.next()
                }
                '(' -> {
                    parens++
                    if (parens > 32) return false
                    scanner.next()
                }
                ')' -> {
                    if (parens == 0) return true else parens--
                    scanner.next()
                }
                else -> {
                    if (isIsoControl(c)) return !empty && parens == 0
                    scanner.next()
                    scanner.nextWordCharacters()
                }
            }
            empty = false
        }
        return parens == 0
    }

    private fun isIsoControl(c: Char): Boolean = c.code <= 0x1F || c.code in 0x7F..0x9F

    private fun isEscapable(c: Char): Boolean = when (c) {
        '!', '"', '#', '$', '%', '&', '\'', '(', ')', '*', '+', ',', '-', '.', '/', ':', ';', '<', '=', '>', '?', '@', '[',
        '\\', ']', '^', '_', '`', '{', '|', '}', '~' -> true
        else -> false
    }
}
