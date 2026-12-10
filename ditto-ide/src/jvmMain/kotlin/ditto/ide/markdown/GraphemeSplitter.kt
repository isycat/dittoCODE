// Ported from grapheme-splitter 1.0.4 (orling/grapheme-splitter, MIT, Copyright (c) 2015 Orlin Georgiev), as Markdown All
// in One 3.6.3 carries it, its property table read from that copy. Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.markdown

/**
 * Text split into grapheme clusters as grapheme-splitter 1.0.4 splits it (UAX #29's extended grapheme clusters, by the
 * Unicode 10 rules it was written for: emoji modifiers, ZWJ sequences only onto `Glue_After_Zwj` and `E_Base_GAZ`, and
 * regional indicators in pairs), so tables are measured as Markdown All in One measures them.
 */
object GraphemeSplitter {
    // Grapheme break properties, as grapheme-splitter numbers them.
    private const val CR = 0
    private const val LF = 1
    private const val CONTROL = 2
    private const val EXTEND = 3
    private const val REGIONAL_INDICATOR = 4
    private const val SPACING_MARK = 5
    private const val L = 6
    private const val V = 7
    private const val T = 8
    private const val LV = 9
    private const val LVT = 10
    private const val OTHER = 11
    private const val PREPEND = 12
    private const val E_BASE = 13
    private const val E_MODIFIER = 14
    private const val ZWJ = 15
    private const val GLUE_AFTER_ZWJ = 16
    private const val E_BASE_GAZ = 17

