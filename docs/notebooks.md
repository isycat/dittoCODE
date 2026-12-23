# Notebooks: Markdown whose code blocks run (IDE-163)

A notebook is a plain Markdown file. There is no notebook file type and no notebook format: any `.md` is one once a
block of it is run. Outputs are kept while the document is open, never in the file.

## What the person sees

- A code block whose language can run (today ` ```kotl `) shows a Run button in its top right corner, left of the copy
  button, while the pointer is over the block or a caret is in it. Nothing runs by itself.
- Run runs that block with the blocks of the same language above it, as one program, top to bottom. So a block uses
  what the blocks above declare, and a result always matches the text it ran from.
- From the first run on, every runnable block keeps its Run button, the bar over the document has Run all (Stop while
  a run is under way), and each block shows under it what it printed, the value of its last statement, and its error
  with its line. A result older than its code, or than a block above it, is drawn fainter.
- Ctrl+Enter runs the caret's block; Shift+Enter runs it and puts the caret in the next one. Both are heard only while
  the caret is in a block that can run, in the live view: anywhere else they stay Markdown's own.

## Cost

A document never run holds a `Notebook` with empty fields and does one lookup per code block as it is composed (the
runner of the word its fence names). No interpreter, no parse, no listener before the first run; kotl's library is read
at the first run. `NotebookTest.aDocumentNeverRunDrawsAsItDoesWithoutANotebook` holds the looks to the pixel.

## Parts

- `ditto.ide.CodeRunner` (ditto-ide): what runs a language's blocks as one program. `LanguageModule.runner(language,
  name)` gives one; a plugin's module may. `contained` says whether the code can reach nothing outside the program.
- `ditto.ide.code.kotlin.KotlRunner` (ditto-ide-kotlin): kotl in this process, sandboxed, 30 s, 256 MB, 1 MB of output.
  It learns which block printed what from kotl's `Interpreter.topLevelObserver` (kotl 0.1.1).
- `ditto.ide.markdown.Notebook` (ditto-ide-markdown): what ran, anchored to the text so results move with edits; the
  Run button and the result under a block are drawn by Markdown's own views (`Cell` in MarkdownView.kt), so there is one
  copy of the rendering.

## Not done yet

Completion and problems inside blocks that know the blocks above; output while a run is under way; tables, pictures
and charts as results; a variables view; adding a block between blocks; selecting and copying a result; running from
the Source view; other languages' runners; export. Other languages run programs on the person's machine and are not
contained, so they must never run unasked.
