package ditto.ide.csv

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** CSV and TSV's module, as a JVM finds it on its class path (META-INF/services). */
class CsvModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(CsvModule)
}
