package ditto.ide.textmate

/** No Oniguruma engine is linked into the browser target; native lexers (such as KotlinLanguage) run directly. */
actual class OnigurumaExpression private constructor()

actual object Oniguruma {
    actual fun warm() = Unit
    actual fun compile(source: String): OnigurumaExpression? = null
    actual fun search(expression: OnigurumaExpression, bytes: ByteArray, start: Int): IntArray? = null
}
