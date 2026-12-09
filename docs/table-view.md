# CSV and TSV as tables (IDE-36)

Isabella 12-06: "Support csv/tsv with a proper table view (togglable to edit source view) with search tools etc. a la
dataspell". The bar is the best of IntelliJ/DataSpell's table editor, VS Code's Data Wrangler and Rainbow CSV, and
Excel's grid, in looks, speed and UX.

## What the others do

- IntelliJ / DataSpell (Ultimate only): Text and Data tabs; header row on or off; formats (CSV, TSV, pipe, custom
  separators and quoting); click a header to cycle ascending, descending, unsorted, Alt+click to stack sorts; hide and
  drag columns; edit cells; transpose; copy selected rows; export. Separate filter and search bars.
- Data Wrangler: read-mostly grid, per-column filter and sort from the header menu, a summary of each column
  (distribution, missing and distinct counts), go to column.
- Rainbow CSV: colours each column in the text, aligns columns, a sticky header line, a query language.
- Excel: frozen header, an autofilter on each column, sort, find, fit a column by double-clicking its edge, numbers
  right-aligned, the count, sum and average of the selection in the status bar. 1,048,576 rows at most.

## What "good" means here (measured, not judged by eye)

Speed, on the 4-core cloud container, a 100 MB CSV (about 1 M rows, 12 columns):

1. The file opens and its first rows show with no frame over 100 ms on the UI thread; rows are indexed after that,
   off the UI thread. IntelliJ refuses files over 20 MB in its editor; VS Code warns at 50 MB.
2. Scrolling and jumping anywhere (Ctrl+End) draw each frame in under 16 ms.
3. Sorting or filtering 1 M rows takes under 1 s, off the UI thread, and the table keeps answering meanwhile.
4. A cell edit writes the source in under 16 ms; the row index follows an edit without reading the whole file again.

Looks and UX:

1. A sticky header row and a row-number column, as Excel and IntelliJ; a header detected from the first row, and
   switchable.
2. Columns sized to their content from a sample, resized by dragging a header edge, fitted by double-clicking it.
   Numbers right-aligned. The theme's colours, the IDE's code font.
3. Sort from the header: click cycles ascending, descending, as written; numbers sort as numbers, text naturally.
4. Filter: a filter row with one field per column (contains; `=`, `!=`, `>`, `<`, `>=`, `<=` for numbers and exact
   values), and Find (Ctrl+F) over every cell with the code editor's options (match case, whole word, regex), its
   count, next and previous, and "only rows that match".
5. Editing: typing, F2, Enter or a double click edits a cell; Enter or Tab commits, Esc cancels. The source is
   written with the file's own quoting (quoted only where needed, or where the field already was). One undo step per
   edit, shared with the source view. Delete clears the selected cells; Ctrl+C copies them as TSV, Ctrl+V pastes a
   block.
6. Keyboard as a spreadsheet: arrows, Tab, Home/End, Ctrl+Home/End, Page Up/Down, Shift to extend.
7. Table and Source switch from the document's bar (as Markdown's Source/Live/Preview), keeping the place: the cell
   the caret is in, and the caret at the cell.
8. The selection's count, and sum and average where it holds numbers, at the foot, as Excel.
9. RFC 4180 throughout: quoted fields, doubled quotes, line breaks inside quotes, ragged rows shown as they are.

10. Sort by several columns: Shift+click on a column's sort arrow adds it after those sorted by (or turns it, or takes
    it out); each arrow shows its place in the order, as Excel's custom sort and IntelliJ's tables do.
11. Columns added (to the right of the caret's, Alt+Shift+Insert) and deleted (those selected, Ctrl+Shift+Delete) in
    every record, as one undo step that also puts filters, widths and the sort back. Worked out off the UI thread.
12. Replace in cells (Ctrl+R): Replace (the caret's cell, then the next) and Replace All (every cell the filters
    show), with the find options and a regular expression's groups, one undo step each, written with the file's quoting.
13. Input methods: the table is an input method client while it has the keys, so Japanese, Chinese or Korean typed
    over a cell composes in the cell (underlined) and, committed, starts typing into it, as a Latin key does.
14. The source view colours each column in its own colour (ten, from the theme), as Rainbow CSV does, quoted values
    over several lines included.

Measured with the follow-up (12-09, same container, busier than the first run): sort by two columns 1.7 s, add a
column to every record 1.6 s off the UI thread (about 0.2 s on it), delete one 1.4 s, replace all over 100 k cells
1.5 s; undoing a whole-file column change 0.5 s on the UI thread. A change to many records goes as one change over
its lines, so its undo step holds that text twice.

Later: column summaries as Data Wrangler, hiding and moving columns, transposing.
