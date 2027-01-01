package ditto.ide.code.kotlin

/**
 * `.kotl` scripts (isycat/kotl, a Kotlin-syntax embedded scripting language), analysed as Kotlin scripts by the K2
 * frontend and named `"kotl"` in the status bar.
 */
class KotlDialect : KotlinDialect {
    override val extensions: List<String> = listOf("kotl")
    override val script: Boolean = true
    override val displayName: String = "kotl"
}
