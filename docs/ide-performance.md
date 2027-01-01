# IDE performance: the first seconds of a Gradle project

What was measured of the first seconds after a Gradle project's file opens, before and after each change.

## Opening a Kotlin file of a Gradle build (IDE-31)

Goal (12-06): typing, caret, selection, lexer colours, folding, find and file navigation never wait on Gradle
or analysis; the build's model and the Kotlin analysis follow as fast as Gradle and the compiler allow.

Measured by `StartInteractionBenchmark` (ditto-ide-app), on the 4-core cloud container:

```
./gradlew :ditto-ide-app:test --tests ditto.ide.app.StartInteractionBenchmark --rerun -Pditto.ide.bench=true \
  -Pditto.ide.bench.project=<a fresh copy of dittoCODE> \
  -Pditto.ide.bench.file=ditto-ide-analysis/src/jvmMain/kotlin/ditto/ide/code/kotlin/KotlinFolding.kt
```

The project is a fresh copy of dittoCODE (`git archive`), so no model is kept and Gradle is asked. The file is in
`ditto-ide`, 160 files and 56,000 lines of Kotlin. From the frame the file shows in, a key is typed each frame for 40
frames. "Warm daemon": a Gradle daemon was already running; "cold": none was.

| What | Before (4fffc4a) | After (d5ea64f) |
|---|---|---|
| File shown after it is opened | 0.6 s | 0.6 s |
| Keys typed from that frame | every key shows, the first after 165 to 270 ms, then 10 to 40 ms | same |
| Folds | 1.0 to 1.1 s after the file shows | same |
| Gradle model, warm daemon | 4.4 to 5.7 s | 3.7 to 5.3 s |
| Gradle model, cold daemon | 23 to 26 s | 22 to 24 s (`./gradlew help` alone, cold: 21.4 s) |
| Analysis with the build's model, warm daemon | 21.7 s | 13.6 to 15.6 s |
| Analysis with the build's model, cold daemon | 31 to 33 s | 28 to 31 s |
| Analysis after an edit, warm (6d05301 keeps the trees of unchanged files) | 2.2 to 2.5 s | 1.4 to 1.6 s |

What changed:

- An analysis whose text changed, or whose build's model arrived, ran to its end on the one analysis thread while the
  next one waited. Now it stops at the next file or phase.
- The Kotlin DSL scripts' model is read in the same Gradle run as the IDE's own model. It used to take a second run.

## What remains

- The benchmark's first frame takes 600 ms because it draws the directory's file tree and the file together. A Kotlin file
  opened alone in a window that has already drawn takes 230 ms for its first frame. A third of that is loading classes,
  and the rest is code the JVM has not compiled yet, spread through Compose with no single cause. A second file takes
  70 to 100 ms. The packaged program's class archive and AOT cache cover this (start work, IDE-20, IDE-23).
- Folds waited 0.7 s for the parser's compiler environment (`KotlinParsing`) and 0.4 s for its first, cold parse. A
  Gradle directory now makes that environment once the first window has drawn (IDE-84). The file opened 4 s after the
  directory (`-Pditto.ide.bench.delay=4000`), folds come 180 to 255 ms after it shows, from 510 to 1060 ms; what is left
  is the first parse. A file opened with the window is parsed at once, as before: its folds come before the first frame.
- Analysis of one file resolves every other file of its module. For the 160-file module:

  | Phase | First analysis | Warm |
  |---|---|---|
  | Building every file's tree | 2.4 s | 0.6 to 1.2 s |
  | Implicit types of every file | 4.8 s | 1.0 to 2.3 s |
  | All other phases | 2 to 3 s | 0.3 to 0.5 s |
  | Whole analysis | 8.3 to 10 s | 2.0 to 2.4 s |

  Reaching what "as fast as the compiler allows" means here needs analysis that resolves only what the file uses and
  keeps what has not changed. That is the Kotlin Analysis API (backlog IDE-11).
- A cold Gradle daemon on a fresh copy spends about 21 s in Gradle itself: starting the daemon and compiling
  `buildSrc`. A build that was read once is kept beside it (`build/ditto/ide-gradle.model`) and opens with no Gradle
  run at all.

