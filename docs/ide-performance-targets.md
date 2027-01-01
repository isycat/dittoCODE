# IDE performance targets

What "good" means for dittoCODE's speed, measured beside VS Code and IntelliJ IDEA (backlog IDE-11). The bar is
to beat both on every row, measured the same way on the same machine, never estimated.

## How it is measured

From outside each editor, by `scripts/ide-bench.py` (its header says how to run it), on one Linux machine:

- Each editor runs on a private Xvfb whose screen is memory-mapped (`Xvfb -fbdir`), so a frame is seen the moment the
  X server has it. Keys go in through XTEST, as a person's do. Typing is Typometer's method: a key sent, then the first
  frame in which the caret's line differs; before each key the line has been still for 150 ms.
- Start: from launching the editor with a file to its window showing that file exactly as it shows it settled
  (coloured, and for dittoCODE and IntelliJ analysed, with its "N usages" lines). The editor's own caret is kept out
  of the compared region.
- Memory: the proportional set size of all the editor's processes once settled.
- Kotlin analysis, completion and Find Usages are timed inside dittoCODE by `IdeBudgetTest`, which runs every
  day in the daily suite's timing budgets (`dailyTimingBudgets`), alone on the machine.

The file is `CompositionStore.kt` (1,208 lines) with its module and two of the game engine's modules it uses (18 files,
3,176 lines), kept as ditto-ide-analysis' test resources (`benchmark/module`) so the numbers do not move as those modules
change. Typing is in a comment line, so no editor offers completion as the key is typed.

The machine is a 4-core container without a graphics card: every editor draws through software (dittoCODE
through Mesa's llvmpipe, VS Code through Chromium's own). The absolute times are slower than on a desktop with a
graphics card, and the order between editors is what this table is for.

Editors: dittoCODE at dev (12-02), VS Code 1.148.0 (no Kotlin extension: plain text, the editor core alone),
IntelliJ IDEA 2026.3.1 (bundled Kotlin plugin).

## Targets and results

Measured 12-02 in the cloud. Typing: three runs of 200 keys and 200 deletes each, after 100 keys of warm-up, given as
first run / last run: dittoCODE's times fall over its first 500 keys as the JVM compiles its code, VS Code's do
not.

| What | Target | dittoCODE | VS Code 1.148 | IntelliJ 2026.3.1 | Met |
|---|---|---|---|---|---|
| Typing, key to pixels, median | below both | 20.1 / 13.9 ms | 22.2 / 21.0 ms | not yet measured | VS Code: yes |
| Typing, key to pixels, p99 | below both | 46 / 25 ms | 32 / 28 ms | not yet measured | VS Code: only once warm |
| Deleting, key to pixels, median | below both | 16.5 / 12.7 ms | 26.3 / 24.5 ms | not yet measured | VS Code: yes |
| Start to the file shown, coloured by its grammar | below both | 1.85 s | 4.5 to 5.3 s (plain text) | not yet measured | VS Code: yes |
| Start to the file analysed (semantic colours, usages) | below IntelliJ | 9.6 to 10.3 s (11.4 to 11.8 s before 12-02) | no Kotlin analysis | not yet measured | open |
| Memory once settled | below both | 747 MB | 921 MB | not yet measured | VS Code: yes |
| Kotlin analysis of the file, warm, after an edit (12-22) | 100 ms | 451 to 531 ms | none | not yet measured | no |
| Completion after a dot, warm, after an edit (12-22) | 100 ms | 181 ms (378 ms before) | none | not yet measured | no |
| Find Usages of a class, warm, after an edit (12-22) | 100 ms | 110 ms (431 ms before) | none | not yet measured | nearly |

A tenth of a second is the target for each Kotlin action: what a person reads as at once. `IdeBudgetTest` prints each
time beside its target and fails past a ceiling of the baseline measured on 12-02 with half again, so what has been
reached holds and the gap stays in sight. A published reference: Pavel Fatin's Typometer measurements (2015,
"Typing with pleasure") give IntelliJ IDEA's zero-latency typing 1.7 ms average on Linux on a laptop with a graphics
card, and its default mode 69 ms; the same method run here will give today's numbers.

