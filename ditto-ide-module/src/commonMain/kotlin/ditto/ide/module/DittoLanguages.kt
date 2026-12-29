package ditto.ide.module

import ditto.ide.LanguageModule
import ditto.ide.modules.KotlinModule
import ditto.ide.modules.RustModule
import ditto.ide.modules.JsonModule
import ditto.ide.modules.YamlModule
import ditto.ide.modules.TomlModule
import ditto.ide.markdown.MarkdownModule
import ditto.ide.slang.SlangModule
import ditto.ide.csv.CsvModule
import ditto.ide.makefile.MakefileModule
import ditto.ide.shell.ShellModule
import ditto.ide.go.GoModule
import ditto.ide.java.JavaModule
import ditto.ide.python.PythonModule
import ditto.ide.c.CModule
import ditto.ide.cpp.CppModule
import ditto.ide.typescript.TypeScriptModule
import ditto.ide.html.HtmlModule
import ditto.ide.css.CssModule
import ditto.ide.mermaid.MermaidModule
import ditto.ide.svg.SvgModule

/** The language modules dittoCODE is built with (IDE-137), given to it as a program starts. */
object DittoLanguages {
    val modules: List<LanguageModule> = listOf(KotlinModule, RustModule, JsonModule, YamlModule, TomlModule, CsvModule, SlangModule, MarkdownModule, MakefileModule, ShellModule, GoModule, PythonModule, JavaModule, CModule, CppModule, TypeScriptModule, HtmlModule, CssModule, MermaidModule, SvgModule)

    /** Gives the editor [modules]: first thing as a program starts, before any language is read. */
    fun install() = LanguageModule.install(modules)
}