## Giant data files (IDE-40)

12-06: "confirm support and good performance for giant yaml/json/toml/md". Measured on the 4-core cloud
machine, on four seeded generated files of 100 MB each: JSON (4.0 million lines), YAML (4.9 million), TOML (6.9 million) and Markdown (3.3 million). dittoCODE runs
as it ships, with a 2 GB heap; keys go in through XTEST and are timed from the key to the first changed pixels of the
editor, read from the Xvfb screen as it draws. VS Code 1.150.0 turns colouring, folding and the minimap off for any file over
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

### The native program (12-22)

The same four 100 MB files in the Linux native release program (dittoCODE dev 6262bbc), on the same kind of 4-core cloud
machine, drawn in software. Key to the first changed pixels, medians. "Before" is dev 4df4749, measured while a build ran
beside it, so its times are rough. Windows and macOS are not measured.

| What | JSON | YAML | TOML | Markdown Live |
|---|---|---|---|---|
| Typing near the start, before | 22 ms | 20 ms | 30 ms | 95 ms |
| Typing near the start, now (p99) | 13 (20) ms | 11 (23) ms | 15 (38) ms | 25 (66) ms |
| The same file cut to 200 lines | 11 ms | 9 ms | 12 ms | 17 ms |
| Page Down, before / now | 27 / 19 ms | not timed / 14 ms | not timed / 15 ms | 246 / 31 ms |
| Ctrl+End, now | 23 ms | 19 ms (was 9 s) | 50 ms | 19 ms |
| Typing just after Ctrl+End, now (p99) | 34 (391) ms | 31 (45) ms | 31 (42) ms | 33 (47) ms |
| Memory 20 s after the last key | 2,183 MB | 1,595 MB | 1,494 MB | 885 MB |

Causes found and fixed:

- A place was found from an offset by walking up to 1,024 lines, several times for each block on each key: 68% of Markdown
  Live's typing. Each block now keeps its lines' starts. Live's scrollbar then took 39%: it counted every block's lines anew.
- The native program gave the problem checks no memory limit, so YAML's took 11 GB. It counts 2 GB now, as the JVM is given.
- Pressing Ctrl over YAML read the whole file for an alias under the pointer, 3 s after each edit, on the interface's thread.
  The line now tells first. On an alias itself the whole file is still read.
- TOML's folds kept the whole syntax tree, 4 GB for 15 s after each edit; they are now found as the text is read.
- While colours catch up, each line drawn read up to eight more, and YAML's end patterns were compiled again for each
  indentation.

What remains there: after a jump to the end, colours are read on the interface's thread a slice a frame, and YAML had not
caught up after 8 minutes; typing takes about 30 ms until it has. JSON's problem check, run after each edit, makes single keys
take up to 0.4 s near the end. Memory after an edit is above the target.

A Markdown paragraph of 17,000 characters on one line, full of links and code (12-23, Linux, native, median of 30 keys): 31 ms
a key in the Live view (338 before) and 54 ms in the split view (1,606 before); as a table cell 30 and 67 ms. Each key laid
the paragraph out again to its end from every place a browser would not break a line. `LaidLines` lays out a few lines at a
time and takes over the lines a key did not change, but for those at a word longer than a line, which break by where a
layout starts: they are laid out from the last start that has no say in it.

In the split view the source beside it held the window as long again: its TextMate grammar read the whole changed line where it
was drawn. A changed line past 10,000 characters is now read on the long lines' thread, its colours from before moving along
with the text until it is, and the preview finds its inline objects' names once rather than once for each. Median of 40 keys, six
runs over two such files (12-24, Linux, native): 65 to 84 ms (92 to 137 ms before).

What remains, to reach the targets missed: typing against VS Code's 8 ms (the whole window is drawn each frame: IDE-77);
YAML's first, cold fold pass (4.1 s beside the start's own work) and memory (YAML keeps 530 MB live against JSON's 360); problem checks past 11 MB of YAML and 18 MB of TOML (their trees take 40 and 25 bytes a
character; a check that streams would take them to every size); Markdown Live view's
Page Down (46 ms on a small file too); sizes past 100 MB.
