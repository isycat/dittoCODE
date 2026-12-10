# dittoCODE backlog

Every open dittoCODE task, one row each, in the YAML block below. The rows came from moonshine's backlog on 12-09,
where the IDE was built before it moved here; their ids keep moonshine's numbering (IDE-<n>), and a new row takes the
next number after the highest here or there. Paths in `files` name the modules as they were in moonshine
(`moonshine-ide` is `ditto-ide` here).

Fields: `id`, `title`, `area`, `status` (open, queued, in-progress, blocked, done), `owner`, `priority` (P0 her open
bugs, P1 her requests, P2 the rest, P3 later), `difficulty` (1-5), `model` (sonnet or opus), `risk`, `deps`, `files`,
`spec`, `accept` (a measurable check), `progress`, `landed` (commit on dev). A row's state is kept current as it
starts, blocks and lands.

## Tasks

```yaml

- id: IDE-NATIVE-START
  title: dittoCODE runs as a native program; its usable window in under 0.5 s on her PC
  area: ide
  status: in-progress
  owner: JwGJ (dittoCODE side); host side IDE-74, IDE-71 and launcher: Jfx2
  priority: P0
  difficulty: 5
  model: opus
  risk: Large port; every language and view must keep its looks pixel-identical and its behaviour; the Kotlin and Gradle parts move behind a process boundary.
  deps: IDE-74 (host, Jfx2) for the JVM worker and its service protocol; com.isycat.compose native releases
  files: ditto-ide, ditto-ide-module, ditto-ide-app, ditto-ide-services
  spec: 'Isabella 12-10: "we need to beat 0.5s", "and actually deliver that in the exe", "we shouldn''t be scared of native. If native solves the launch then wtf are we doing". Measured 12-10: JVM to main 0.3-0.6 s, window 1.4-1.8 s on a real directory (README +0.2-0.35 s), her real start Starting 1511 + Opening 667 ms (new exe each install: AV scan + 0.8 s unpack). dittoCODE becomes a Kotlin/Native program on the host native frame (runEditor); its views are common code built native; only Kotlin analysis and the Gradle model stay on the JVM, in a worker process the program starts beside its first frame (IDE-74), their results crossing as data. Steps: (1) ditto-ide split into common text, languages, Markdown, files and views, JVM-only parts (Kotlin Analysis API, Gradle Tooling, JVM regex TextMate) behind interfaces; (2) native file, clipboard and key access through the host seams; (3) ditto-ide-app native main on runEditor, packaged as ditto-ide.exe by the single-file launcher; (4) Kotlin analysis and Gradle reads served from the worker; (5) start report and the PC check.'
  accept: Her installed ditto-ide.exe, started warm on her PC with a real project (moonshine-engine or roshandatingsim), shows a usable window (files, README or file drawn, typing works) under 500 ms from launch, measured by the launcher's start report and the card's timings, 5 starts; every view pixel-identical to the JVM build's; Kotlin colours and problems arrive from the worker.
  progress: '12-10: split agreed with Jfx2 (host: worker process bridge, native frame releases, Windows GUI and DPI, dialogs, launcher starting a native program). Installs start each new exe once after install, so AV scan and unpack leave her click.'
- id: IDE-NATIVE-START-a
  title: ditto-ide speaks the host's FilePath and KeyChord instead of java.nio.file and AWT key events
  area: ide
  status: blocked
  blocked: 'Split 12-10 (coordinator): IDE-NATIVE-START-a1 (keys, path handling) and -a2 (I/O, host files API first).'
  priority: P0
  difficulty: 2
  model: sonnet
  risk: Mechanical; FilePath == Path compiles and is always false with no warning, so grep every comparison after the port.
  deps: none (host types exist since 0.4.0: toolkit.files.FilePath and its file operations, toolkit.appshell.keys.KeyChord)
  files: 'ditto-ide/src/main/kotlin/ (30 files with java.nio.file / java.io.File / kotlin.io.path: ditto/ide/CodeDocuments.kt ditto/ide/FindUsages.kt ditto/ide/IdeSettings.kt ditto/ide/KotlinRename.kt ditto/ide/LanguagePicker.kt ditto/ide/ModuleChange.kt ditto/ide/Navigation.kt ditto/ide/ProjectFindPopup.kt ditto/ide/SlangIndex.kt ditto/ide/code/CodeFormat.kt ditto/ide/code/CodeThemes.kt ditto/ide/code/FileLanguages.kt ditto/ide/code/JetBrainsSchemes.kt ditto/ide/code/ProjectFind.kt ditto/ide/code/VsCodeThemes.kt ditto/ide/code/languages/JsonFormat.kt ditto/ide/code/languages/SlangFormat.kt ditto/ide/code/rust/RustAnalyzer.kt ditto/ide/code/rust/RustFormat.kt ditto/ide/code/slang/Slangd.kt ditto/ide/markdown/Markdown.kt ditto/ide/markdown/MarkdownFormat.kt ditto/ide/markdown/MarkdownLive.kt ditto/ide/markdown/MarkdownView.kt ditto/ide/schema/SchemaSource.kt ditto/ide/textmate/Grammars.kt ditto/ide/textmate/VsCodeTheme.kt ditto/ide/toml/TomlFormat.kt ditto/ide/toml/TomlSchema.kt ditto/ide/yaml/format/YamlFormat.kt); AWT key events (31 uses) in ditto/ide/DocumentCommands.kt and ditto/ide/code/CodeKeyCommands.kt; their tests'
  spec: 'Step toward IDE-NATIVE-START (native dittoCODE). In ditto-ide main code outside ditto/ide/code/kotlin and ditto/ide/gradle (those stay JVM, in the worker): replace java.nio.file.Path, Files, java.io.File and kotlin.io.path with toolkit.files.FilePath and the toolkit.files operations; replace java.awt.event.KeyEvent / InputEvent uses with KeyChord. At the JVM-only boundaries (code/kotlin, gradle, ditto-ide-app Main) convert with path.filePath / filePath.path. No behaviour change, no new APIs in dittoCODE; a missing FilePath operation goes to the host dev (ask the coordinator), never a local copy.'
  accept: ':ditto-ide:test and ./gradlew build pass, CI green on 3 OSes; grep shows no java.nio.file, java.io.File, kotlin.io.path or java.awt.event import in the listed files; no FilePath compared with a Path.'
- id: IDE-NATIVE-START-a1
  title: ditto-ide's keys as KeyChord and KeyCodes
  area: ide
  status: done
  owner: B1mq
  priority: P0
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'Part of IDE-NATIVE-START-a. CodeChord and java.awt.event.KeyEvent codes in ditto-ide main become the host''s KeyChord
    and KeyCodes (Key.code for a Compose key). Path handling went to -a2: every Path in the listed files flows into a read,
    a write or a host call, so a separate FilePath step would only add conversions at each that -a2 takes out again.'
  accept: ':ditto-ide:test and ./gradlew build pass, CI green; no java.awt.event in ditto-ide main.'
  landed: 9534095
  built: 'Installed dittoCODE 28e06752 (contains 9534095), 12-10; checked there: --smoke --off-screen opened a project, Air.kt analysed and drawn, exit 0.'
- id: IDE-NATIVE-START-a2
  title: ditto-ide's paths as FilePath and its file I/O through toolkit-files, after the host files API grows what it needs
  area: ide
  status: open
  owner: Jfx2
  priority: P0
  difficulty: 4
  model: opus
  deps: IDE-NATIVE-START-a1
  spec: 'Part of IDE-NATIVE-START-a. First the host: toolkit-files common gains what ditto-ide reads files with and lacks
    today: a file''s modified time, copy, real path of a link, a temp file with atomic replace (the safe save), a recursive
    walk; published. Then ditto-ide''s paths become FilePath (no FilePath compared with a Path) and its reads and writes in the listed files go through FileStore, callers made suspend where
    they run off the interface thread. Process starts (RustAnalyzer, RustFormat, Slangd) stay JVM, converting at the boundary.'
  accept: 'IDE-NATIVE-START-a''s accept: no java.nio.file, java.io.File or kotlin.io.path import in the listed files; CI green.'
- id: IDE-NATIVE-START-b
  title: commonmark-java's parser ported to common Kotlin (dittoCODE module ditto-commonmark), for the native Markdown view
  area: ide
  status: in-progress
  owner: B1mq
  priority: P0
  difficulty: 3
  model: sonnet
  risk: Mechanical but large (about 11,400 Java lines); any parse difference changes the Markdown view's GitHub looks, so the spec tests and the IDE's Markdown picture tests are the judge.
  deps: none
  files: 'new module ditto-commonmark (KMP: jvm, linuxX64, mingwX64, macosArm64); ditto-ide markdown/Markdown.kt, MarkdownView.kt, MarkdownLive.kt, toml/TomlSchema.kt switch their imports; gradle/libs.versions.toml drops commonmark*'
  spec: 'Step toward IDE-NATIVE-START: the README live view (MarkdownLive, MarkdownView) parses with commonmark-java 0.32.0, which is JVM only. Port to common Kotlin, same behaviour line for line: org.commonmark core (node, parser, parser.beta, parser.block, parser.delimiter, text, internal, internal.inline, internal.util incl. Html5Entities and its entities file) and the extensions the IDE uses (gfm-tables, gfm-strikethrough, task-list-items, autolink with its org.nibor.autolink 0.12.0 dependency, footnotes). Renderers (html, markdown, text) are not ported: the IDE uses none. Package ditto.commonmark (keep sub-package names). Sources: the 0.32.0 -sources.jars on Maven Central (BSD-2-Clause; autolink MIT): keep their licence headers and add both to the third-party notices. No java.* in commonMain: regex via kotlin.text.Regex where the Java code uses Pattern, BitSet as a LongArray, Character.* via the Kotlin stdlib (code points by hand where needed).'
  accept: 'commonmark''s own spec tests (spec.txt of commonmark-test-util 0.32.0, and the extensions'' tests) pass on jvm and linuxX64; :ditto-ide:test (Markdown picture tests included) passes unchanged with ditto-ide on the port; ./gradlew build and CI green on 3 OSes; no commonmark-java jar left in the IDE.'
  notes: '12-10 B1mq: intellij-markdown 0.7.2 checked first, as asked (same crude HTML comparison for both parsers): commonmark spec.txt 569 of 652 examples pass against commonmark-java''s 637; gfm-spec.txt 574 of 670 against 637 (fails most in links, emphasis, autolinks, lists, raw HTML, tables). Its tree differs from cmark-gfm''s, which the GitHub looks follow, so the port goes line for line.'
- id: IDE-NATIVE-START-c
  title: dittoCODE's native main on the host's native frame, packaged as ditto-ide.exe by the single-file launcher
  area: ide
  status: open
  owner: JwGJ (dittoCODE side); launcher starting a native program: Jfx2
  priority: P0
  difficulty: 4
  model: opus
  deps: IDE-NATIVE-START-a1, IDE-NATIVE-START-a2, IDE-NATIVE-START-b; host native frame releases (Jfx2)
  spec: 'Step (3) of IDE-NATIVE-START: ditto-ide-app gets a Kotlin/Native main on runEditor (host native frame); the single-file launcher packages and starts it as ditto-ide.exe. Views are the common code; anything JVM-only stays behind IDE-NATIVE-START-d.'
  accept: 'Her installed ditto-ide.exe is the native program; it opens a real directory with files, README and typing working; every view pixel-identical to the JVM build.'
- id: IDE-NATIVE-START-d
  title: Kotlin analysis and the Gradle model served to native dittoCODE from the JVM worker
  area: ide
  status: open
  owner: JwGJ (dittoCODE side); worker process bridge IDE-74: Jfx2
  priority: P0
  difficulty: 4
  model: opus
  deps: IDE-74 (host worker process and service protocol), IDE-NATIVE-START-c
  spec: 'Step (4) of IDE-NATIVE-START: ditto/ide/code/kotlin and ditto/ide/gradle run in the worker process the program starts beside its first frame; their results (colours, problems, completions, the Gradle model) cross as data.'
  accept: 'In her installed native ditto-ide.exe, Kotlin colours and problems and the Gradle model arrive from the worker, the same as the JVM build shows them; the first frame does not wait for the worker.'
- id: IDE-83
  title: dittoCODE's own shader editor (no moonshine), with input values and a render preview
  area: ide
  status: blocked
  blocked: Parked by Isabella 12-09 13:34 ("park the separate shader editor stuff for now").
  priority: P2
  difficulty: 5
  model: opus
  risk: Needs a standalone rendering piece; a GPU hang must not take the IDE down.
  files: ditto-ide (Slang language support stays reusable), a new shader editor module
  spec: 'Isabella 12-09: "dittoCODE having a shader editor functionality without touching moonshine directly, depending on some rendering piece at most"; "that includes input values, render preview etc."; "shader development inherently requires preview"; "preview needs to be able to be toggled off and we need to not run into IDE freeze-up situations if we load an impossibly complex shader". So: parameter values edited beside the code; a preview that can be turned off; compile and render off the UI thread, with a time budget, cancellable; a GPU hang or TDR never takes the IDE down. A host program (moonshine) builds its engine-specific shader editor module on these libraries.'
  accept: A design note names the rendering piece and its home, and how each of the freeze rules is tested (an over-budget shader, a cancelled compile, a lost device) before any code.
  landed: 259df6e
- id: IDE-10
  title: Debugging game code in the IDE
  area: ide
  status: open
  priority: P3
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  risk: Large feature.
  files: moonshine-ide, moonshine-runtime
  spec: Breakpoints, stepping, variables and evaluate over JDWP for a game run from the editor, with hot reload.
  accept: Integration test hits a breakpoint and reads a local.
- id: IDE-11
  title: IDE performance targets against VS Code and IntelliJ
  area: ide
  status: in-progress
  owner: Make the IDE faster than IntelliJ
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  risk: Benchmark design.
  files: moonshine-ide, moonshine-checks
  spec: Measured targets (typing latency, completion time, open time) beside VS Code and IntelliJ, held by benchmarks.
  accept: Benchmarks in the daily suite with targets written first.
  progress: 'Targets and measurements in docs/ide-performance.md (scripts/ide-bench.py, IdeBudgetTest daily). Beside VS
    Code 1.148: typing median 13.9 against 21.0 ms warm, file shown 1.85 against 4.5 s, 747 against 921 MB. Start to
    analysed 11.4-11.8 s, now 9.6-10.3 s. Missing: Kotlin analysis, completion and Find Usages 3 to 5 times their 100 ms
    targets; IntelliJ''s column waits on her accepting its user agreement in the cloud.'
- id: IDE-24
  title: All code resolves in the IDE, measured headless (moonshine-ide --check-resolution) to zero errors on this repo, a multi-module KMP project and her roshandatingsim
  area: ide
  status: in-progress
  note: 'Repo 130 files / 3736 errors to 0 errors in 3746 files (12-03, engine and shader language in mavenLocal; 4ba14f08, bc41c32a, a1363473, ccdcbf14, 69794f97 and the guard commit), KMP fixture 0 (7441642d). feature-tour now builds with Gradle against the published engine: moonshine-compose''s Jetpack capability guard is its own module (moonshine-compose-guard), feature-tour has google() and names plants and particles. Native and wasm code too (12-03): each source set is read for its own compilation''s platform (JVM, else the host''s Kotlin/Native target, else wasm) with klib sessions and its languageSettings opt-ins: repo 3904 files, 0 errors, 0 unresolved. Not checked: moonshine-ide''s test fixtures (not compiled by Gradle) and androidNativeMain (no Android native target on this host). New editor projects get google() for androidx. A build among another build''s resources (a test fixture) is data, never read: the whole-repo check exits 0 (3916 files, 0 errors). Next: her roshandatingsim run, queued for her PC.'
  owner: Make the IDE Gradle-aware thread
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
- id: IDE-26
  title: moonshine-ide's unit tests use well under their 240 s processor budget, with the same coverage (GATE-ALL)
  area: tests
  status: in-progress
  note: "12-03: a daily-suite gate stopped :moonshine-ide:test at 240 s. Here dev uses 173.9 s (175.0 s before IDE-24/25); a 1600m, 2g or 3g heap (175.6, 173.9, 177.4 s) and three busy cores beside it (170.1 s) do not raise it, so that run's cause is unknown. The inline and introduce-variable corpora no longer re-analyse a result identical to IntelliJ''s (inline 41.3 s -> 33.3 s alone). Largest left by profile: the caret corpus (KotlinOccurrences), every-prefix folding, the extract-function corpus."
  owner: Make the IDE Gradle-aware thread
  priority: P1
  roadmap: P1 fast gate and runners
  difficulty: 3
  model: opus
- id: IDE-23
  title: The IDE's warm start opens its window with content at once
  area: perf
  status: in-progress
  commit: '59905e6c, fa994fb7, a7f3bb85'
  owner: 'IDE start and splash thread (JwGJ)'
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  risk: 'Medium: JVM flags and the class archive are shared with every packaged app; IDE-20 owns the launcher, unpacking and packaging layout.'
  files: moonshine-ide-app (Main, packageIde java options), moonshine-ide (workspace open, Gradle model read, analysis start), toolkit-ui (host, OpeningCard)
  spec: 'Isabella 12-02: "miles from instant"; second and third starts are no faster. Inside the app: JVM flags, one class/AOT archive beside the exe or in it (never AppData; ~/.moonshine small files only), class loading, Compose/Skia init, Vulkan device and swapchain, first frame, workspace open, Gradle model read async and off the critical path, analysis start off it. No hacks, no fake splash. Launcher and unpacking are IDE-20.'
  notes: '12-02 b396c1af: Java 21''s archive was good only at the path packaging made it at (moved: 1,172 classes from it, 5,329 from jars), so no warm start used it; the IDE is now on the pinned Java 25 with an AOT cache trained at packaging, which holds when moved if file times are kept (17,878 from it). Cloud window drawn 2.06 to 1.52 s. bf0f2815: the opening card is made on its own thread and the start no longer waits for it (every program with the card), 1.43 to 1.23 s. Class loading on the critical path is now from the cache; what is left in the cloud (main to window drawn, ~0.75 s) is cold code and native set-up: window made 140 ms, GL surface 100 ms, first composition 190 ms, first layout 105 ms. fed89185: code fonts'' faces found once a process, the first off the interface thread, 1.35 to 1.24 s. Sampled rest of the first screen (cloud): first layout 18%, X11 surface lock and theme read 14% (Linux only), tab bar icons 11% (5% is Skia''s first colour filter), file tree 6% (listing and .gitignore on the interface thread), code view 6%. Waiting on her PC''s timeline (measure.ps1) to pick the next cut there. 12-02 22:33 on: --timed on Linux read high by a different 0-1 s every boot (Java''s process start rounds the boot time to the second): 254 ms on 12-02, so 1.24 s is not comparable. ProcessAge reads /proc; the editor''s StartTimes too. Cloud, by an outside clock: window drawn 1.38-1.77 s, main 0.29-0.39 s (JVM with its cache made 0.27-0.33 s). An AOT cache without class linking: window 0.5-0.9 s later, rejected. 12-03: moonshine''s native libraries load from one place (toolkit-libraries NativeLibraries): an app''s own directory, named by its launcher; no copy to the temporary directory. Crash reports step 91 to 51 ms (15 alternating runs, outside clock); window drawn unchanged within the cloud''s noise (1303 vs 1347 ms median). 12-03 d10d161f (first composition, traced by composable in the cloud): logo drawn once for every window and title bar, not twice (120-200 ms on the interface thread); a Markdown file given parsed on its own thread as the window opens (60-93 ms). Window drawn, 30 starts each: median 1299 to 1240 ms, fastest 1101 to 975 ms; first picture identical. Left, measured by sampling the interface thread: first layout 140-190 ms, cold text layout spread over many paragraphs, no single cut; GL surface (EGL display and context) about 80 ms at window creation. 12-03 b9b2d54f: on Linux the interface''s OpenGL context (EGL display and context) is made on its own thread while the first window is composed: window drawn median 1159 to 1120 ms, fastest 1000 to 960 ms (30 starts each, own clock); first picture identical. LWJGL is handed libEGL, as its own library search deadlocked against AWT''s loading (PLAT-12). Windows half (WGL context on a hidden popup of its own) on branch claude/project-thread-hp3u8t (8c2668e0), waiting for a run on her PC before it lands. Next: first layout. 12-07: Windows half of the GL context landed 13735e1a (her PC, hidden start: level with the installed IDE, first 2184 vs 2112 ms, warm about 1650 vs 1700). Logo drawn off the interface thread measured as noise (1090 vs 1085 ms), dropped. First layout with a Kotlin file is about 40 ms (the 140-190 ms was Markdown starts, which load about 900 classes the class cache lacks). Window made to drawn sampled: the file tree''s listing was about 12% of the interface thread there, from git''s ignore rules looked up again per entry; read once a directory (GitIgnore.within): same rows, 26-40 to 7-10 ms, window drawn median 1599 to 1549 ms (30 starts each). 12-07 (dev c3929a4c, cloud, 10 starts): JVM to main 320 ms, directory opened 600, window made 970, window drawn 1595 ms median. 17,811 classes come from the AOT cache (preloaded in the first 0.3 s), about 130 from jars before the window. From directory opened to window drawn the interface thread waited for a core as long as it ran (about 350 ms each, /proc schedstat): the Kotlin analysis, TextMate, coroutine workers and the JIT compilers keep the 4 cores busy, and the IDE never raised its interface thread (only the editor did). UiThreadPriority moved into toolkit-ui, raised as runApplication starts and every frame, for every app on the toolkit (Linux by RealtimeKit, Windows above normal, macOS user-interactive): window drawn median 1650 to 1389 ms, fastest 1409 to 1219 (19 starts each, RealtimeKit running). Window icon converted to Skia whole, same bytes: 8-10 ms to under 1 ms (within noise of a start). Serial GC: 150 ms slower, dropped. Background work held until the first picture (coordinator 12-07): the Kotlin analysis'' threads held until an application''s first picture, with the interface thread raised: window drawn mean 1308 vs 1295 ms (38 starts each, sd 97-123), no measurable gain, not landed. TextMate cannot be held: the code theme is published once its grammars are ready, so the first picture would change.'
  splash: '12-09 Isabella: the splash stays on screen after the app opens. Host 128a64d: the launcher passes a claim channel (named pipe / Unix socket) and the IDE says close at its first frame; replaced finding the launcher by its depth in the process chain. LauncherSplashTest with real windows passes on Linux and Windows CI. Ships with host 0.7.1 from dev.'
  accept: 'On her PC, hidden (measure.ps1 via the installs thread): window with the file''s content under 0.5 s warm, below VS Code and IntelliJ. Phase timeline before and after in docs/ide-performance.md; each cut landed with everyBuildTests; editor start (PERF-14) no worse.'
- id: IDE-30
  title: 'Gradle projects resolve correctly in the IDE (her projects), no false errors'
  area: ide
  status: in-progress
  owner: 'IDE-30 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQDvkXTdGsmAx7zEMAxQ1i46)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: 'Isabella 12-06 18:25: "Fix the gradle-related code resolution issues: it''s still bad." Follows IDE-24 (repo 0 errors); her roshandatingsim not yet checked.'
  accept: 'moonshine-ide --check-resolution gives 0 errors on this repo, the KMP fixture and a fixture shaped as her project (plugin with extension, mavenLocal snapshots, failing configuration).'
  note: 'Landed 12-09: 29f242a (a build Gradle fails to configure keeps its scripts'' classpaths), f03a20a (no wrapper: the gradle on the PATH), f1dff06 (buildSrc is a build of its own), d96fb85 (a wrapperless build inside a directory with a wrapper runs that wrapper''s Gradle), a8102b9 + 4987cef (an included build''s code read from its sources, its multiplatform sets kept). Checks: this repository 324 files 0 errors; the KMP fixture test; a fixture shaped as roshandatingsim 0; her roshandatingsim on her PC 93 files 0; moonshine repository 3564 files, 18 errors, all in moonshine-shader-dsl/sample, which Gradle cannot configure either (its shader plugin not in mavenLocal). marble-run''s errors on her PC were Gradle''s own (stale mavenLocal engine, old scene API; moonshine ca5c7739 publishes the engine on every install). Left: her PC''s Gradle compile of marble-run to confirm, after the engine refresh.'
- id: IDE-86
  title: 'A directory opens without its README holding the first frames'
  area: perf
  status: done
  commit: 9f36be8
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'Coordinator 12-09: take the file tree off the first frame (thought to be 370 ms). Measured (test JVM, window already drawn): the tree reads its rows in 0-3 ms (dittoCODE, moonshine roots) and draws only visible rows (LazyColumn), open directories alone read. The cost is the README opened with the directory in Markdown Live: second frame 360-540 ms cold, 70-250 ms warm (3.4 KB README), 250-400 ms for a 15 KB README with 20 table rows.'
  accept: 'Frames measured before and after; looks byte-identical.'
  note: '9f36be8: font families asked of the system once a run; table cells laid out once, word widths only where the table does not fit. Noise on the 4-core container is larger than the gain per open (15 KB README 318-406 -> 247-339 ms). Closed: remaining cold Compose/Skia work goes to the class archive/AOT; the preview double layout (TextLines) is the start thread JwGJ''s.'
- id: IDE-88
  title: 'KotlinUsageCountsTest is deterministic beside colouring tests'
  area: test
  status: done
  commit: fb7cda7
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 1
  model: opus
  spec: 'Coordinator 12-09: an NPE once in a full build, passes alone. Cause (tested: a waiting colouring made usageCounts give null): a usage count gives way to any editor''s colouring (colouringWaits), so a concurrent test class colouring Kotlin stopped it, and the test''s !! threw. Code vision counts again after that colouring; the test now does the same.'
  accept: 'The test asks again while a count gives way; no sleep; passes beside the concurrent colouring tests.'
- id: IDE-85
  title: 'GradleBuildsTest held-read test is deterministic: no realtime waits'
  area: test
  status: done
  commit: 9313362
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 1
  model: sonnet
  spec: 'Coordinator 12-09: aBuildGradleCannotReadLeavesEveryFileAnalysed was flaky (CI red on afa4483, 6d05301): a 3.5 s sleep, then awaitIdle(1_000). Drive it from events or a controllable clock.'
  accept: 'No sleep or short wall-clock limit in the test; passes repeatedly locally and on CI.'
- id: IDE-31
  title: 'Basic interaction in every file is instant at start; Kotlin and Gradle resolution follow as fast as the compiler allows'
  area: perf
  status: in-progress
  note: 'Part 1 landed d5ea64f: analyses stop where text or build changed, one Gradle run for both models; warm: model 4.4-5.7 -> 3.7-5.3 s, analysis with model 21.7 -> 13.6-15.6 s (docs/ide-performance.md). 6d05301: trees of unchanged files kept across analyses, warm analysis after an edit 2.2-2.5 -> 1.4-1.6 s. First code-view frame (test JVM, warm window): 230 ms cold, a third class loading, the rest cold code spread through Compose, no single cause; the 600 ms seen in the benchmark is the directory's tree and the file in one frame. Remaining: on-demand analysis (Kotlin Analysis API, IDE-11), parser environment for folds made at start (start thread), first code view frame 600 ms (class archive, start work).'
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  spec: 'Isabella 12-06 18:25: "gradle resolution very slow, kotlin resolution in general slow, we need basic interaction loaded INSTANTANEOUSLY and then the rest to load as fast as physics/k2 allows." Typing, caret, selection, lexer colours, folding, find and file navigation never wait on Gradle or analysis; analysis keeps what has not changed (docs/ide-performance.md open items).'
  accept: 'Measured (docs/ide-performance.md): editing works in the first frame with Gradle read and analysis pending; Gradle model read and first analysis times before and after, both lower.'
- id: IDE-32
  title: 'ALL supported languages have basic interactions working'
  area: ide
  status: done (ce3040b, 6c8322f, 8cecb19, 1d23635; Slang errors moved to IDE-90)
  owner: 'IDE start thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJwGJ9nsuSYi6ABx3snABhV), from Jfx2 12-09'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  spec: 'Isabella 12-06 18:25: "ALL supported languages etc. need basic interactions working." Per language: colours, comment toggle, brace matching, folding, indent, find, go to where the language has names.'
  accept: 'A table per language in docs of what works, tested per language; every gap fixed.'
- id: IDE-90
  title: 'Slang errors in the editor, from Slang''s own language server (slangd) bundled'
  area: ide
  status: done (9fac22a; smokeSlangd runs locally on each system, CI left as it is, her choice 12-09)
  owner: 'IDE start thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJwGJ9nsuSYi6ABx3snABhV)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'IDE-32 gap: Slang files show no errors. The reference is slangd, which ships in the Slang release (bin/slangd). Bundle it per system as rust-analyzer is, start it per project, and mark its diagnostics; its completion and definitions may then replace the IDE''s own reading.'
  accept: 'Slang errors marked as slangd gives them, on Windows, Linux and macOS, from the packaged IDE; zero false errors on the project''s shaders.'
- id: IDE-89
  title: 'Analysing a large Gradle project fits the packaged 2 GB heap'
  area: ide
  status: done
  commit: 115695b
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'Coordinator 12-09: ditto-ide --check-resolution on a large engine''s plant app module runs out of the packaged 2 GB heap, before and after d96fb85. Profile the heap, find what holds it, fix it at the cause; never raise -Xmx.'
  accept: 'The same check finishes inside 2 GB; heap measured before and after; a test keeps it.'
  note: 'Measured live heap (after full GC) of the check, 27 files over about 1,000 source files of 50 projects: 4.0 GB peak, OOM at 2 GB. Causes, each tested alone: (1) idle analyses (4 kept) kept the trees they last parsed, as releaseModules freed only the modules (4.0 -> 3.0 GB); (2) each used project got a library session over its own classpath, 18 per analysis reading the same jars again (3.0 -> 1.25 GB). Now the projects share the analysis'' one session; the analysed set keeps its exact classpath. Passes at 2 GB, 0 errors, each set 10-35% faster. KotlinModuleLibrariesTest keeps the session count. Left: the used projects are still parsed as PSI (about 400 MB here); light trees would cut it.'
- id: IDE-35
  title: 'TOML support'
  area: ide
  status: done (d36e6d7, d2286d5, ff97ee9, 94f52be, c8fd8d6, 3bce4ff, 86f266e, a54e3f6)
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: 'Isabella 12-06 18:25: "Support TOML". Lexer, colours, folding, structure, basic interactions; gradle/libs.versions.toml as the first use.'
  accept: 'Lexer conformance tests against the TOML 1.0 spec examples; libs.versions.toml coloured and folded.'
  notes: 'Bar: docs/toml.md (IntelliJ and Taplo, TOML 1.1). Part 1 d36e6d7 (parser and table rules passing all of toml-test 1.1.0, colours, folding, errors); part 2 d2286d5: Gradle version catalogs (rules checked against Gradle 9.4, go to, usages, completion); part 3 ff97ee9: formatting by Taplo''s own formatter, equal to taplo fmt. Part 4 94f52be: JSON Schema engine (ditto.ide.schema: draft-04 to 2020-12, every required test of the JSON Schema Test Suite); part 5: TOML schemas as Taplo finds them (#:schema, $schema, SchemaStore), marks, completion, hover. part 6 86f266e: schemas named by taplo.toml; part 7 a54e3f6: libs. accessors go to their catalog entries.'
- id: IDE-36
  title: 'CSV and TSV open in a table view with search tools, togglable to the source'
  area: ide
  status: done
  owner: 'CSV tables thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3CEswU4WREudktu8pJX7z2)'
  landed: 'cd773c3, 465bcdc'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: 'Isabella 12-06 18:25: "Support csv/tsv with a proper table view (togglable to edit source view) with search tools etc. a la dataspell".'
  accept: 'Table view with column headers, sort, filter, find, cell editing that writes the source, toggle to source keeping the caret; a 100 MB file opens and scrolls without a stall (measured).'
  notes: '100 MB (cloud): opens 368 ms read + 189 ms lines/index, first frame 56 ms, scroll p50 12 ms, sort 0.4-0.5 s and find 0.8 s off the UI thread, cell edit p50 12 ms (docs/table-view.md). Follow-up 465bcdc: sort by several columns, add/delete columns, replace in cells, input methods, source column colours.'
- id: IDE-37
  title: 'Real Rust support: analysis, go to, completion, problems, not only colours'
  area: ide
  status: done
  owner: 'CSV tables thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3CEswU4WREudktu8pJX7z2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: 'Isabella 12-06 18:25: "Support Rust PROPERLY, not just basic syntax highlighting". Through rust-analyzer as the person''s toolchain runs it (no settings), as IntelliJ''s RustRover does.'
  accept: 'Test on a Cargo fixture: go to definition, completion, problems and hover from rust-analyzer; nothing needed but cargo on PATH.'
  done: 'dittoCODE 894f849 (problems, hover, go to definition, completion with use lines), a4678f7 (toolchain''s rust-analyzer else the shipped one), 3ea1676 (ships rust-analyzer 2026-12-07); docs/rust-support.md'
- id: IDE-38
  title: 'The file tree shows Gradle source and test source directories (not green)'
  area: ide
  status: done (4d41a52)
  owner: 'IDE start and splash thread (JwGJ)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  spec: 'Isabella 12-06 18:25: "no indication in file tree of dirs marked as gradle source set or test source set (e.g. intellij makes their icons green; i don''t like green here)".'
  accept: 'Source and test source directories have their own directory icons (not green) from the Gradle model; test checks the rows.'
- id: IDE-39
  title: 'A new user is asked for a keybinding preset (moonshine, IDEA, VS Code); moonshine''s defaults follow her Windows-style IntelliJ bindings'
  area: ide
  status: done
  owner: 'CSV tables thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3CEswU4WREudktu8pJX7z2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  spec: 'Isabella 12-06 18:25: "Default bindings experience: missing config in user dir, aka new user, should prompt for a preset to start with (moonshine, IDEA, vscode). moonshine defaults need to look more like MY (ella/isycat''s) intellij bindings rather than stock intellij, e.g. search etc. with more windowsy binds, not complex obscure alt+f7 shit". Keymap in the shared PersonKeymap (ED-15).'
  accept: 'With no keymap file the first start asks for a preset; moonshine preset''s find, find usages, search everywhere and navigation on Windows-style keys; test per preset.'
  notes: '12-09 dittoCODE part done: f347fb5 (IntelliJ IDEA and VS Code presets per system, made from their own keymap files and checked by KeyPresetsTest; first start asks which keys; docs/keymap-presets.md), on host 0.8.0 (02ccda2, 1c58a81, f743196, 26a47db). Left: the third preset, her Windows-style IntelliJ keys, is the other program''s own standard scheme and is made in its own repository (this one names no product). 12-10 done there (bee575c97 on host 0.9.1 and ditto-ide 0.3.0), with its windows running two-key chords and double taps as the host does.'
  commit: f347fb5
- id: IDE-40
  title: 'Giant YAML, JSON, TOML and Markdown files open and edit fast (measured)'
  area: perf
  status: in-progress
  owner: 'Giant data files thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQKibaBMNtYuSqeAxbsZWg5e)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'Isabella 12-06 18:25: "confirm support and good performance for giant yaml/json/toml/md".'
  accept: 'Open, scroll, type and fold timed on 100 MB generated files of each kind, beside VS Code (docs/ide-performance.md); no frame over budget.'
  notes: '12-09 (dittoCODE 22d1aea, ca907ad, a0cc242, e3e0658, e687679, e400dda, 849ae1a): all four kinds open, colour, fold and edit at 100 MB. 12-09 evening (fb9f115, 21599d4, 0523744, 38ca4e6, 42e3eae, bd4c1bd, 63a09ee): memory 960 / 1,261 / 1,042 / 869 MB (VS Code 992 / 1,091 / 1,098 / 1,093: JSON, TOML, Markdown below); typing JSON 11.8 ms, YAML 13.3, TOML 15.4, Markdown Live 19.2; Page Down 20 to 30 ms; folds JSON 0.6 s, Markdown 2.1, YAML 5.3; YAML key stalls gone (problem check fixed). Missed, in docs/ide-performance.md: open 0.6 to 0.8 s over VS Code (YAML, TOML, Markdown), typing against VS Code''s 8 ms, YAML fold pass and memory, problem checks past 11 MB YAML / 18 MB TOML, files past 100 MB. TOML typing froze from IDE-35 completion until 36b5687. 12-10: open met (10c726b: opened file''s language coloured first; JSON 2.6 s, YAML 2.8, TOML 2.5, Markdown 3.0 against VS Code''s plain 4.5 / 3.2 / 2.8 / 3.0); YAML folds in parts side by side (274e397): 5.3 -> about 2 s warm, 2.5 s in the program after an edit, 4.1 s first cold pass. Left: typing vs VS Code (IDE-77), YAML memory, checks past 11 / 18 MB, past 100 MB.'
- id: IDE-93
  title: dittoCODE froze for good with the main menu open (PC at full load)
  area: ide
  status: done
  owner: 'Freeze thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQUrDMecY7p9UEbxyy6za1mP)'
  priority: P0
  difficulty: 3
  model: opus
  spec: 'Isabella 12-09 23:30: dittoCODE frozen with Open recent open. Dumps of the frozen process: no thread busy, no frame asked of the refresh clock.'
  accept: A tick asked for while the refresh thread is held up after rests still comes (host RefreshWaiterTest, which fails on 0.8.0); a stall over 2 s writes a report to ~/.dittocode/crashes (FrameWatchTest).
  notes: 'Cause: the host refresh clock kept asks in a queue of two; at 100% CPU rests filled it, the next tick was refused after the scheduler armed, and no frame ran again. Fixed in host 2de72b8 (dev), released as 0.8.1 (0.8.0 + the fix).'
- id: IDE-92
  title: 'Markdown Live view: Page Down and every key within one frame'
  area: perf
  status: blocked
  blocked: 'On IDE-92b (Jfx2): the lazy-list prefetch it builds is the fix for Page Down''s scroll part; the redraw part is IDE-77''s. Re-time with MarkdownBenchmark (3f17216) once both land.'
  owner: ''
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'Coordinator 12-09 22:06 (from IDE-40): Live view Page Down takes 46 ms median on an 84 KB file (56 ms at 100 MB), so the cost is the view, not the size. Every per-key action fits one frame.'
  accept: 'Page Down, Ctrl+End and typing in Live view within one 60 Hz frame (16.7 ms) key to pixels, on the 84 KB editor document and the 100 MB file, timed as docs/ide-performance.md times keys.'
  notes: '12-09 measured (cloud, 84 KB editor document): Page Down 37 to 46 ms median. Inside the key, the list''s scroll lays out the newly shown paragraphs at once (18.8 ms average, up to 55; TextLines lays each paragraph out wrapped, then each line on its own); the frame after it adds 15 to 20 ms, the whole-window redraw IDE-77 cuts. The host runs no list prefetching (Compose''s prefetch scheduler is a no-op in SceneWindow''s PlatformContext): a trial scheduler with a one-page cache window cut the scroll to 14.9 ms. Needed: a prefetch scheduler in the host''s frame (idle time after a frame, common code), then fewer layouts per paragraph.'
- id: IDE-92b
  title: 'Lazy lists prefetch their next rows in the idle time after a frame (host)'
  area: perf
  status: in-progress
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'Coordinator 12-09 22:55 (from IDE-92): SceneWindow''s PlatformContext leaves Compose''s prefetch scheduler a no-op, so every lazy list composes and measures new rows only in the frame that shows them (18.8 ms of Markdown Page Down''s 37 to 46 ms). Build it in the common FrameScheduler: prefetch requests run in the idle time after a frame, each platform''s PlatformContext a thin adapter.'
  accept: 'Prefetch runs on JVM, native and browser hosts from common code; Markdown Live view Page Down''s scroll part at or below the trial''s 14.9 ms (cloud, 84 KB editor document, timed as docs/ide-performance.md times keys); no frame at rest does prefetch work.'
  notes: 'Trial by IDE-92''s thread (idle slots between frames, a one-page cache window): scroll part 18.8 to 14.9 ms. Notes on the IDE-92 row (dittoCODE f53aea9).'
  progress: '12-10: host b482544 FrameScheduler.idle (common; after a frame until the next is due, a refresh''s worth a refresh at rest, nothing when nothing waits; frames.md rule 7) + JVM IdlePrefetch as SceneWindow''s prefetchScheduler. dittoCODE 8a28cf6e: live view one-page cache window; MarkdownPagingBenchmark Page Down/Up key to frame p50 15.4-17.5 -> 10.8-11.0 ms. Left: host release with b482544 + dittoCODE bump; native windows (compose-native ComposeNativeWindow, needs a com.isycat.compose revision); browser: Compose''s ComposeViewport takes no prefetch scheduler.'
- id: IDE-43
  title: 'The IDE (module and standalone) moves to isycat/dittoCODE, rebranded dittoCODE / ditto-ide: splash in two lines, small ditto then large coloured CODE'
  area: ide
  status: in-progress
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: sonnet
  spec: 'Isabella 12-07 14:09: "I have also created https://github.com/isycat/dittoCODE for the IDE: to contain the standalone and module itself. We need to rebrand the IDE for this as well. ditto-ide, dittoCODE branding/naming, 2 line stylized on splash screen etc. small text "ditto" large text colored "CODE" next line." Move list: docs/ide-separation.md. After IDE-42.'
  notes: '12-07: the program is dittoCODE (ditto-ide, two-line card, a C mark until Isabella gives a logo). Next: modules/packages to ditto-ide/ditto.ide, then the move into isycat/dittoCODE after IDE-42. 12-07 night plan: the libraries publish to https://repo.isycat.com/ through GitHub Actions (group com.isycat; artifacts editor-module-host and editor-module-frame, renamed in 5d62712c), with a README onboarding guide; dittoCODE takes them first, then moonshine takes the artifacts in place of its copies.'
  accept: 'dittoCODE builds and ships the standalone; moonshine takes the IDE module as an artifact; the editor''s code editing and the IDE checked in a running app; splash picture.'
- id: IDE-44
  title: 'Keybindings, the Ctrl+Space context action, quick lists, quick actions and the settings panel as submodules of the editor module host'
  area: ide
  status: open
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P3
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: 'Isabella 12-07 14:09: "In future we should move stuff like keybindings, the contextualizable ctrl+space action thing, quick lists, quick actions, etc. into submodules of this thing." Later, not now. 12-07 14:14: "in future stuff to move to generic host includes the settings panel too".'
  accept: 'Each is a submodule an app takes or leaves; apps that take them behave as today.'
- id: IDE-57
  title: 'Markdown spacing at least as good as GitHubs'
  area: ide
  status: done
  owner: 'IDE-57 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  commit: 8124496
  note: 'Preview and live view follow github-markdown-css 5.9.0 (16 px / 1.5); sample.md, project-tenets.md, 3d-mice.md within 1 px of GitHub on every block edge (pictures /mnt/project-files/ide/ide-57/). Follow-up ab5c7ce (rendered test ffcf421, wraps.md beside GitHub at 520 px): breaks as Chromium (no break after / or inside code padding), task first line, footnote back-links. Colours (muted quote/footnote text, striped rows) stay the theme''s.'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: 'Isabella 12-07 20:55: "Markdown: Our spacing doesnt match other renderers. I think we should use github as a good minimum. It doesnt have great feature coverage but it does look good".'
  accept: 'Measured beside GitHubs rendering of the same files (github-markdown-css): paragraph, list, heading and block gaps, list indents and line height match at the same font size; pictures side by side.'
- id: IDE-76
  title: 'Asset shaders resolve in the standalone IDE'
  area: ide
  status: open
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P2
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  spec: 'Coordinator 12-08 18:39: examples/feature-tour/assets/hud/Sheen.msl shows 11 errors in the standalone IDE (only the editor supplies asset shaders'' engine module). Load the engine shader module from the opened project''s build.'
  accept: 'Sheen.msl shows no errors in moonshine''s ditto-ide opened on the feature tour.'
- id: IDE-77
  title: 'An animated picture costs no more than in a browser'
  area: ide
  status: blocked
  blocked: 'Exact damage needs skiko''s RenderNode to expose the bounds its recording measured (host docs/partial-redraw.md, 218e062). Upstream draft /mnt/project-files/ide/ide-77-skiko-proposal.md waits for her OK (coordinator 12-10).'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P2
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: 'Coordinator 12-09 00:52: one 260x260 GIF (project-tenets.md) costs 7-8% of a core. Measure the same GIF in a browser and VS Code''s Markdown preview, set the target at or below the best, hit it (e.g. redraw only the picture''s area). 12-09 baseline, same CI runners, 10 s at rest: Chromium 1.2% (Linux) / 1.6% (Windows) of a core; dittoCODE 4% / 5% (scratch branch cpu-browser). VS Code unreachable from the cloud (its preview is a Chromium webview). Profile: the time is the whole window replayed for each picture frame (RenderNode drawInto).'
  accept: 'The tenets GIF at rest costs at or below Chromium''s CPU on the same runner, Linux and Windows, measured on the real window.'
- id: IDE-65
  title: 'The IDE core module is multiplatform and native'
  area: ide
  status: open
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  spec: 'Isabella 12-08 01:37: ''We need the IDE core, the editor module, to be multiplatform and native BTW. Moonshine and the host etc need to support this. The host and frame need to also be multiplatform. We need editor modules to be native or JVM and/or multiplatform and moonshine and other apps using the host setup need to support that as well. Some of apps (e.g. Dittocad) are multiplatform including webassembly. Moonshine should also consume the editor module via gradle repo.isycat.com. The standalone is obviously a standalone app and that part must not be published to maven''. ditto-ide-module (the code editor: editing, colouring, folds, files, search) in commonMain for JVM, native and wasm. Kotlin analysis uses the Kotlin compiler, which runs only on the JVM: it stays a JVM service the editor talks to through an interface (in-process on JVM, a JVM helper process for native; none on wasm).'
  accept: 'Code editor module builds and its tests pass on JVM, native and wasm; native dittoCODE opens and colours a Kotlin file with resolution through the JVM service.'
- id: IDE-78
  title: 'Ctrl held over a Markdown link shows it as a link, with the hand'
  area: ide
  status: done
  owner: 'Markdown Ctrl+hover thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3G9hu4TKd1fAPkvbjbN36g)'
  priority: P0
  difficulty: 2
  model: opus
  spec: 'Isabella 12-09 12:04: "markdown: still no cursor change when i hold ctrl over a link, or change to the link visually". Feedback, affordance, consistency: as Ctrl over a name in code (IDE-29).'
  accept: 'Live and source views: hand pointer and a visible link look while Ctrl is held over a link, gone when let go; the default theme shows names in code the same way. Unit tests with pictures.'
  landed: aecfd96
- id: IDE-79
  title: 'Markdown code block lines stay inside the block: it scrolls sideways'
  area: ide
  status: done
  owner: 'Markdown Ctrl+hover thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3G9hu4TKd1fAPkvbjbN36g)'
  priority: P0
  difficulty: 2
  model: opus
  spec: 'Isabella 12-09 12:34: "bad rendering fail, no other markdown renderer does this" / "the text overflow i mean": code block lines ran past the blocks right edge.'
  accept: 'As GitHub and VS Code: a long line in a code block stays inside the block, which scrolls sideways with a scrollbar; the caret is kept in sight; blocks that fit are pixel-identical. Test with pictures.'
  landed: f4d3858
- id: IDE-80
  title: 'Animated picture test counts frames decoded instead of timing them'
  area: ide
  status: done
  owner: 'Backlog thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQB1mqjFz3atibB1oFbE16Bd)'
  priority: P2
  difficulty: 2
  model: opus
  spec: 'PictureTest.eachFrameIsTheFrameDecodedAloneAndCostsOneFrame failed once in the full :ditto-ide:test run (31 ms against 5.8 ms per frame) and passed alone: a wall-clock assertion under load. Its gif''s frames were each whole, so none was drawn over the one before it and the chain it meant to check was never run.'
  accept: 'The test counts frames decoded (Picture.decoded): one per frame played, two for frame 1 after the loop jumps back, 150 for frame 149 alone; its gif''s frames each need the one before; it fails when every frame decodes its chain again; no wall time.'
  landed: 82a9df3
- id: IDE-81
  title: 'SharedCountTest counts only the changes that touch what the composition read'
  area: ide
  status: done
  owner: 'Backlog thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQB1mqjFz3atibB1oFbE16Bd)'
  priority: P2
  difficulty: 1
  model: opus
  spec: 'SharedCountTest "each add tells what read it" got 3 for 2 once in the full build and passed alone. Snapshot.registerApplyObserver hears every snapshot applied in the process, and a concurrent test class (junit-platform.properties, two threads) applies its own.'
  accept: 'The observer counts only applies whose changes hold a state the composition read (its read observer, as the recomposer does): passes with 200 other applies from another thread beside it (the old test got 202), fails when add() sets the state outside a snapshot (0).'
  landed: 42aef76
- id: IDE-82
  title: 'Tests never read the machine''s VS Code: colours the same with it installed or not'
  area: ide
  status: done
  owner: 'Backlog thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQB1mqjFz3atibB1oFbE16Bd)'
  priority: P2
  difficulty: 2
  model: opus
  spec: 'JetBrainsConformanceTest failed in a cloud container (sample.rs lexer: 29 characters differ) and passed in CI. Not the Rust native library, which only folds (its build is pinned: rust-toolchain.toml 1.99.1, --locked, = crates): that container had VS Code 1.150 installed, whose Rust grammar Grammars.installed reads over the bundled one.'
  accept: '-Dditto.ide.vscode.read=false (set for every test task, beside ditto.ide.gradle.read) leaves the machine''s VS Code and ~/.vscode/extensions unread, grammars and themes alike. With a VS Code whose Rust grammar differs installed, the test passes; reading it, it fails.'
  landed: 259df6e
- id: IDE-84
  title: 'Kotlin folds come with the first Kotlin file opened, not 0.5 to 1 s after it shows'
  area: ide
  status: done (e5f5863)
  owner: 'IDE start and splash thread (JwGJ)'
  priority: P1
  difficulty: 2
  model: opus
  spec: 'IDE-31 measured folds 1.0 to 1.1 s after the file shows: KotlinParsing made its compiler environment (0.7 s) on first use, then its first, cold parse (0.4 s).'
  accept: 'A Gradle directory makes the parser''s environment once the first window has drawn; a file opened with the window parses as before. StartInteractionBenchmark with -Pditto.ide.bench.delay (the file opened 4 s after the directory): folds after the file shows, before and after.'
- id: IDE-87
  title: 'A README directory start: the Markdown live view draws its plain lines without composing a text per line'
  area: ide
  status: done (fc4ee93)
  owner: 'IDE start and splash thread (JwGJ)'
  priority: P1
  difficulty: 3
  model: opus
  spec: 'JFR of the packaged start on a directory with a README: the live preview''s text layout was a third of the interface thread. TextLines laid each paragraph out whole, then composed a BasicText per line, which laid it out again.'
  accept: 'Live view text with no inline objects and no links: each line laid out by the same measurer and drawn by TextLines. Pixel-identical on every Markdown capture (MarkdownViewTest, MarkdownLiveTest: 42 pictures, 0 pixels differ), Markdown tests pass; window drawn before and after (alternating starts).'

- id: IDE-91
  title: 'Structure view: an IDE-wide outline of the open file, fed by every language'
  area: ide
  status: dropped
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P1
  difficulty: 4
  model: opus
  spec: 'Coordinator 12-09 20:47 (from IDE-35 "structure"): an IDE-wide panel, its own editor module (modularity rule), fed by every language. Bar against IntelliJ''s Structure and VS Code''s Outline: follow the caret, filtering, sort, instant updates while typing. Not requested by Isabella (12-09 22:31): dropped.'
  notes: 'Dropped 12-09: Isabella never asked for a structure view, and its tab strip brought back the Files title bar she had removed. Reverted on dev (2790caf, 1609f81, 3b1ad63, c1446aa; the TOML typing fix 36b5687 stays). The host panel-command work was not landed.'

- id: IDE-MD-BASE
  title: Markdown lines stand on Chromium's baseline pixel at every scale
  area: ide
  status: done
  owner: 'CSV tables thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3CEswU4WREudktu8pJX7z2)'
  priority: P2
  difficulty: 2
  model: opus
  files: ditto-ide (markdown/CssText.kt, TextLines.kt, MarkdownView.kt drawBoxes)
  spec: 'Compose reports a line''s first baseline from Skia''s line height rounded to whole pixels; Skia draws the glyphs on the line''s greatest run ascent plus half leading, snapped to the nearest pixel (measured: 72 of 72 font, size and scale cases). TextLines placed lines and drawBoxes drew code and key boxes from the reported value, a pixel off at many sizes.'
  accept: 'MarkdownBaselineTest: text lines (plain, inline code, key) at 100 to 250% stand on Chromium''s rows and the code boxes round the glyphs; fails before the fix. CI runs it on Windows (Segoe UI), Linux and macOS.'
  progress: 'Against GitHub''s rendering in Chromium, text baselines on GitHub''s rows: wraps 4 -> 21 of 24, sample 14 -> 26 of 29, project-tenets 3 -> 48 of 51 (the rest are pictures and code blocks, unchanged).'
  landed: 8771896
- id: IDE-JAVA-SECOND-CLASS
  title: A package-private class in a .java file of another name resolves in Kotlin
  area: ide
  status: done
  owner: 'CSV tables thread'
  priority: P2
  difficulty: 2
  model: opus
  files: ditto-ide (KotlinAnalysis, JavaFileTypes)
  spec: 'javac compiles a module''s Java together and IntelliJ resolves every top-level class of a file (`Circle` in `Shapes.java`); the analysis found a class by its file''s name alone. Give the compiler, besides the directories, the files declaring a top-level type of another name, at no added cost.'
  accept: 'KotlinJavaSourcesTest: Kotlin using Circle (in Shapes.java) has no errors; the Java conformance cases match with their files as IntelliJ has them.'
  progress: '01964b0 gave every file (+150 ms per first check on java.base, 1,437 files); 6c587a7 gives the directories plus only the other-named files, found by a byte scan kept per file: check back to the directory-only time, later analyses 5 ms of stats, first scan of 30 MB of Java 55 ms warm. 50dd4c1 keeps the scan in the project''s cache by size and time of change: a fresh JVM pays the walk alone, 30 ms on java.base instead of 330 ms.'
  landed: 50dd4c1
```