    // Ranges of code points and their property, in order, none overlapping: each "gap.length.property" in hex, its
    // start that far past the last one's end (the first from 0), every code point outside them OTHER.
    private const val TABLE =
        "0.9.2 1.0.1 1.1.2 1.0.0 1.11.2 60.20.2 e.0.2 253.6f.3 114.6.3 108.2c.3 2.0.3 2.1.3 2.1.3 2.0.3 " +
        "39.5.c b.a.3 2.0.2 2f.14.3 11.0.3 66.6.3 1.0.c 2.5.3 3.1.3 2.3.3 22.0.c 2.0.3 1f.1a.3 5c.a.3 3b.8.3 " +
        "23.3.3 2.8.3 2.2.3 2.4.3 2c.2.3 79.d.3 1.0.c 1.1f.3 1.0.5 37.0.3 1.0.5 1.0.3 2.2.5 1.7.3 1.3.5 " +
        "1.0.3 1.1.5 2.6.3 b.1.3 1e.0.3 1.1.5 39.0.3 2.0.3 1.1.5 1.3.3 3.1.5 3.1.5 1.0.3 a.0.3 b.1.3 1e.1.3 " +
        "1.0.5 39.0.3 2.2.5 1.1.3 5.1.3 3.2.3 4.0.3 1f.1.3 4.0.3 c.1.3 1.0.5 39.0.3 2.2.5 1.4.3 2.1.3 1.0.5 " +
        "2.1.5 1.0.3 15.1.3 17.5.3 2.0.3 1.1.5 39.0.3 2.1.3 1.0.5 1.3.3 3.1.5 3.1.5 1.0.3 9.1.3 b.1.3 1f.0.3 " +
        "3c.0.3 1.0.5 1.0.3 1.1.5 4.2.5 2.2.5 1.0.3 a.0.3 29.0.3 1.2.5 3b.2.3 1.3.5 2.2.3 2.3.3 8.1.3 c.1.3 " +
        "1e.0.3 1.1.5 39.0.3 2.0.5 1.0.3 1.1.5 1.0.3 1.1.5 2.0.3 1.1.5 2.1.5 1.1.3 8.1.3 c.1.3 1d.1.3 1.1.5 " +
        "38.1.3 2.0.3 1.1.5 1.3.3 2.2.5 2.2.5 1.0.3 1.0.c 9.0.3 b.1.3 1f.1.5 47.0.3 5.0.3 1.1.5 1.2.3 2.0.3 " +
        "2.6.5 1.0.3 13.1.5 3e.0.3 2.0.5 1.6.3 d.7.3 63.0.3 2.0.5 1.5.3 2.1.3 c.5.3 4b.1.3 1c.0.3 2.0.3 " +
        "2.0.3 5.1.5 32.d.3 1.0.5 1.4.3 2.1.3 6.a.3 2.23.3 a.0.3 67.3.3 1.0.5 1.5.3 2.1.3 1.1.5 1.1.3 18.1.5 " +
        "1.1.3 5.2.3 11.3.3 e.0.3 2.0.5 1.1.3 7.0.3 10.0.3 63.5f.6 1.47.7 1.57.8 15e.2.3 3b3.2.3 1e.2.3 " +
        "1e.1.3 1f.1.3 41.1.3 1.0.5 1.6.3 1.7.5 1.0.3 1.1.5 1.a.3 a.0.3 2e.2.3 1.0.2 77.1.3 23.0.3 77.2.3 " +
        "1.3.5 1.1.3 1.2.5 5.1.5 1.0.3 1.5.5 1.2.3 dc.1.3 1.1.5 1.0.3 3a.0.5 1.0.3 1.0.5 1.6.3 2.0.3 2.0.3 " +
        "3.7.3 1.5.5 1.9.3 3.0.3 31.e.3 42.3.3 1.0.5 30.0.3 1.0.5 1.4.3 1.0.5 1.0.3 1.4.5 1.0.3 1.1.5 27.8.3 " +
        "d.1.3 1.0.5 1f.0.5 1.3.3 1.1.5 1.1.3 1.0.5 1.2.3 39.0.3 1.0.5 1.1.3 1.2.5 1.0.3 1.0.5 1.2.3 1.1.5 " +
        "31.7.5 1.7.3 1.1.5 1.1.3 99.2.3 2.c.3 1.0.5 1.6.3 5.0.3 5.1.5 1.0.3 3.0.5 1.1.3 c7.39.3 2.4.3 " +
        "20c.0.2 1.0.3 1.0.f 1.1.2 19.6.2 32.f.2 61.20.3 52d.0.d 23.0.10 2.0.10 53.1.10 63.0.d f.0.10 2.3.d " +
        "57.0.10 58b.2.3 8e.0.3 61.1f.3 22b.5.3 6a.1.3 75d5.3.3 2.9.3 21.1.3 51.1.3 111.0.3 4.0.3 5.0.3 " +
        "18.1.5 1.1.3 1.0.5 59.1.5 33.f.5 1.1.3 1b.11.3 35.7.3 1a.a.3 1.1.5 d.1c.6 4.2.3 1.0.5 30.0.3 1.1.5 " +
        "1.3.3 1.1.5 1.0.3 1.3.5 25.0.3 44.5.3 1.1.5 1.1.3 1.1.5 1.1.3 d.0.3 9.0.3 1.0.5 2f.0.3 34.0.3 2.2.3 " +
        "3.1.3 6.1.3 2.0.3 2a.0.5 1.1.3 1.1.5 6.0.5 1.0.3 ed.1.5 1.0.3 1.1.5 1.0.3 1.1.5 2.0.5 1.0.3 13.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 " +
        "1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a 1.0.9 1.1a.a " +
        "1.0.9 1.1a.a d.16.7 5.30.8 5.7ff.2 1b1f.0.3 2e2.f.3 11.f.3 d0.0.2 9f.1.3 51.b.2 202.0.3 e3.0.3 " +
        "96.4.3 687.2.3 2.1.3 6.3.3 29.2.3 5.0.3 a6.1.3 51a.0.5 1.0.3 1.0.5 36.e.3 39.2.3 1.0.5 2e.2.5 1.3.3 " +
        "1.1.5 1.1.3 3.0.c 43.2.3 25.4.3 1.0.5 1.7.3 3f.0.3 d.1.3 1.0.5 31.2.5 1.8.3 1.1.5 2.1.c 7.2.3 " +
        "60.2.5 1.2.3 1.1.5 1.0.3 1.0.5 1.1.3 7.0.3 a1.0.3 1.2.5 1.7.3 16.1.3 1.1.5 39.0.3 2.0.3 1.0.5 1.0.3 " +
        "1.3.5 3.1.5 3.2.5 a.0.3 b.1.5 3.6.3 4.4.3 c1.2.5 1.7.3 1.1.5 1.2.3 1.0.5 1.0.3 6a.0.3 1.1.5 1.5.3 " +
        "1.0.5 1.0.3 1.1.5 1.0.3 1.0.5 1.1.3 1.0.5 1.1.3 ec.0.3 1.1.5 1.3.3 3.3.5 1.1.3 1.0.5 1.1.3 1c.1.3 " +
        "53.2.5 1.7.3 1.1.5 1.0.3 1.0.5 1.1.3 6b.0.3 1.0.5 1.0.3 1.1.5 1.5.3 1.0.5 1.0.3 66.2.3 1.1.5 1.3.3 " +
        "1.0.5 1.4.3 2d6.5.3 1.1.5 1.1.3 29.5.3 1.0.5 1.0.c 1.3.3 9.0.3 a.5.3 1.1.5 1.2.3 2b.3.c 1.c.3 1.0.5 " +
        "1.1.3 196.0.5 1.6.3 2.5.3 1.0.5 1.0.3 53.15.3 2.0.5 1.6.3 1.0.5 1.1.3 1.0.5 1.1.3 7b.5.3 4.0.3 " +
        "2.1.3 2.6.3 1.0.c 1.0.3 4da9.4.3 3c.6.3 41b.2d.5 11.3.3 4d0b.1.3 2.3.2 14c2.0.3 1.0.5 1.2.3 4.0.5 " +
        "1.4.3 1.7.2 1.7.3 3.6.3 1f.3.3 95.2.3 7bc.36.3 5.31.3 9.0.3 f.0.3 17.4.3 2.e.3 551.6.3 2.10.3 3.6.3 " +
        "2.1.3 2.4.3 8a6.6.3 6e.6.3 89c.19.4 109.0.10 36.0.10 35.0.10 12.0.d e.0.10 11.0.10 4.0.10 1a.2.d " +
        "3.0.d 3.2.d 1f.0.10 2.0.10 e.4.e 43.1.d 3.a.d 16.3.11 5.0.d 2.8.d 4.0.d 5.2.d 2.2.d 4.0.10 1f.0.d " +
        "11.1.10 6b.0.10 5.0.10 48.1.d 5.0.d 16.0.d 5.1.d 52.0.10 5d.2.d 4.4.d 31.0.10 12.0.10 11.0.d 11.2.d " +
        "a.0.d c.0.d 24c.4.d 2.1.d 7.0.d a.9.d 4.1.d 93.c.d c0623.1f.2 1.5f.3 1.7f.2 1.ef.3 1.e0f.2 "

