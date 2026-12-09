# IDE performance: the first seconds of a Gradle project

What was measured of the first seconds after a Gradle project's file opens, before and after each change.

## Opening a Kotlin file of a Gradle build (IDE-31)

Goal (Isabella, 12-06): typing, caret, selection, lexer colours, folding, find and file navigation never wait on Gradle
or analysis; the build's model and the Kotlin analysis follow as fast as Gradle and the compiler allow.

Measured by `StartInteractionBenchmark` (ditto-ide-app), on the 4-core cloud container:

```
./gradlew :ditto-ide-app:test --tests ditto.ide.app.StartInteractionBenchmark --rerun -Pditto.ide.bench=true \
  -Pditto.ide.bench.project=<a fresh copy of dittoCODE> \
  -Pditto.ide.bench.file=ditto-ide/src/main/kotlin/ditto/ide/code/kotlin/KotlinFolding.kt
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

Isabella, 12-06: "confirm support and good performance for giant yaml/json/toml/md". Measured on the 4-core cloud
machine, on four generated files of 100 MB each (`/mnt/project-files/ide/ide-40/gen.py`, seeded, so every run reads the
same bytes): JSON (4.0 million lines), YAML (4.9 million), TOML (6.9 million) and Markdown (3.3 million). dittoCODE runs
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

Results, 12-09 (dittoCODE dev 849ae1a):

| What | Before (12-09) | Now | VS Code 1.150 | Target |
|---|---|---|---|---|
| Open JSON / YAML / TOML / Markdown, to the last frame | 3.0 / 3.1 / 3.2 s / never | 3.9 / 3.3 / 3.3 / 3.5 s | 4.5 / 3.2 / 2.8 / 3.0 s, plain | JSON met; YAML level; TOML, Markdown missed |
| Typing median / p99, JSON | 171 / 459 ms | 14.4 / 34 ms (200 lines: 16.0 / 21 ms) | 7.5 / 12.4 ms | no cost from size: met; VS Code: missed |
| Typing median / p99, YAML / TOML / Markdown Live | not timed (the same whole-text join as JSON); Markdown never opened | 16.3 / 31, 13.8 / 30, 23.5 / 56 ms | 7.5 to 8.9 ms | VS Code: missed |
| Page Down, JSON / YAML / TOML / Markdown | | 15 / 39 / 12 / 31 ms | | one frame past small: JSON, TOML met |
| Ctrl+End, JSON / YAML / TOML / Markdown | | 24 / 93 / 23 / 17 ms | | |
| Fold regions, JSON / YAML / Markdown source view | 0.95 s / never (heap full) / never (heap full) | 0.6 / 8.1 / about 7 s, off the interface's thread; taking them in 0 ms (was 48) | none (off past 20 MB) | 2 s: JSON met, YAML, Markdown missed |
| Whole-file undo | 75 ms | 8 ms with the editor (0.2 ms the buffer) | | met |
| Full collections while typing | 6 a minute (JSON), YAML out of memory | 0, each kind | | met |
| Memory settled (PSS), JSON / YAML / TOML / Markdown | 1,947 / 2,465 / 1,856 / 2,516 MB | 1,404 / 2,404 / 1,734 / 1,177 MB | 992 / 1,091 / 1,098 / 1,093 MB | missed |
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

What remains, to reach the targets missed: memory (each line is its own `String`, about 80 bytes over its text, and the
highlighter keeps seven tables with an entry per line, about 220 MB at 8 million lines, mostly empty); YAML's and
Markdown's fold passes (8 s and 7 s, against 2 s); typing against VS Code's plain text; sizes past 100 MB (at 128 MB
YAML's fold pass and the per-line tables leave too little of the 2 GB heap: 4 full collections); fold and unfold at the
file's end were not timed by key.