## Scrolling

Measured 12-22 as above: the native program beside VS Code 1.151.1, compost's `md3/chip.rs` (1,018 lines, coloured by
rust-analyzer) and compost's file tree. Milliseconds from the wheel or the key to the first changed pixels, p50 / p95 of
50; a steady wheel of 60 notches a second for 4 s, in frames a second.

| | dittoCODE | VS Code |
|---|---|---|
| A wheel notch in the file | 12 / 13 | 20 / 26 |
| Page Down and Page Up | 14 / 24 | 31 / 43 |
| A wheel notch in the file tree | 12 / 17 | 15 / 24 |
| A steady wheel in the file | 57 | 60 |
| A steady wheel in the file tree | 58 | 60 |

- The 57 and 58 are the scheduler's timer, which waits whole milliseconds, where a screen tells no refresh. The host's
  `FrameScheduler` no longer adds them up (host dev 12-22, after 0.34.0); not yet measured in dittoCODE.
- A steady wheel cannot be measured on Xvfb as it stands: it rounds its made-up refresh count to the nearest, so the
  next refresh it tells is up to one and a half away, and dittoCODE, paced by it, drew 41 frames a second. The numbers
  above had that clock taken away (`xcb_register_for_special_xge` preloaded to answer none), so both editors ran on
  timers of their own. A picture is copied to the screen from the top down: count frames in a narrow band.
- Not measured on Windows or macOS, or with a graphics card.

## Giant data files

Measured on a 4-core container on four seeded generated files of 100 MB each: JSON (4.0 million lines), YAML (4.9 million), TOML (6.9 million) and Markdown (3.3 million). dittoCODE runs
as it ships, with a 2 GB heap; keys go in through XTEST and are timed from the key to the first changed pixels of the
editor (`scripts/ide-bench.py`). VS Code 1.150.0 turns colouring, folding and the minimap off for any file over
20 MB ("large file optimizations"), so its column is plain text; IntelliJ opens a file over 20 MB as plain read-only
text. dittoCODE keeps colouring, folding, spelling and Markdown's Live view at this size.

Targets, written down 12-09 before the work:

| What | Target |
|---|---|
| Open: launch to the file shown, coloured | below VS Code's plain text, each kind (VS Code: JSON 4.5 s, YAML 3.2 s, TOML 2.8 s, Markdown 3.0 s) |
| Typing, key to pixels, median and p99 | no slower than the same file cut to 200 lines, and below VS Code (7.5 to 8.9 ms median, p99 10 to 12 ms) |
| Ctrl+End, Ctrl+Home, Page Down | under one frame at 60 Hz past the small file's, below VS Code |
| Fold regions | ready in the background within 2 s of the file shown or of typing stopping; taking them in under one frame |
| Memory once settled | below VS Code (JSON 992 MB, YAML 1,091 MB, TOML 1,098 MB, Markdown 1,093 MB, all its processes) |
| Markdown Live view | opens and edits at the same targets: the view reads only what it shows |
| Sizes | every file up to 1 GB opens (64 MB was the limit before 12-09) |

Results, 12-09 evening (dittoCODE dev 63a09ee; open and YAML folds 12-10, 10c726b and 274e397; first frame after each key;
memory as the packaged program runs, with its periodic collection):

