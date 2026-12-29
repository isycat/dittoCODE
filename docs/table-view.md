# CSV and TSV as tables (IDE-36)

12-06: "Support csv/tsv with a proper table view (togglable to edit source view) with search tools etc. a la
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
  right-aligned, the count, sum and average of the selection over its tools. 1,048,576 rows at most.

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
   Numbers right-aligned, their names too. The theme's colours, in the interface's letters at the code's size; what
   filters a column is said under its name.
3. Sort from the header: click cycles ascending, descending, as written; numbers sort as numbers, text naturally.
4. Filter: a panel floating at the table's right with one field per column (contains; `=`, `!=`, `>`, `<`, `>=`, `<=` for numbers and exact
   values), and Find (Ctrl+F) over every cell with the code editor's options (match case, whole word, regex), its
   count, next and previous, and "only rows that match".
5. Editing: typing, F2, Enter or a double click edits a cell; Enter or Tab commits, Esc cancels. The source is
   written with the file's own quoting (quoted only where needed, or where the field already was). One undo step per
   edit, shared with the source view. Delete clears the selected cells; Ctrl+C copies them as TSV, Ctrl+V pastes a
   block.
6. Keyboard as a spreadsheet: arrows, Tab, Home/End, Ctrl+Home/End, Page Up/Down, Shift to extend.
7. Table and Source switch from the switch floating at the top right (as Markdown's Source/Live/Preview), keeping the place: the cell
   the caret is in, and the caret at the cell.
8. The selection's count, and sum and average where it holds numbers, over the foot, as Excel, beside what sorts and
   filters the rows, each with a cross that ends it. The table's tools float under them; how its values are separated is
   in the pill at the bottom right.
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

## Filters, sorts and search, for the view or for the file (IDE-165)

12-15: "proper table view: complex filtering and sorting: both temporary and applyable. searchable etc".

What the best do (12-15):

- Excel: an autofilter per column: a list of the column's values with their checkboxes, searchable, "Select all";
  conditions (equals, does not equal, begins with, ends with, contains, does not contain, greater, less, between, top
  10, above average), two joined by And or Or; `*` and `?` wildcards. Filters on several columns all apply. A filtered
  column's button shows a funnel. Sort and filter change the view only; deleting the visible rows of a filtered range
  deletes only those, so "filter, then delete what shows" is how rows are taken out. Sorting rewrites the sheet.
- IntelliJ's data editor: a local filter per column from its header (values from a list, or typed), quick filters from
  a cell's menu ("Filter by this value", "Not this value"), one action clearing every column's filter, Ctrl+F row
  search, sort by several columns from the headers. The view's order is never written back.
- Data Wrangler: Viewing mode filters and sorts the view only (per column: value list, conditions, sort);
  Editing mode turns each step into code, and nothing is written until the person exports.
- Rainbow CSV: RBQL, a SQL-like query (`select * where a3 > 10 order by a1`) over the file, its result a new file.

What "good" means here:

1. Every filter and sort is the view's alone until the person writes it: the file and its undo history are not
   touched by looking.
2. Written on request, as one undo step that also brings the view back as it was: "Sort the file as shown" (every
   record, the filtered ones too, in the sort's order), "Delete the rows filtered out" (the file keeps the rows that
   show, in its own order), and both at once. The header stays first. After writing, the view shows the file as it now
   is, with nothing left to filter or sort. Under 2 s for 1 M rows, off the UI thread.
   The action over the table's foot, and the filter panel's "Apply to the file", write it as it shows (its rows in the
   order shown, a row edited since it was filtered among them), after a question that says what becomes of the rows.
3. Typed filters, in the filter panel, each filtering as it is typed: plain text contains; `=`, `!=`, `>`, `<`, `>=`, `<=`;
   `!text` does not contain; `^text` begins with, `text$` ends with; `*` and `?` wildcards over the whole value;
   `/regex/`; `a..b` between (numbers where both are, else text); `=` alone empty, `!=` alone not empty; conditions
   joined by `&` (and) and `|` (or, binding looser), quotes for a literal. A bad one says why under the field, and
   filters nothing.
4. Value filters as Excel's: from a column's header (right-click, the funnel shown under the pointer, or what filters it under its name),
   a list of its distinct values with their counts in the rows the other columns' filters let through, searchable,
   with Select all and Clear; the list of 100 k distinct values opens in under 0.5 s and scrolls at frame rate.
5. Quick filters from a cell's right-click: show only rows with this value, hide rows with this value; and Clear the
   column's filter, Clear every filter.
6. A filtered column's header says by what in the accent colour, as a sorted one shows its arrow; the pill at the bottom right
   says "N of M rows".
7. Search: Find (Ctrl+F) as now; the value list searchable; the filters' text kept per column while the table is
   open, put back on undoing a write.
8. Speed: filtering 1 M rows by a compound condition under 1 s off the UI thread, typing in a filter never holding a
   frame; no change to scrolling, opening or editing times measured for IDE-36.

Measured (12-15, the 100 MB table, about 1 M rows, cloud container, `-Pditto.ide.bench=true`): a compound condition
over two columns 0.37 s, a value list filter 0.36 s, a column's value list of 8 values 0.16 s and of 100 k values
0.61 s (all off the UI thread); the sort applied to the file 1.3 s, the filter applied 0.9 s, each to its frame, of
which 30 to 115 ms on the UI thread; undoing either 65 ms. The whole-file change is now made and split into lines off
the UI thread (`CodeEditor.change` with a `TextChange.ofLines` made ahead), which also took adding a column from 2.2 s
to 1.4 s and deleting one from 2.2 s to 1.1 s (their UI-thread part from 0.8 to 1.1 s down to under 0.12 s).

## Markdown tables in the live view (CODE-23)

12-23: "MD table but interactive table you can sort and page should be feature of our md editor only in wysiwyg mode as
well as in output blocks". Only the live view does this; Preview and Source show the table as written.

1. An arrow at the right of a column's name, in the cell's own padding, sorts by it: up, down, then as written; Shift
   adds a column. It shows under the pointer and while it sorts, so a table nobody sorts is the preview's to the pixel.
   The order is the CSV table's (`TableSort.kt`): numbers as numbers, text naturally, empty cells last.
2. A table of more than 50 rows shows 25 at a time, with the page before, the next and "Show all" under it. A caret or a
   match in a row of another page brings that page.
3. Neither touches the text or its undo steps (`TableShown.kt`). Cells are edited as they show: Tab, Enter and the
   arrows go to the next row shown, and a row stays where it is as it is typed in, until the arrow is clicked again.
4. A selection over several rows is still the text's: in a sorted table it holds the rows written between its ends.
5. A table nobody sorts costs what it did before (12-23, JVM, 80 small tables and 6 of 45 rows, before and after by
   turns): opening, typing and scrolling take the same time, and allocate under 1% more, about what two runs differ by.