    private val starts: IntArray
    private val ends: IntArray
    private val properties: IntArray

    init {
        val entries = TABLE.trim().split(' ')
        starts = IntArray(entries.size)
        ends = IntArray(entries.size)
        properties = IntArray(entries.size)
        var previous = 0
        for ((index, entry) in entries.withIndex()) {
            val (gap, length, property) = entry.split('.').map { it.toInt(16) }
            starts[index] = previous + gap
            ends[index] = starts[index] + length
            properties[index] = property
            previous = ends[index]
        }
    }

    private fun property(codePoint: Int): Int {
        var low = 0
        var high = starts.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            when {
                codePoint < starts[mid] -> high = mid - 1
                codePoint > ends[mid] -> low = mid + 1
                else -> return properties[mid]
            }
        }
        return OTHER
    }

    /** The code point at [index], as grapheme-splitter reads it: a lone surrogate's own value, a pair's from either half. */
    private fun codePointAt(text: String, index: Int): Int {
        val c = text[index].code
        if (c in 0xD800..0xDBFF && index < text.length - 1) {
            val next = text[index + 1].code
            return if (next in 0xDC00..0xDFFF) 1024 * (c - 0xD800) + (next - 0xDC00) + 0x10000 else c
        }
        if (c in 0xDC00..0xDFFF && index >= 1) {
            val before = text[index - 1].code
            return if (before in 0xD800..0xDBFF) 1024 * (before - 0xD800) + (c - 0xDC00) + 0x10000 else c
        }
        return c
    }

    private const val NOT_BREAK = 0
    private const val BREAK_START = 1
    private const val BREAK = 2
    private const val BREAK_LAST_REGIONAL = 3
    private const val BREAK_PENULTIMATE_REGIONAL = 4

    /** Whether there is a break between [mid] (the properties after [start]) and [end] (`shouldBreak`): NOT_BREAK where not. */
    private fun shouldBreak(start: Int, mid: List<Int>, end: Int): Int {
        val all = ArrayList<Int>(mid.size + 2).apply { add(start); addAll(mid); add(end) }
        val previous = all[all.size - 2]
        val next = end
        // GB10 (emoji modifier sequences) after extends.
        val eModifierIndex = all.lastIndexOf(E_MODIFIER)
        if (eModifierIndex > 1 && all.subList(1, eModifierIndex).all { it == EXTEND } && start != EXTEND && start != E_BASE && start != E_BASE_GAZ) return BREAK
        // GB12, GB13: regional indicators in pairs.
        val rIndex = all.lastIndexOf(REGIONAL_INDICATOR)
        if (rIndex > 0 && all.subList(1, rIndex).all { it == REGIONAL_INDICATOR } && previous != PREPEND && previous != REGIONAL_INDICATOR) {
            return if (all.count { it == REGIONAL_INDICATOR } % 2 == 1) BREAK_LAST_REGIONAL else BREAK_PENULTIMATE_REGIONAL
        }
        if (previous == CR && next == LF) return NOT_BREAK
        if (previous == CONTROL || previous == CR || previous == LF) {
            return if (next == E_MODIFIER && mid.all { it == EXTEND }) BREAK else BREAK_START
        }
        if (next == CONTROL || next == CR || next == LF) return BREAK_START
        if (previous == L && (next == L || next == V || next == LV || next == LVT)) return NOT_BREAK
        if ((previous == LV || previous == V) && (next == V || next == T)) return NOT_BREAK
        if ((previous == LVT || previous == T) && next == T) return NOT_BREAK
        if (next == EXTEND || next == ZWJ) return NOT_BREAK
        if (next == SPACING_MARK) return NOT_BREAK
        if (previous == PREPEND) return NOT_BREAK
        val previousNonExtend = if (all.contains(EXTEND)) all.lastIndexOf(EXTEND) - 1 else all.size - 2
        if ((all[previousNonExtend] == E_BASE || all[previousNonExtend] == E_BASE_GAZ) &&
            all.subList(previousNonExtend + 1, all.size - 1).all { it == EXTEND } && next == E_MODIFIER
        ) {
            return NOT_BREAK
        }
        if (previous == ZWJ && (next == GLUE_AFTER_ZWJ || next == E_BASE_GAZ)) return NOT_BREAK
        if (mid.contains(REGIONAL_INDICATOR)) return BREAK
        if (previous == REGIONAL_INDICATOR && next == REGIONAL_INDICATOR) return NOT_BREAK
        return BREAK_START
    }

    /** Where the cluster starting at [index] of [text] ends (`nextBreak`). */
    private fun nextBreak(text: String, index: Int): Int {
        if (index < 0) return 0
        if (index >= text.length - 1) return text.length
        val first = property(codePointAt(text, index))
        val mid = ArrayList<Int>()
        for (i in index + 1 until text.length) {
            // The second half of a pair is not a place to break.
            if (text[i - 1].code in 0xD800..0xDBFF && text[i].code in 0xDC00..0xDFFF) continue
            val next = property(codePointAt(text, i))
            if (shouldBreak(first, mid, next) != NOT_BREAK) return i
            mid += next
        }
        return text.length
    }

    /** [text]'s grapheme clusters, in order. */
    fun split(text: String): List<String> {
        val out = ArrayList<String>()
        var index = 0
        while (true) {
            val end = nextBreak(text, index)
            if (end >= text.length) break
            out += text.substring(index, end)
            index = end
        }
        if (index < text.length) out += text.substring(index)
        return out
    }

    /** How many grapheme clusters [text] has. */
    fun count(text: String): Int {
        var count = 0
        var index = 0
        while (true) {
            val end = nextBreak(text, index)
            if (end >= text.length) break
            index = end
            count++
        }
        if (index < text.length) count++
        return count
    }
}
