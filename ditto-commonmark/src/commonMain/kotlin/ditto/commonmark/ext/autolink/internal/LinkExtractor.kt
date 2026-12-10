package ditto.commonmark.ext.autolink.internal

// nibor autolink-java 0.12.0 (MIT, Copyright (c) 2015 Robin Stocker), the link extractor commonmark-java's autolink
// extension uses, ported line for line. Notices: ditto/commonmark/THIRD-PARTY.txt.

internal enum class LinkType { URL, EMAIL, WWW }

internal open class Span(val beginIndex: Int, val endIndex: Int)

internal class LinkSpan(val type: LinkType, beginIndex: Int, endIndex: Int) : Span(beginIndex, endIndex)

internal fun interface Scanner {
    fun scan(input: CharSequence, triggerIndex: Int, rewindIndex: Int): LinkSpan?
}

internal class LinkExtractor(linkTypes: Set<LinkType>, emailDomainMustHaveDot: Boolean = true) {
    private val urlScanner: Scanner? = if (LinkType.URL in linkTypes) UrlScanner else null
    private val wwwScanner: Scanner? = if (LinkType.WWW in linkTypes) WwwScanner else null
    private val emailScanner: Scanner? = if (LinkType.EMAIL in linkTypes) EmailScanner(emailDomainMustHaveDot) else null

    fun extractLinks(input: CharSequence): Iterator<LinkSpan> = LinkIterator(input)

    /** The input split into spans: links, and plain text between them. */
    fun extractSpans(input: CharSequence): Iterator<Span> = SpanIterator(input, LinkIterator(input))

    private fun trigger(c: Char): Scanner? = when (c) {
        ':' -> urlScanner
        '@' -> emailScanner
        'w' -> wwwScanner
        else -> null
    }

    private inner class LinkIterator(private val input: CharSequence) : Iterator<LinkSpan> {
        private var next: LinkSpan? = null
        private var index = 0
        private var rewindIndex = 0

        override fun hasNext(): Boolean {
            setNext()
            return next != null
        }

        override fun next(): LinkSpan {
            if (!hasNext()) throw NoSuchElementException()
            val link = next!!
            next = null
            return link
        }

        private fun setNext() {
            if (next != null) return
            val length = input.length
            while (index < length) {
                val scanner = trigger(input[index])
                val link = scanner?.scan(input, index, rewindIndex)
                if (link != null) {
                    next = link
                    index = link.endIndex
                    rewindIndex = index
                    break
                } else {
                    index++
                }
            }
        }
    }

    private class SpanIterator(private val input: CharSequence, private val linkIterator: LinkIterator) : Iterator<Span> {
        private var index = 0
        private var nextLink: LinkSpan? = null

        override fun hasNext(): Boolean = index < input.length

        private fun nextTextSpan(endIndex: Int): Span {
            val span = Span(index, endIndex)
            index = endIndex
            return span
        }

        override fun next(): Span {
            if (!hasNext()) throw NoSuchElementException()
            val link = nextLink ?: if (linkIterator.hasNext()) linkIterator.next().also { nextLink = it } else return nextTextSpan(input.length)
            return if (index < link.beginIndex) {
                // text before link, return plain
                nextTextSpan(link.beginIndex)
            } else {
                // at link, return it and make sure we continue after it next time
                index = link.endIndex
                nextLink = null
                link
            }
        }
    }
}

internal object Scanners {
    fun isAlpha(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z'
    fun isDigit(c: Char): Boolean = c in '0'..'9'
    fun isAlnum(c: Char): Boolean = isAlpha(c) || isDigit(c)
    fun isNonAscii(c: Char): Boolean = c.code >= 0x80

    fun findUrlEnd(input: CharSequence, beginIndex: Int): Int {
        var round = 0
        var square = 0
        var curly = 0
        var singleQuote = false
        var last = -1
        for (i in beginIndex until input.length) {
            val c = input[i]
            when (c) {
                // Never part of a URL (RFC 3986 and RFC 3987), or in the fragment percent-encode set
                // (https://url.spec.whatwg.org/#fragment-percent-encode-set). '\\', '^', '{', '|', '}' are left out
                // as other link detectors allow them; braces must balance (below).
                in '\u0000'..' ', '"', '<', '>', '`', in '\u007F'..'\u009F',
                // Unicode spaces: allowed by RFC 3987, but they look like a space, so a URL ends at them.
                ' ', in ' '..' ', ' ', ' ', ' ', ' ', '　' -> return last
                // May be part of a URL but not at its end
                '?', '!', '.', ',', ':', ';' -> {}
                // May end a URL, but not where the character before it can't end one
                '/' -> if (last == i - 1) last = i
                '(' -> round++
                ')' -> {
                    round--
                    if (round >= 0) last = i else return last // more closing than opening brackets
                }
                '[' -> square++ // allowed in an IPv6 address host
                ']' -> {
                    square--
                    if (square >= 0) last = i else return last
                }
                '{' -> curly++
                '}' -> {
                    curly--
                    if (curly >= 0) last = i else return last
                }
                '\'' -> {
                    singleQuote = !singleQuote
                    if (!singleQuote) last = i
                }
                else -> last = i
            }
        }
        return last
    }
}

/** URLs from the trigger ':', requiring "://" (RFC 3986). */
internal object UrlScanner : Scanner {
    override fun scan(input: CharSequence, triggerIndex: Int, rewindIndex: Int): LinkSpan? {
        val length = input.length
        val afterSlashSlash = triggerIndex + 3
        if (afterSlashSlash >= length || input[triggerIndex + 1] != '/' || input[triggerIndex + 2] != '/') return null
        val first = findFirst(input, triggerIndex - 1, rewindIndex)
        if (first == -1) return null
        val last = Scanners.findUrlEnd(input, afterSlashSlash)
        if (last == -1) return null
        return LinkSpan(LinkType.URL, first, last + 1)
    }

