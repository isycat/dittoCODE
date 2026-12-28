# Notebooks: Markdown whose code blocks run (IDE-163)

A notebook is a plain Markdown file. There is no notebook file type and no notebook format: any `.md` is one once a
block of it is run. What a block did is saved in the file under it, as Org mode does.

## What the person sees

- A code block whose language can run (` ```kotl `, ` ```python `) shows a Run button in its top right corner, left of the copy
  button, while the pointer is over the block or a caret is in it. Nothing runs by itself.
- Run runs that block with the blocks of the same language above it, as one program, top to bottom. So a block uses
  what the blocks above declare, and a result always matches the text it ran from.
- From the first run on, every runnable block keeps its Run button, a bar at the foot of the text has Run all (Stop while
  a run is under way). Once the run ends, what a block printed, then the value of its last statement, or its error with
  its line, is written under it in the document (below), one step to undo. Text typed during the run stays, and a block
  whose code is another by then gets nothing.
- Variables, left of Run all where the last run left any, lists each variable's name, type and what it held as the run
  ended. Python's modules, functions, classes and `_names` are left out, and kotl's properties with a getter.
- Running one block writes that block's output, renews the outputs the blocks above it have, and writes the error of the
  one that failed.
- A last value that is a list is a table with the public properties its element type declares, nothing more of its
  elements' own classes: a `List<Animal>` of dogs has the columns of `Animal`, an empty list its headings. A map, and a
  list of pairs, is a table of two columns. A list of numbers or texts stays text.
- `markdown("...")` gives a value that shows as the Markdown it is where a block ends with it. Only blocks have it: it is
  not kotl's (`KotlBlocks`).
- A picture a block gave or drew is a picture in the document: in the file as base64 data, which GitHub does not show,
  or in a file beside it (Preferences, Markdown, Pictures). A block writes over the file its last run made, unless the
  document names that file elsewhere too.
- A block whose program failed above it says so instead of showing nothing.
- Ctrl+Enter runs the caret's block; Shift+Enter runs it and puts the caret in the next one at once. Both are heard only while
  the caret is in a block that can run, in the live view or the source with the preview beside it: anywhere else they
  stay Markdown's own.
- Once the document was run, its blocks are checked and completed as kotl files are, each knowing what the blocks above
  it declare: a problem is underlined and says what it is under the pointer, the completion list opens as a word is
  typed. Ctrl+Shift+Space in a block asks for completion before any run too.

## Python

- The Python is the `.venv` or `venv` of the document's directory or of the nearest one above it, else `python3`,
  `python` (on Windows also `py`) on the PATH, 3.8 or newer. Where there is none the block's output says so.
- It starts in the document's directory, so `open("trips.csv")` is the file beside the document. It is an ordinary
  program with all the person's rights: it runs only when asked to, and Stop ends it.
- The value of the last expression shows, unless it ends in `;`. A pandas or polars frame, a dict, and a list of dicts,
  dataclasses or named tuples are tables; an object with `_repr_markdown_`, `_repr_png_` or `_repr_jpeg_` is that.
- Completion and problems come from the Python language server installed: Pyright, basedpyright, ty, pylsp or Jedi's, in
  the environment first, then on the PATH (`PythonServer`; `.py` files have the same one). Where there is none, blocks
  have neither. pylsp needs pyflakes to miss a name, and Jedi's sees only syntax. A document that ran Python has a server
  of its own, started once it did and ended as it closes; it is told the blocks as one file that is never written.
- The matplotlib figures a block leaves open are its pictures, so `plt.show()` is not needed.

## An output in the file

    ```kotl
    val total = 4607
    println("Total: $total kr")
    total / 3
    ```

    <!-- output -->
    ```
    Total: 4607 kr
    1535
    ```
    <!-- /output -->

- Two comments mark what the next run replaces. GitHub leaves them out, and so do the live view and the preview: they
  take no room. What stands between them is Markdown, drawn as any is: an output has no drawing of its own, and opening a
  file with outputs runs nothing and costs what the same Markdown does.
- Printed text and a value that is text are one code block, a table is a Markdown table (its first 100 rows), an error is
  a `> [!CAUTION]` note, `markdown`'s text is itself, or a code block where it would not end before the closing comment.
  The form is `NotebookOutput`'s alone.
- Of a long output the last 1,000 lines are kept, and a line says how many are not.
- In a list or a quote the output stands in it with its block. A fence that is not closed is closed.
- A document that can't be written in has no Run.

## Cost

A document never run costs what the same document costs where nothing can run (the owner's requirement). So nothing is
composed, kept or listened to for a block being runnable:

- The copy button's hearing of the pointer is the block's (`CornerHearing`), and looks up the runner only once the
  pointer itself moves over the block. Blocks passing under a still pointer as the text scrolls do nothing.
- The caret in a block is the state that shows its fences already. The Run button, shown then, tells the notebook which
  block the keys run.
- Completion and problems (`NotebookAssist`) are made at the first run, or when completion is asked for in a block.
- kotl's library is read at the first run.

What is left is one `Notebook` a document. `NotebookCostTest` compares the bytes allocated opening, typing and scrolling
with and without blocks that can run, and fails past 12 KB for 60 blocks. Measured 2026-12-23 through the whole document
panel against dev (120 blocks, JVM, median of 10): open 73.1 ms and 2,985 KB (dev 72.1 ms, 3,013 KB), 60 keys 550 ms and
32,780 KB (dev 576 ms, 33,398 KB), 60 wheel notches 456 ms and 21,935 KB (dev 466 ms, 21,899 KB).

## Parts

- `ditto.ide.CodeRunner` (ditto-ide): what runs a language's blocks as one program. `LanguageModule.runner(language,
  name)` gives one; a plugin's module may. Its `intelligence` completes and checks one document's blocks. `contained` says whether the code can reach nothing outside the program.
- `ditto.ide.code.kotlin.KotlRunner` (ditto-ide-kotlin): kotl in this process, sandboxed, 30 s, 256 MB, 1 MB of output.
  The blocks are checked as one script, whose statements it runs one after another, so what is printed and given
  meanwhile is known to be their block's.
- `ditto.ide.python.PythonRunner` (ditto-ide-python): starts Python with `PYTHON_DRIVER` and the blocks on its input, and
  reads a line of JSON for each block as it ends. What the blocks print goes to a file of the driver's, never among
  those lines.
- `ditto.ide.markdown.Notebook` (ditto-ide-markdown): finds the blocks, runs them and writes what they did
  (`NotebookOutput`) into the document; its Run button is in the corner of Markdown's own code block.

- Once a block has run, hovering the gap between blocks (or the end of the document) in the live view shows `+ Code` and
  `+ Text` controls that insert a new fenced code block (matching the nearest runnable language above) or text paragraph
  as one undoable step without shifting block layout or splitting a block from its output.
- Export in the bar writes a standalone HTML document (`.html`, with local pictures inlined and output marker comments
  omitted), clean Markdown without outputs (`-clean.md`), or a runnable script joining all blocks of a language (`.kotl`,
  `.py`) beside the file (or copies to the clipboard for an unsaved document).

## Not done yet

Other languages' runners; kotl has no pictures to give.
