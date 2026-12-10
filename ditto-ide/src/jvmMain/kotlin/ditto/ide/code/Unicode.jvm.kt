package ditto.ide.code

internal actual object Unicode {
    actual fun isMark(cp: Int): Boolean {
        val type = Character.getType(cp)
        return type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()
    }

    actual fun isSpaceOrControl(cp: Int): Boolean = Character.isWhitespace(cp) || Character.isISOControl(cp)

    actual fun isFormat(cp: Int): Boolean = Character.getType(cp) == Character.FORMAT.toInt()

    actual fun script(cp: Int): String? {
        val script = Character.UnicodeScript.of(cp)
        return if (script == Character.UnicodeScript.COMMON || script == Character.UnicodeScript.INHERITED) null else script.name
    }

    actual fun bidiLevels(text: String): ByteArray? {
        if (!java.text.Bidi.requiresBidi(text.toCharArray(), 0, text.length)) return null
        val bidi = java.text.Bidi(text, java.text.Bidi.DIRECTION_LEFT_TO_RIGHT)
        return ByteArray(text.length) { bidi.getLevelAt(it).toByte() }
    }

    actual fun nfc(text: String): String = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC)
}