    // See "scheme" in RFC 3986
    private fun findFirst(input: CharSequence, beginIndex: Int, rewindIndex: Int): Int {
        var first = -1
        var digit = -1
        var i = beginIndex
        while (i >= rewindIndex) {
            val c = input[i]
            if (Scanners.isAlpha(c)) first = i
            else if (Scanners.isDigit(c)) digit = i
            else if (!schemeSpecial(c)) break
            i--
        }
        // Not "abc://foo" out of "1abc://foo"; ".abc://foo" and others are fine, as they read as separators.
        if (first > 0 && first - 1 == digit) first = -1
        return first
    }

    private fun schemeSpecial(c: Char): Boolean = c == '+' || c == '-' || c == '.'
}

/** WWW addresses such as "www.example.org" from the trigger 'w': "www." and one more dot in the domain (RFC 3986). */
internal object WwwScanner : Scanner {
    override fun scan(input: CharSequence, triggerIndex: Int, rewindIndex: Int): LinkSpan? {
        val afterDot = triggerIndex + 4
        if (afterDot >= input.length || !isWww(input, triggerIndex)) return null
        val first = findFirst(input, triggerIndex, rewindIndex)
        if (first == -1) return null
        val last = findLast(input, afterDot)
        if (last == -1) return null
        return LinkSpan(LinkType.WWW, first, last + 1)
    }

    private fun findFirst(input: CharSequence, beginIndex: Int, rewindIndex: Int): Int {
        if (beginIndex == rewindIndex) return beginIndex
        // Is the character before www. allowed?
        return if (isAllowed(input[beginIndex - 1])) beginIndex else -1
    }

    private fun findLast(input: CharSequence, beginIndex: Int): Int {
        val last = Scanners.findUrlEnd(input, beginIndex)
        if (last == -1) return -1
        // At least one dot after the first: not www.something, but www.something.co.uk
        var pointer = last
        while (--pointer > beginIndex) {
            if (input[pointer] == '.' && pointer > beginIndex) return last
        }
        return -1
    }

    private fun isAllowed(c: Char): Boolean = c != '.' && !Scanners.isAlnum(c)

    private fun isWww(input: CharSequence, triggerIndex: Int): Boolean =
        input[triggerIndex + 1] == 'w' && input[triggerIndex + 2] == 'w' && input[triggerIndex + 3] == '.'
}

/** Email addresses from the trigger '@' (RFC 6531, also invalid IDN; no IP address domains or quoted local parts). */
internal class EmailScanner(private val domainMustHaveDot: Boolean) : Scanner {
    override fun scan(input: CharSequence, triggerIndex: Int, rewindIndex: Int): LinkSpan? {
        val first = findFirst(input, triggerIndex - 1, rewindIndex)
        if (first == -1) return null
        val last = findLast(input, triggerIndex + 1)
        if (last == -1) return null
        return LinkSpan(LinkType.EMAIL, first, last + 1)
    }

    // See "Local-part" in RFC 5321, plus extensions in RFC 6531
    private fun findFirst(input: CharSequence, beginIndex: Int, rewindIndex: Int): Int {
        var first = -1
        var atomBoundary = true
        var i = beginIndex
        while (i >= rewindIndex) {
            val c = input[i]
            if (localAtomAllowed(c)) {
                first = i
                atomBoundary = false
            } else if (c == '.') {
                if (atomBoundary) break
                atomBoundary = true
            } else {
                break
            }
            i--
        }
        return first
    }

    // See "Domain" in RFC 5321, plus extension of "sub-domain" in RFC 6531
    private fun findLast(input: CharSequence, beginIndex: Int): Int {
        var firstInSubDomain = true
        var canEndSubDomain = false
        var firstDot = -1
        var last = -1
        for (i in beginIndex until input.length) {
            val c = input[i]
            if (firstInSubDomain) {
                if (subDomainAllowed(c)) {
                    last = i
                    firstInSubDomain = false
                    canEndSubDomain = true
                } else {
                    break
                }
            } else {
                if (c == '.') {
                    if (!canEndSubDomain) break
                    firstInSubDomain = true
                    if (firstDot == -1) firstDot = i
                } else if (c == '-') {
                    canEndSubDomain = false
                } else if (subDomainAllowed(c)) {
                    last = i
                    canEndSubDomain = true
                } else {
                    break
                }
            }
        }
        return if (domainMustHaveDot && (firstDot == -1 || firstDot > last)) -1 else last
    }

    // See "Atom" in RFC 5321, "atext" in RFC 5322
    private fun localAtomAllowed(c: Char): Boolean =
        Scanners.isAlnum(c) || Scanners.isNonAscii(c) || c in "!#$%&'*+-/=?^_`{|}~"

    // See "sub-domain" in RFC 5321. The RFC 6531 extension is simplified: this also matches invalid domains.
    private fun subDomainAllowed(c: Char): Boolean = Scanners.isAlnum(c) || Scanners.isNonAscii(c)
}