| What | Before (12-09) | Now | VS Code 1.150 | Target |
|---|---|---|---|---|
| Open JSON / YAML / TOML / Markdown, to the last frame | 3.0 / 3.1 / 3.2 s / never | 2.5-2.7 / 2.7-2.9 / 2.4-2.5 / 2.9-3.1 s, coloured (small JSON 1.9-2.0 s) | 4.5 / 3.2 / 2.8 / 3.0 s, plain | met (Markdown level) |
| Typing median / p99, JSON | 171 / 459 ms | 11.8 / 25.8 ms (200 lines: 16.0 / 21 ms) | 7.5 / 12.4 ms | no cost from size: met; VS Code: missed |
| Typing median / p99, YAML / Markdown Live | not timed; Markdown never opened | 13.3 / 20.4, 19.2 / 33.8 ms | 7.5 to 8.9 ms | VS Code: missed |
| Typing median / p99, TOML | not timed | 15.4 / 30.1 ms (after IDE-35's completion fix 36b5687; before it, typing froze) | 7.5 to 8.9 ms | VS Code: missed |
| Page Down median, JSON / YAML / TOML / Markdown Live | | 20 / 30 / 20 / 56 ms (Markdown Live on an 84 KB file: 46 ms) | | JSON, YAML, TOML within a frame past small; Live view's cost is not size |
| Ctrl+End, JSON / YAML / TOML / Markdown | | 40 / 52 / 32 / 21 ms | | |
| Fold regions, JSON / YAML / Markdown source view | 0.95 s / never (heap full) / never (heap full) | 0.6 / 1.9-2.4 / 2.1 s off the interface's thread (YAML in the program: 2.5 s after an edit, 4.1 s the first, cold pass; was 5.3 s); taking them in 0 ms | none (off past 20 MB) | 2 s: JSON met; Markdown, YAML level |
| Problem checks, YAML / TOML / JSON | YAML: more than 6 GB, the heap full, keys stalled (1.3 s) | run where they fit a quarter of the heap: up to about 11 / 18 MB, JSON every size (0.5 s on 100 MB) | none past 50 MB (files that large are not given to extensions) | no stalls: met |
| Whole-file undo | 75 ms | 8 ms with the editor (0.2 ms the buffer) | | met |
| Memory settled (PSS), JSON / YAML / TOML / Markdown | 1,947 / 2,465 / 1,856 / 2,516 MB | 960 / 1,261 / 1,042 / 869 MB | 992 / 1,091 / 1,098 / 1,093 MB | JSON, TOML, Markdown met; YAML missed |
| Largest file | 64 MB | 100 MB | 50 MB warning, then plain | 1 GB: missed |

Causes found and fixed:

- Every key joined the whole text into one string, twice, to tell whether the file is unsaved, and worked out every
  line's offset again to know its length (171 ms a key). The length is now kept as the text changes, and the unsaved
  mark compares only the lines changed since the text was last found the same as the file (22d1aea).
- Spikes of 400 to 800 ms every 15 s were the host's save by itself, run on the interface's thread; saves now run in
  the background and stream the lines as they stand, checking the file on disk byte by byte as they encode it (ca907ad).
- The fold pass joined the whole text at each pause; it now reads the lines where they lie (`LinesText`) and stops once
  the text changes again (ca907ad). Undoing a whole-file change rebuilt a million lines on the interface's thread; the
  change now makes its line blocks ahead (a0cc242).
- Markdown's Live view parsed the whole document (2 GB heap full); past 8 million characters it reads in parts near the
  view and lets parts far from it go (e3e0658). The source view's folding reads in parts side by side, each cut checked
  with the parser itself, giving exactly the whole parse's regions (e687679).
- YAML's parser made one object per token and found neighbours by `indexOf` (quadratic, heap full); its tokens,
  production and tree are now arrays and its nodes are made as asked for (e400dda, 849ae1a).
- The rest of the per-line memory: a block of 1,024 lines is kept as one string and its line starts (fb9f115), the
  highlighter's per-line tables are let go of far from the view (21599d4), and the packaged program gives the heap back
  once idle (0523744). Lines far ahead of the colouring are coloured from their indent first, as VS Code does (42e3eae).
- YAML's key stalls were its problem check: its lexer copied the text up to each quoted scalar's end (115 GB allocated
  on 100 MB) and its tree needs more than 6 GB there. The copy is gone, short lexemes are kept once (a 28% smaller tree),
  and a check runs only where its measured memory fits a quarter of the heap (63a09ee).
- Opening, the code theme was published only once every language's grammar was ready (all ten, after the first frame),
  and the IDE's module asked for the theme before the program could say which file it opens. The theme now loads from
  `main` first, makes the opened file's language ready, shows, then readies the rest: 0.4 to 0.9 s sooner (10c726b).
- YAML's fold pass parsed 100 MB on one thread. It now cuts the largest block collection between its children and
  reads the parts side by side, each with the next cut's line, plus the text around them; a cut stands only where a
  lexer starting there reads as the lexer reading on, and any part that does not hold falls back to the whole parse.
  Identical regions on the YAML test suite, 466 generated edge cases and the 100 MB file (274e397). 4 vCPU: 5.3 to
  about 2 s; more cores, less.

What remains, to reach the targets missed: typing against VS Code's 8 ms (the whole window is drawn each frame: IDE-77);
YAML's first, cold fold pass (4.1 s beside the start's own work) and memory (YAML keeps 530 MB live against JSON's 360); problem checks past 11 MB of YAML and 18 MB of TOML (their trees take 40 and 25 bytes a
character; a check that streams would take them to every size); Markdown Live view's
Page Down (46 ms on a small file too); sizes past 100 MB.


