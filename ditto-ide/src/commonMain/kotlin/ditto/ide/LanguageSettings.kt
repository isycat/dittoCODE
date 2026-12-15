package ditto.ide

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import toolkit.files.Preferences
import toolkit.text.SourceText

/**
 * A setting a language module declares (IDE-152), shown on the module's own page under Preferences ▸ Code and kept
 * with the code editors' settings ([IdeSettings.store]) under [key]. [label] and [tip] are source text, said in the
 * person's language where drawn. Set, [value] holds for this run alone, as a test sets it; [choose] keeps the choice.
 */
sealed class LanguageSetting<T>(val key: String, val label: SourceText, val tip: SourceText, val default: T) {
    private val preferences: Preferences? get() = IdeSettings.store
    private val state: MutableState<T> by lazy { mutableStateOf(kept()) }

    /** The value in use, read as state. */
    var value: T
        get() = state.value
        set(value) {
            state.value = value
        }

    /** [default] as the page names it, for its reset. */
    abstract fun nameOf(value: T): String

    protected abstract fun parse(text: String): T?
    protected abstract fun text(value: T): String

    /** The value kept for this setting where none is kept under [key] (one an older setting kept); null for [default]. */
    protected open fun before(preferences: Preferences): T? = null

    private fun kept(): T {
        val store = preferences ?: return default
        return store.read(key)?.trim()?.let(::parse) ?: before(store) ?: default
    }

    /** Uses [value] and keeps it. */
    fun choose(value: T) {
        this.value = value
        preferences?.write(key, text(value))
    }

    /** Reads it again from where the settings are kept now ([IdeSettings.store]). */
    fun reload() {
        state.value = kept()
    }

    /** On or off. [was] is a key an older setting kept it under, read where none is kept under [key]. */
    class Toggle(key: String, label: SourceText, tip: SourceText, default: Boolean = false, private val was: List<String> = emptyList()) :
        LanguageSetting<Boolean>(key, label, tip, default) {
        override fun nameOf(value: Boolean): String = if (value) "on" else "off"
        override fun parse(text: String): Boolean? = text.toBooleanStrictOrNull()
        override fun text(value: Boolean): String = value.toString()
        override fun before(preferences: Preferences): Boolean? = was.firstNotNullOfOrNull { preferences.read(it)?.trim()?.toBooleanStrictOrNull() }
    }

    /** One of [choices], each kept as its [id] and shown as its [name] (source text). */
    class Choice<T>(key: String, label: SourceText, tip: SourceText, val choices: List<T>, default: T, val id: (T) -> String, val name: (T) -> SourceText) :
        LanguageSetting<T>(key, label, tip, default) {
        init {
            require(default in choices) { "$key: its default is one of its choices" }
        }

        override fun nameOf(value: T): String = name(value)
        override fun parse(text: String): T? = choices.firstOrNull { id(it) == text }
        override fun text(value: T): String = id(value)
    }
}
