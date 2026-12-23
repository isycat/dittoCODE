# Notebooks: Markdown whose code blocks run (IDE-163)

A notebook is a plain Markdown file. There is no notebook file type and no notebook format: any `.md` is one once a
block of it is run. Outputs are kept while the document is open, never in the file.

## What the person sees

- A code block whose language can run (today ` ```kotl `) shows a Run button in its top right corner, left of the copy
  button, while the pointer is over the block or a caret is in it. Nothing runs by itself.
- Run runs that block with the blocks of the same language above it, as one program, top to bottom. So a block uses
  what the blocks above declare, and a result always matches the text it ran from.
- From the first run on, every runnable block keeps its Run button, the bar over the document has Run all (Stop while
  a run is under way), and each block shows under it what it printed, as it prints it, then the value of its last
  statement, or its error with its line. Of a long output the last 50 lines show; Copy, in the result's corner while the
  pointer is over it, has all of it.
- A result is drawn fainter once the program it came from is no longer the text's: its block's code, or that of a block
  above it, changed, or a block came or went above it. Undone, it is as it was.
- A block whose program failed above it says so instead of showing nothing.
- Ctrl+Enter runs the caret's block; Shift+Enter runs it and puts the caret in the next one at once. Both are heard only while
  the caret is in a block that can run, in the live view: anywhere else they stay Markdown's own.

## Cost

A document never run costs what the same document costs where nothing can run (the owner's requirement). So nothing is
composed, kept or listened to for a block being runnable:

- The copy button's hearing of the pointer is the block's (`CornerHearing`), and looks up the runner only once the
  pointer itself moves over the block. Blocks passing under a still pointer as the text scrolls do nothing.
- The caret in a block is the state that shows its fences already. The Run button, shown then, tells the notebook which
  block the keys run.
- Results have a place in the layout only once the view knows the document was run (`Page.ran`), asked once a view.
- kotl's library is read at the first run; the notebook listens to the text from the first run on.

What is left is one `Notebook` a document. `NotebookCostTest` compares the bytes allocated opening, typing and scrolling
with and without blocks that can run, and fails past 12 KB for 60 blocks. Measured 2026-12-23 through the whole document
panel against dev (120 blocks, JVM, median of 10): open 73.1 ms and 2,985 KB (dev 72.1 ms, 3,013 KB), 60 keys 550 ms and
32,780 KB (dev 576 ms, 33,398 KB), 60 wheel notches 456 ms and 21,935 KB (dev 466 ms, 21,899 KB).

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