## Startup on desktop

the desktop machine is what startup is judged on, measured headless:
the installed single program copied to a scratch directory, so its first start unpacks beside it as after an install,
then three warm starts; each line the IDE prints is stamped from outside it with when it arrived.

| What | Target | Measured |
|---|---|---|
| Warm start: launch to the window drawn with the file's content | 0.5 s, below VS Code and IntelliJ | not yet measured since b396c1af |
| First start after an install: launch to the window drawn (unpack included) | 1.0 s | not yet measured since b396c1af |

Before the start work (12-02, b3fb3191f, a busy PC): window drawn 3.2 to 3.6 s, second start no faster, 1,191 classes
from the archive and 12,690 from jars.

## What makes up the times

- **A key** (dittoCODE, measured inside it, warm): the key's handling 1.5 to 3 ms, composition 1.5 to 2 ms, layout
  1 ms, drawing 1.5 ms, handing the frame to the screen 6 to 17 ms. That last step is the software renderer drawing the
  whole window; with a graphics card it is the card's work. Every frame draws the whole window.
- **The first analysis**, cold: the compiler's environment 1.3 s, its libraries' sessions 0.9 s, the first analysis of
  the module 5.1 s, mostly the JVM compiling the Kotlin compiler's code as it runs (its C2 compiler threads used most
  of the processor in the first seconds). A second analysis takes 1.75 s and a warm one 0.26 s.
- **A warm analysis** after an edit: resolving 250 to 280 ms (every file's declarations, and every body of the open
  file) and checking about 100 ms. Completion resolves the body the caret is in, without the checks. Find Usages
  resolves only the bodies whose words may name what is looked for (`KotlinMentions`).

## Done

