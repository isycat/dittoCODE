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