- 12-02: the compiler's environment and libraries are made as the window opens, the first analysis of a file just
  opened starts at once (after an edit it waits for typing to pause, 300 ms, as IntelliJ's daemon), and the package's
  first start analyses a Kotlin file, so its class archive holds the compiler's classes. Start to analysed: 11.4 to
  11.8 s, now 9.6 to 10.3 s.
- 12-02: completion runs no checks.
- 12-22 (IDE-164, IDE-11): a module as analysed is kept until a text of it changes, for all its files and their usage
  counts; a type left out is worked out when something asks for it; completion, Find Usages and usage counts resolve
  only the bodies they need. Hints and counts are kept with a file's text and shown at once when it opens unchanged,
  and the Kotlin of the file last opened is made ready as its directory opens. In a new JVM on the cloud machine,
  CodeView.kt (2,514 lines, in a module of 190 files):

  | What | Before | After |
  |---|---|---|
  | Hints, first analysis | 15.4 s | 12.5 s |
  | Usage counts, first analysis | 51 to 55 s, every source set that can use the file | 23 s; after the hints, 9 s for the visible declarations and 3 s more for the rest |
  | Usage counts, warm | 6 to 8 s, the file's own source set only | 1.9 to 2.6 s; 9 to 11 s after an edit of what the file declares, before 29 to 30 s |
  | Hints and counts of a file unchanged since last opened | as the first | 0.5 s after the JVM starts |
  | Hints once the project is ready | 12.6 s | 3.5 s (a 321-line file: 8.4 s, now 0.5 to 0.9 s) |
- 12-22 (IDE-164): usage counts come for the visible declarations first. A file is analysed for a count only where it
  names a declaration it can see (its package, its imports, a private one in its own file), and another platform's
  compiler starts only where such a file is: 121 files for CodeView.kt's counts, before 340. MarkdownView.kt's first
  count takes 21 s, before 39 to 41 s; after the hints, 7 s for the visible declarations and 2 s more for the rest. The
  counts and Find Usages of 28 files of this repository are the same as before, all 874 of them.
- 12-22: the package index of a classpath is read once, not again for each session and kept: after counting 7 files, 1.0 GB
  held, before 2.2 GB.
- 12-22 (IDE-164): only modules that use the file's own are searched for its declarations, for an `internal` one only its
  own module and tests, and another platform's compiler, once started, counts all the file's declarations at once. A
  count stops within 0.2 to 0.3 s for completion or any other question, and goes on after it. Counting 30 files in a row
  stays within the 2 GB the IDE's JVM may use, where it ran out at the tenth. Their counts are the same as before; Find
  Usages and rename now also find what overrides the same declaration in modules that don't use the asked one, and the
  uses of a property that a private constructor declares.
- 12-23 (IDE-164): of the visible declarations, those few files name are counted first: CodeEditor.kt's `start`, `end`,
  `empty` and `text` take most of its time. Other platforms' code is counted on a thread beside the JVM's. CodeEditor.kt's
  first counts come 21 s after the hints, before 44 to 49 s; all the visible ones after 38 s. The counts of 13 files in a
  row are the same as before.

## Open

- A whole file's analysis after an edit is 4 to 5 times its target, no faster than before 12-22 (the same machine that
  day gave the older code 457 to 541 ms). It resolves the whole open file's bodies and every
  other file's declarations again; IntelliJ resolves one declaration at a time and keeps the rest. Reaching 100 ms
  needs analysis that keeps what has not changed and resolves only what is asked (the Kotlin Analysis API, which
  IntelliJ's K2 mode and JetBrains' Kotlin language server are built on), a change of the IDE's analysis to decide.
- Usage counts take in the tests, the projects and the other platforms' code that can use a file (before 12-22 evening,
  only its own source set, so they were too low). The first count of a file many projects use is slow for it, 7 to 9 s
  after the hints against a target of 1 s: the code that can use the file is resolved for the first time then. For
  CodeEditor.kt, which nearly every part of the editor uses, it is about 21 s. The counts
  kept with an unchanged file show at once meanwhile.
- 12-23 (CODE-26): a start makes ready only the languages it shows and lists no other program's themes. Processor time
  of a start on a JSON file, Linux, medians of 3: the JVM program 4.6 s to 2.5 s; the native one 1.8 s to 1.5 s (its
  "before" a build some hours older). Not measured on Windows or macOS.
- 12-23 (CODE-29): a language's first file shows plain until the language is ready. The native program's start, Linux, 4
  cores, one run each: 0.03 to 0.15 s after its text shows (JSON, Rust, Kotlin, YAML, CSS). A program that knows what its
  person opens names those languages with `CodeThemes.readyAhead`; each costs its making ready at every start.
  dittoCODE names none, as it can't know the next file's language.
- Start to analysed is mostly the JVM compiling the Kotlin compiler as it runs: 28 to 50 s of processor time in a first
  analysis of 7 to 14 s. On 4 cores in the cloud (12-22), a file never opened, the JVM part alone: a small module's
  file 9.6 s to 7.6 s with its module's files read side by side and the class cache trained on a large file (both with
  the cache and the 1 GB starting heap); a large file of a large module about 13.5 s to 12.6 s. The whole native
  program with a plugin installed: 22 s to 16 s with the class cache in use. Gradle waiting for the first analysis takes
  about 5 s more off (measured without the cache: 17 to 20 s to 13 to 15 s). Not yet timed on Windows or macOS.
- Typing before the JVM has compiled the editor's code: p99 46 ms over the first keys, against VS Code's 32 ms. The
  same AOT cache would start it compiled; the frame drawing the whole window is the other part.
- IntelliJ's column, once its agreement is accepted.
