# dittoCODE backlog

Every dittoCODE task, one row each, in the one YAML block below (a row written after the block's closing fence is not
read). It covers dittoCODE itself (`ditto-ide`, `ditto-ide-module`, `ditto-ide-app` and the other modules here) and the
parts of the editor module host (isycat/ditto-editor-module-host) and its native Compose build (`com.isycat.compose`)
that dittoCODE stands on. Read [HANDOVER.md](HANDOVER.md) first: it says how the repositories fit together, how to build,
publish and ship, and what the owner's standing rules are.

Ids: `IDE-<n>` (a new row takes the next number after the highest here, IDE-168 on 12-15), `IDE-NATIVE-START-<x>` for
the native start's steps, `HOST-<name>` for host-only work. Done rows are kept as history: their `spec`, `progress` and
`landed` say why the code is the way it is.

Fields: `id`, `title`, `area`, `status` (open, queued, in-progress, blocked, done; `dropped` for work she stopped),
`owner` (the thread that held it before the 12-10 handover; the new owner takes every row), `priority` (P0 her open
bugs and the native start, P1 her requests, P2 the rest, P3 later), `difficulty` (1-5), `model` (sonnet for drudge and
mechanical work, opus for design, deep debugging and performance), `risk`, `deps`, `files`, `spec`, `accept` (a
measurable check), `progress`, `blocked` (why), `landed` (commit on dev), `built` (the commit installed on her PC and
how it was checked there).

A row is done only when its commit is in the exe installed on her PC and was checked there ("If it's not in a
user-testable binary, it has NOT been delivered AT ALL", the owner, 12-10). Keep each row's state current as it starts,
blocks, lands and is built.

## Tasks
```yaml
- id: IDE-168
  title: Starting the native exe with a file whose directory does not exist ends it (uncaught FileProblem, exit 3)
  area: native
  status: open
  owner: unassigned
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'Seen 12-15 on her PC by the native crash thread (IDE-167): `ditto-ide.exe <file in a directory that is not there>` ends with an uncaught toolkit.files.FileProblem ("There is no ..."), exit 3. A file that cannot be opened must never end the program: it says so, as VS Code and IntelliJ do, and the window opens. Cause not looked for; test it before reporting.'
  accept: 'Her installed exe: started with a file in a missing directory, the window opens and says the file is not there; exit 0 on quit; the JVM program the same.'
  progress: '12-15: row added.'
- id: IDE-167
  title: The native exe can crash after a few seconds (the GC frees objects text shaping still uses)
  area: native
  status: in-progress
  owner: 'native crash thread (12-15)'
  priority: P0
  difficulty: 4
  model: opus
  deps: none
  files: 'host compose-native (skiko version), gradle/libs.versions.toml (kotlin, compose)'
  spec: 'Seen 12-15 in her installed native exe (c0a7e9b) on a private desktop: 1 of 3 starts opening CodeView.kt ended after about 6 s, black window, access violation in ditto-ide.dll+0x1121124, and its log empty. Cause, tested on her PC: the dump''s fault is a read of address 0 in the GC''s mark loop (MainGCThread<CmsGCTraits>::PerformFullGC+0x1294, the GC thread), an object whose type pointer is 0 (already freed and swept). skiko 0.150.2 calls its bridges through SymbolName (the thread stays Runnable) while its five callbacks (staticCFunction, skia/impl/Native.native.kt) set the thread Native as they return; after a text shaping call that calls back (Shaper_nShape) the UI thread runs Kotlin marked Native, the GC does not stop it, misses its roots and frees live objects. Seen in the debugger: Native after 41 of 41 shaping calls. GC forced every 5 ms: 10 of 20 starts crashed (cms), 20 of 20 (pmcs); the same dlls with the callbacks patched to leave the thread Runnable: 0 of 20 each; the installed exe unmodified: 0 of 40. Upstream fixed it in skiko 0.156.1 (JetBrains/skiko d9593c7, ForceNativeThreadState on calls that block or call back), which Compose 1.13.0 takes; it needs Kotlin 2.4. Fix: the host and dittoCODE on Compose 1.13.0, skiko 0.156.1 and Kotlin 2.4 (no change to Compose or skiko themselves).'
  accept: 'Her installed exe: 40 starts opening CodeView.kt, and 20 with the GC forced every 5 ms, with no crash; a crash forced on purpose leaves a line in the run''s log and a report.'
  progress: '12-15: row added; cause tested (above). A native crash now says itself in the run''s log, and the native runEditor installs crash reports (host b83989a pushed, Linux tests pass; Windows build and host publish owed).'
- id: IDE-165
  title: 'CSV and TSV tables: compound filters, value lists, and sorts and filters written to the file'
  area: ide
  status: pushed
  owner: 'CSV table view thread (12-15)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  deps: IDE-162
  files: 'ditto-ide-csv'
  spec: '"proper table view: complex filtering and sorting: both temporary and applyable. searchable etc" (12-15). The bar against Excel, IntelliJ''s data editor, Data Wrangler and Rainbow CSV is docs/table-view.md, section IDE-165: filters and sorts are the view''s until written; written on request as one undo step (sort the file as shown, delete the rows filtered out, or both); typed compound filters in the filter row (and, or, not, begins, ends, wildcards, regex, between, empty); Excel''s value list per column, searchable, with counts; quick filters from a cell; a funnel on filtered columns. Same look, no new bars.'
  accept: 'Her installed exe: a 100 k-row CSV filtered by a typed compound condition and by a value list, sorted by two columns, then written to the file (sort and delete filtered) as one undo step; undo puts file and view back. Measured on 1 M rows: filter under 1 s, value list under 0.5 s, write under 2 s, all off the UI thread.'
  progress: '12-15: row added; the bar written (docs/table-view.md). Built in ditto-ide-csv: CellFilter (compound typed filters), ValueFilter and the value list (TableMenus.kt), the funnel on filtered columns, right-click menus on names and cells, Apply (sort, filters, both) from them as one undo step with the view; measured in docs/table-view.md. Checked in her exe 0637544 (hidden desktop): 6 faults, fixed in 5726893, re-checked in ccc78260: 5 pass; then the bar''s Apply icon removed (it hid the separator''s label at 1400 px), names fitted with room for the funnel so it shows on hover, the row numbers'' column fitted to the file''s last number.'
  landed: '9ce222c, f04175d'
  built: 'In her installed exe 0637544 (14:18 her time, 12-15, D:\w\dittoCODE-install); not yet checked there by hand: the native frame has no capture to drive a table off the screen.'
- id: IDE-155
  title: Opening a directory whose README has pictures holds a frame for over a second on Windows
  area: ide
  status: open
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 3
  model: opus
  deps: IDE-148
  spec: 'Found by CI''s first Windows JVM run (IDE-148, run 49498098787 at c65843f): IdeOpeningTest.aRecentDirectoryWithPicturesInItsReadmeOpensWithoutHoldingTheInterface, slowest frame 1122 ms (bound 1000), on the Windows runner; it passes on Linux. Cause not yet tested: the runner''s speed or Windows'' own path (picture decoding, file reads) on the interface thread.'
  accept: 'The test passes on the Windows runner in three runs in a row, with the cause found and written here.'
  progress: '12-15: row added.'
- id: IDE-169
  title: Make the ditto-ide exe much smaller (231 MB on Windows)
  area: install
  status: todo
  owner: unassigned
  priority: P2
  difficulty: 3
  model: sonnet
  deps: none
  spec: 'Her 12-15: "a whole 231MB". Measured on the Linux build (242 MB): the exe carries the native program plus a JVM app; the single file zstd-compresses each file but carries jars as they are, since a deflated jar gains nothing. Parts (raw / zstd-ish xz1): AOT class cache 143 / 28 MB, kotlin-compiler-embeddable jar 56 / 51 MB, JDK modules image 27 / 26 MB, rust-analyzer 42 / 12 MB, slang compiler library 32 / 11 MB, all other jars 60 / 60 MB. Done and measured 12-15 (not committed; patch /mnt/project-files/dittocode/patches/store-jars-exe-cut.patch, a storeJar step in ditto-ide-app/build.gradle.kts before the class cache is trained): every jar rewritten stored, so zstd shrinks them: Linux exe 253 MB -> 205 MB (-48 MB), class cache still valid (trained after the rewrite). Costs about 180 MB more on disk once unpacked. Other options: first-use downloads of rust-analyzer and slang (-23 MB, needs a rule for ~/.dittocode), stripping the Kotlin compiler jar (risk to the analysis).'
  accept: 'The Windows exe is under 150 MB with the class cache valid, cold start unchanged, measured in her installed exe.'
  progress: '12-15: row added; first cut measured, not landed (the coordinator put it behind the build memory and cloud-build work).'
- id: IDE-164
  title: Type hints and usage counts of a Kotlin file take 8 to 20 s in the native exe
  area: kotlin
  status: todo
  owner: unassigned
  priority: P1
  difficulty: 4
  model: opus
  deps: none
  spec: 'Measured 12-15 in the installed native exe (14bef2e2) on her PC at 98 to 100% machine CPU, CodeView.kt opened from the file tree, three fresh starts: text showing at 0.5 to 1.0 s, type hints at 8.5, 10 and 9 s, usage counts at 17, 20 and 19 s; the exe used 24 to 47% of the machine from 5 to 10 s after the click and under 3% once the counts showed, the JVM part (child java) 4 to 8%. A cached mark set (run 3) did not shorten it. The bar is better than IntelliJ: these should show within about 1 s of the text. Cause not looked for; test it before reporting (the JVM part''s start and Gradle model read are the first suspects).'
  accept: 'Her installed exe: type hints and usage counts of CodeView.kt show within 2 s of the text on a busy machine, three fresh starts in a row, timed.'
  progress: '12-15: row added with the numbers.'
- id: IDE-161
  title: Build the Windows package in the cloud so her PC only downloads, smoke-tests and installs
  area: install
  status: todo
  owner: unassigned
  priority: P0
  difficulty: 4
  model: opus
  deps: none
  spec: 'Coordinator 12-15: the PC build takes 26 to 27 min (cb14a25f 27 min 1 s, 14bef2e2 26 min 38 s; 11 to 14 min earlier) because the watcher''s job is capped at 25% while she uses the PC and the machine sits at 100%, so installs run hours stale. Idea: Kotlin/Native cross-compiles mingwX64 from Linux and the JVM parts are platform-neutral. Measured 12-15: the Linux native exe builds in the cloud in about 5 min (singleIdeNative); the mingw toolchain (msys2-mingw-w64-x86_64-2) redirects from download.jetbrains.com to download-cdn.jetbrains.com, which the cloud proxy refuses (403), so mingwX64 cannot build there until that host is allowed in the environment''s network settings. Also open: where the PC downloads the package from (repo.isycat.com needs the publish token the cloud lacks; a git branch or release would do).'
  accept: 'A dev head is built into ditto-ide.exe in the cloud in under 10 min; the PC watcher downloads it, smoke-tests and installs it, taking under 3 min; the installed exe is the same as one built on the PC.'
  progress: '12-15: no clean transport from the cloud to her PC (GitHub releases refused, repo.isycat.com needs the publish token, the exe is 231 MB, binaries do not belong in git), so the PC build is made faster first: ed7138e makes the watcher log the phases and every task over 5 s (scripts/task-times.init.gradle); the next build after the watcher restarts gives the split. Known from 14bef2e2: Gradle daemon CPU 1182 s in 26.6 min wall (0.74 cores), so it is waiting more than computing; every step starts a fresh JVM with --no-configuration-cache.'
- id: IDE-160
  title: Counting usages fails with "Sourceless FirFile contains a FirElement with a real source element"
  area: kotlin
  status: todo
  owner: unassigned
  priority: P2
  difficulty: 3
  model: opus
  deps: none
  spec: 'Seen 12-15 in the log of the native exe opening ditto-ide/src/commonMain/kotlin/ditto/ide/code/CodeView.kt (cloud, Linux): `warning: Counting the usages in CodeView.kt failed (ServiceFailure: Sourceless FirFile contains a FirElement with a real source element)`. The code vision shows no "N usages" for the file. Cause not looked for; test it before reporting.'
  accept: 'Opening CodeView.kt in the native exe logs no such warning and shows its usages counts.'
  progress: '12-15: row added.'
- id: IDE-159
  title: Opening a file in the installed native exe stays on "Opening CodeView.kt…" for up to 90 s
  area: native
  status: in-progress
  owner: 'language modules thread (12-15)'
  priority: P0
  difficulty: 4
  model: opus
  deps: none
  spec: 'Seen 12-15 by another thread on her PC in the installed native exe: "Opening CodeView.kt…" for 60 to 90 s in 2 of 3 runs, about 15 s in the third, machine at 99% CPU. Opening a file must be instant. Not reproduced in the cloud (Linux native exe under Xvfb, 4 cores with 8 busy loops: first frame 1.4 s, file shown within 3 s; a 200 000-file directory open beside it: file shown 0.3 s after the click, same as a small directory), so the host''s one-thread directory walk (NativeHost.filesOf on the shared opening thread) is NOT the cause on Linux. Open work is Disk.bytes (runBlocking over systemFiles) on that thread. Next: thread states and CPU per thread of the exe while stalled, on her PC, then a trail of timed steps in the native OpenTrail.'
  accept: 'Her installed exe: a file opened in a directory under 99% machine CPU shows its text within 1 s, three runs in a row, with the cause found and written here.'
  progress: '12-15: row added; cloud runs above.'
- id: IDE-158
  title: Markdown's Live view and preview have no scrollbar on the right
  area: markdown
  status: 'done (installed db751017, 12-15 15:43 her time, checked on her PC: Markdown Live and a .kt show the thumb, 3.43:1 on the background and 3.07:1 over the caret''s line)'
  owner: 'editor scrollbar thread (12-15)'
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  files: 'ditto-ide code/ScrollLane.kt, CodeView.kt; ditto-ide-markdown MarkdownScrollbar.kt, MarkdownLive.kt, MarkdownView.kt'
  spec: '12-15, the owner: "we''re also missing a scrollbar/indicator thing on the right". Checked in her installed native exe on a private desktop (12-15): a long .md in Live has no vertical scrollbar at all; a long .kt has the code view''s (faint thumb, error and warning ticks). Good, as VS Code and IntelliJ: every long view of a document has the same vertical scrollbar over its right edge (VS Code''s scrollbar and overview ruler, IntelliJ''s scrollbar and error stripe): a thumb the size of the view''s share, dragged to scroll, the track clicked to scroll there, a tick per marked line that a click goes to, the wheel working over it, an arrow pointer over it (a hand over a tick), nothing selected by a press on it, and no bar where everything shows. Both IDEs also tick find matches there.'
  accept: 'Her installed exe: a long .md in Live and in Preview shows a thumb over the right edge drawn exactly as the code view''s, which drags to the end and pages on a track click without selecting text; a short one shows none; the code view''s scrollbar pixel-identical to before.'
  progress: '12-15: one lane for every view (ScrollLane: the code view''s thumb and ticks moved there, its picture byte-identical before and after); Markdown''s Live view and preview draw it over their right edge (MarkdownScrollbar), the blocks not laid out yet taken at their lines'' share of the height laid out ones take. MarkdownScrollbarTest: thumb shown, dragged to the end in Live with the caret kept and nothing selected, a track click and the wheel over the lane in the preview, none on a short text. Looked at both pictures. 0481ac8 pushed. b653c9c: the find bar''s matches tick the code view''s scrollbar (the theme''s editorOverviewRuler.findMatchForeground, a JetBrains scheme''s search-result stripe), ScrollLaneTest. Then the owner on the thumb (14% of the text''s colour, 47,48,52 on 18,19,23 in her exe): "it''s not visible at all": the thumb now takes the theme''s scrollbarSlider colours at rest, under the pointer and held (VS Code''s defaults where a theme gives none, and for JetBrains schemes and ditto Dark), in the code view and Markdown''s views alike; ScrollLaneTest checks all three. Checked in her installed exe e2dd447 (13:45 her time, private desktop, scratch home): the thumb shows in a long .md in Live and a long .kt, but at 58,59,61 on 18,19,23 (1.66:1), still faint. So the thumb now stands out 3:1 at least (WCAG 1.4.11''s least for a control), 4:1 under the pointer and 5:1 held: a theme''s colour too faint is moved toward white (black on a light theme) until it does (ScrollLane.seen). Checked in her installed exe c0a7e9b (14:40 her time): 98,98,100 on 18,19,23 (3.05:1) in .md and .kt, but over the caret''s line (28,30,36), which runs under the lane, 2.74:1: the floor is now measured on the lighter of the code''s background and the caret''s line (57d4550).'
  landed: '0481ac8, b653c9c, 6c79450, e255194, 57d4550'
  built: 'db751017, installed 12-15 15:43 her time; private desktop capture of HANDOVER.md in Live and CodeView.kt: thumb 105,106,107 on 18,19,23 (3.43:1) and on the caret''s line 28,30,36 (3.07:1)'
- id: IDE-157
  title: Text in a table cell that holds only inline code sits too low
  area: markdown
  status: done
  owner: unassigned
  priority: P2
  difficulty: 2
  model: sonnet
  spec: 'Found 12-15 comparing the installed exe with GitHub at 150%: in a table cell holding only inline code the text sits about 8 px too low and its bottom edge sticks out of the grey box. The exe from before the table fixes did the same. Picture D:\w\zz-scratch\ditto-check-1215\code-cell-ditto-above-github-below.png. Cause not looked for; test it before reporting.'
  accept: 'Her installed exe: a code-only cell draws its text centred in the grey box as GitHub does, at 100% and 150%, compared with GitHub''s rendering.'
  progress: '12-15: row added. 12-15: built: installed 12:44 her time (14bef2e2): code-only text sits inside its box, in a table and alone, at 150%.'
- id: IDE-156
  title: A Rust build script that fails is not the one cause on Windows
  area: ide
  status: open
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 3
  model: opus
  deps: IDE-148
  spec: 'Found by CI''s first Windows JVM run (IDE-148, at c65843f): BuildCauseTest.aBuildScriptThatFailsIsTheOneCauseAndNoErrorFollows fails on Windows: lib.rs shows "1 of rust-analyzer''s errors unconfirmable: the compiler never read it" where Linux shows the build script as the one cause. Her PC is Windows, so she may see it.'
  accept: 'The test passes on the Windows runner; cause found and written here.'
  progress: '12-15: row added.'
- id: IDE-153
  title: Markdown tables lay their columns out too narrow
  area: markdown
  status: done
  owner: unassigned
  priority: P1
  difficulty: 2
  model: sonnet
  spec: 'Found 12-15 checking the installed exe on a private desktop: in Live view a Markdown table''s columns are too narrow, so header words break inside ("Nam/e", "Coun/t") and "second row" wraps while free width remains. GitHub does not do that. The exe from 12-14 17:40 does the same, so the Markdown module split did not cause it. Cause not looked for yet; test it before reporting.'
  accept: 'Her installed exe: a table sizes its columns to their content as GitHub does, no word broken inside, compared with GitHub''s rendering of the same file; Preview and Split checked too.'
  progress: '12-15: two causes, both fixed on dev: (1) TableGrid gave a cell''s two padding sides as (2 * 13).dp rounded once, 39 px at 150%, while the cells round each side, 20 + 20 = 40 px, so each column was 1 px short of its widest text (3e7d971; TableWidthsTest checks plain cells at 100% to 300%); (2) a cell ending in inline code or bold was a few px short because the padding round code counted as a space (2ba22e8; test fails before). Built: installed 12-15 10:56 (de025796): Live view at 150%, every cell on one line; column widths 182/108/482 px against GitHub''s 180/106/475 (drawn in Edge from styles written from memory), row height 55-56 against 55. Open: Preview and Split (the private desktop catches only the first frame, Live), zebra stripes against GitHub''s stylesheet, and IDE-157 (code-only cell). Not done until those are checked. 12-15: built: installed 12:44 her time (dittoCODE 14bef2e2, contains 71fae86), Live, Preview and Split at 150%: no word broken, only the second body row shaded, wrapping as GitHub's. Stripe and inline-code colours follow the code theme (her decision).'
- id: IDE-154
  title: The resize pointer over splitters on macOS and Linux, as on Windows
  area: host
  status: blocked
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 4
  model: opus
  deps: IDE-135
  files: 'isycat/ditto-editor-module-host: compose-native (macOS ui), toolkit-widgets ResizePointers.*'
  spec: 'IDE-135 gave the native window the system''s size pointers over splitters on Windows (checked on her PC) and Linux (compose-native maps ew-resize and ns-resize to X11''s double arrows; never seen on a desktop). On macOS the native window is Compose''s own (1.12.2, macosMain): its window sets only MacosCursor, an internal class holding arrow, crosshair, I-beam or hand, and any other PointerIcon falls back to the arrow (ComposeWindow.macos.kt setPointerIcon); upstream''s jb-main is the same. So toolkit-widgets'' macOS half asks for the hand. Fix: the host''s compose-native carries macOS''s window too, from the same upstream source, so SystemPointerIcon("ew-resize") and ("ns-resize") map to NSCursor.resizeLeftRightCursor and resizeUpDownCursor there, as on Linux and Windows; the macOS half of ResizePointers goes.'
  accept: 'On the macOS and Linux CI runners, a test hovers a splitter in the native window and reads the system''s current cursor (NSCursor.currentSystemCursor, XFixesGetCursorImage): the left-right resize cursor. platform-code.txt has no untested resize-pointers line.'
  progress: '12-15: row added; cause read in Compose 1.12.2''s macOS source.'
  blocked: 'Waiting for a Mac (12-15: none for now). The fix compiles only on macOS: compose-native builds Compose''s macOS ui with its own SystemPointerIcon (MacosCursor of NSCursor.resizeLeftRightCursor, resizeUpDownCursor) and programs take it in place of Compose''s own.'
- id: IDE-148
  title: CI builds and tests all of dittoCODE on Windows, Linux and macOS
  area: ci
  status: blocked
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  files: 'build.gradle.kts (ditto.system), .github/workflows/build.yml'
  spec: '"This is not a windows app. This is mac, linux, windows, etc." and "not just this fix, the whole thing" (12-15). Build ran `productFree build integrationTest` on Linux alone; Windows and macOS ran only smokeRustAnalyzer, so their native targets (mingwX64, macosArm64) were never linked or tested and the JVM tests never ran there. Each system''s job builds and tests the JVM and its own native target (-Pditto.system, as the host''s Build does, HOST-CI-TARGETS), the integration tests included, which open real windows.'
  accept: 'One Build run green on dev with full build and test jobs on Windows, Linux and macOS; each job under 10 minutes warm, none over 30; the tests-run list shows each system''s native tests ran.'
  progress: '12-15: pushed bf9d7cb (jobs per system), 1ea088f (the JVM tests carry Skia''s macOS library: on the first macOS run every drawing test failed). Runs found: Windows'' native YAML test process ended (IDE-131, fix c9cdf01), IDE-155, IDE-156; the macOS native job took 26 min. Reverted 30362a1 (Actions minutes); the Skia fix stays.'
  blocked: '12-15: "you can''t use my github action minutes" (the owner): the per-system jobs (bf9d7cb) are reverted (30362a1), Build is Linux alone again. Windows runs on her PC (12-15: IDE-131, IDE-155, IDE-156 there); macOS waits for a Mac.'
- id: IDE-149
  title: dittoCODE's per-system code is checked by platformCode, as the host's is
  area: ci
  status: open
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 2
  model: sonnet
  deps: IDE-148
  files: 'build.gradle.kts, platform-code.txt (new)'
  spec: 'The host fails its build on code for one system with no counterpart (ditto.gradle.PlatformCodeCheck, platform-code.txt); dittoCODE has no such check, so new single-system code comes in unseen. Run the same check here, list each seam (clipboard, keys presets, disk, the native program''s Windows library) and what has not run on a system as untested.'
  accept: '`./gradlew platformCode` is part of check and CI, fails on a new Windows-only file, and the list names every system each seam has really run on.'
  progress: '12-15: row added.'
- id: IDE-150
  title: The native dittoCODE is packaged and starts on macOS and Linux, as on Windows
  area: packaging
  status: blocked
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 4
  model: opus
  deps: IDE-148
  files: 'ditto-ide-app/build.gradle.kts (nativeImage, singleIdeNative), ditto-ide-program'
  spec: 'nativeImage packs the Windows library (ditto-ide.dll) or else the linuxX64 executable, so on macOS it links Linux''s and no app is made; singleIdeNative says "macOS packages a bundle, which the native program does not have yet". macOS gets the native program as a bundle (ditto-ide.app: the macosArm64 executable, the JVM part''s runtime and jars, its icon, Info.plist with the product''s identifier), and Linux''s native package is started and checked as Windows'' is.'
  accept: 'On the macOS and Linux CI runners the native package starts, shows its first frame (picture kept with the run) and quits cleanly with --timed --quit-after; its start time is in the log.'
  progress: '12-15: c65843f: on macOS nativeImage is the JVM program''s bundle with the native executable as Contents/MacOS/ditto-ide, toolkit-keeper and the icon beside it, signed again ad hoc; singleIdeNative copies it. Host c5f6bb3: JvmBeside finds Contents/app and Contents/runtime/Contents/Home, published in host 0.26.2, which dittoCODE takes since 71fae86. Never run on a Mac yet (IDE-148 blocked).'
  blocked: 'Waiting for a Mac to run it (12-15: none for now); the bundle''s build is pushed (c65843f, host c5f6bb3).'
- id: IDE-151
  title: The packaged dittoCODE's smoke test runs on Windows, Linux and macOS in CI
  area: ci
  status: blocked
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-148, IDE-150
  files: '.github/workflows/build.yml, ditto-ide-app/build.gradle.kts (smokeIde)'
  spec: 'smokeIde (the packaged program opens a directory, draws, reads folds) runs on no CI runner. Run it, for the JVM and the native program, on each system: Windows'' and macOS'' runners on their own desktop, Linux on Xvfb; the pictures kept with the run and printed to the log.'
  accept: 'Each Build run on dev has three smoke pictures (one per system) and fails where a packaged program does not start or draw.'
  progress: '12-15: row added.'
  blocked: 'Not on GitHub Actions (12-15, IDE-148). Its first run found Linux packaging broken (packageIde: two inputs named packagingTool; host fix fe41f9e, published in 0.26.2, taken since 71fae86) and Windows packaging needing more heap for the native link and an OpenGL for the first start.'
- id: HOST-INTEGRATION-3OS
  title: Host - the integration tests (real windows) run on Windows and macOS too
  area: host
  status: blocked
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  files: 'isycat/ditto-editor-module-host: .github/workflows/build.yml'
  spec: 'The host''s Build runs integrationTest on Linux (Xvfb) only; Windows runs two classes (LauncherSplashTest, FirstFrameCloakTest), macOS none. Every integration test runs on each system''s runner; a test that cannot run on one says why in the test, not by being left out.'
  accept: 'A host Build run on dev with integrationTest in the Windows and macOS jobs, green, and the tests-run list showing each class ran on each system.'
  progress: '12-15: row added.'
  blocked: 'Not on GitHub Actions (12-15). Tried on a branch: Windows'' integration tests need the whole Gradle run on a private desktop (toolkit-desktop gradlew.bat: OffScreenFocusTest then passes) and an OpenGL (the runner has GDI 1.1; Mesa beside the JVM was not loaded). Not on dev.'
- id: HOST-UNTESTED-MACOS
  title: Host - every macOS seam listed untested has run on macOS
  area: host
  status: blocked
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 4
  model: opus
  deps: HOST-INTEGRATION-3OS
  files: 'isycat/ditto-editor-module-host: platform-code.txt and the tests of each seam'
  spec: 'platform-code.txt lists 29 seams as untested on macOS: the interface''s GPU surface (Metal), view pictures, composition, title bars, window shapes, the opening card, off-screen windows, pointer, UI thread priority, file associations, app identity, launcher splash, system places, file manager, single-file launcher, atomic files, thread CPU, crash handler, system keys, spell check, trash, native own processes, child process, web, processes, double-click time, wheel lines, AltGr, resize pointers. Each gets a test that runs on the macOS runner (integration test where it needs a window), and its untested line comes off.'
  accept: 'No `untested ... macos` line left in platform-code.txt; each seam''s test is in the macOS job''s tests-run list.'
  progress: '12-15: row added.'
  blocked: 'Waiting for a Mac (12-15: none for now).'
- id: HOST-UNTESTED-WINDOWS-LINUX
  title: Host - the Windows and Linux seams listed untested have run there
  area: host
  status: open
  owner: 'three systems thread (12-15)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: HOST-INTEGRATION-3OS
  files: 'isycat/ditto-editor-module-host: platform-code.txt and the tests of each seam'
  spec: 'Untested on Windows: system keys, spell check, trash, processes, file manager (native). Untested on Linux: the native file manager; the desktop portal''s file dialogs and the desktop''s double-click time were never run on a real desktop (the cloud has no portal). Tests on the Windows runner, and on the Linux runner with a session bus, xdg-desktop-portal and GNOME''s settings; a test never opens the person''s file manager or fills their bin (a data directory of its own, as TrashLinuxTest).'
  accept: 'No `untested ... windows` or `untested ... linux` line left in platform-code.txt; each test in its job''s tests-run list.'
  progress: '12-15: row added.'
- id: HOST-DOCUMENT-VIEWS
  title: Host - views of a document with Source / Split / Preview, drawn in the window or by a module's own process
  area: host
  status: in-progress
  owner: 'language modules thread (12-14)'
  priority: P1
  difficulty: 5
  model: opus
  deps: none
  spec: 'IDE-137 point (2), for every program and module on the host: a module offers views of a document; the host gives one Source / Split / Preview choice (Live where a view edits), and views-only documents (an image). A view is the module''s Compose code, or its own process drawing into a shared GPU picture with full-rate frames and raw input (the Doom bar in IDE-137).'
  accept: 'In the host''s notes program and in dittoCODE: a test module''s view in Source / Split / Preview; a test view process animating at the display rate keeps pace (frame times measured) and echoes held keys and raw mouse; killing it leaves the program running. Linux, Windows and macOS.'
  progress: '12-14: row added. In-window views and Source / Split / Preview in host df9a1e7 (0.23.1); dittoCODE''s Markdown and CSV on them (4a8fb3a). Left: views-only documents and process views.'
- id: HOST-WEBVIEW
  title: Host - the system's web view (WebView2, WKWebView, WebKitGTK) as a view
  area: host
  status: open
  owner: 'language modules thread (12-14)'
  priority: P1
  difficulty: 4
  model: opus
  deps: HOST-DOCUMENT-VIEWS
  spec: '"we don''t ship a browser, that much is for sure" (12-14). The system''s own engine, in its own process, shown through HOST-DOCUMENT-VIEWS, for every program (dittoCODE''s HTML preview IDE-145, HTML in moonshine).'
  accept: 'An HTML page with CSS, images and a script shows as the system browser shows it, in dittoCODE and moonshine''s editor, on each system.'
  progress: '12-14: row added 12-15: design pushed (host af0800c, docs/webview.md): the engine''s pictures shared with the host as process views are (way 2), not a child window over the view (it would hide the host''s in-window popups); WebView2 visual hosting + Windows.Graphics.Capture, WPE/WebKitGTK DMA-BUF, macOS CARenderer to measure else child window. Next: process views across processes (HOST-DOCUMENT-VIEWS), then the Windows helper.'
- id: HOST-PLUGINS
  title: Host - plugins, which provide editor modules and more, load in the native exe
  area: host
  status: in-progress
  owner: 'language modules thread (12-14)'
  priority: P1
  difficulty: 4
  model: opus
  deps: HOST-DOCUMENT-VIEWS
  spec: '"a plugin can provide an editor module, it is not an editor module itself. That way we can provide all kinds of functionality from a plugin" (12-14). A plugin is a package that provides contributions of kinds the host knows: editor modules, language modules, in time themes, key maps, commands, panels, tools (docs/language-modules.md in dittoCODE). A folder per plugin under the program''s home (~/.dittocode/plugins for dittoCODE): a manifest, and either no code in the program (grammar, editing rules, programs to run: language server, formatter, view process) or a Kotlin jar run in the JVM part through the module bridge. Loaded at start, without a rebuild. Plugins come from the program''s own install as well as the home, so a program can ship some by default, and a bundle is several plugins installed together ("this would be a separate plugin module, that we maybe ship by default or part of a moonshine bundle", the owner, 12-14, of moonshine''s editor in dittoCODE).'
  accept: 'A Go plugin folder (grammar + gopls + gofmt) dropped in ~/.dittocode/plugins colours, checks and formats .go files in her installed exe.'
  progress: '12-14: row added. 12-15: the first kind, language plugins (dittoCODE docs/plugins.md, ditto.ide.plugins): a VS Code language extension''s directory (package.json contributes.languages and grammars, its language configuration) with a dittocode section naming its language servers and formatters, read from ~/.dittocode/plugins and plugins beside the program as it starts; a plugin''s server and formatter also serve a language the editor has where its module gives none. Tested with a Go plugin (grammar, real gopls, gofmt). Next: the host''s plugin layer for other kinds (editor modules as jars through the bridge), which moves the reading of plugin directories there.'
- id: IDE-162
  title: CSV and TSV as their own language module
  area: ide
  status: in-progress
  owner: 'language modules thread (12-15)'
  priority: P1
  difficulty: 2
  model: sonnet
  deps: IDE-137
  spec: '"csv/tsv module also one of the modules" (12-15). CSV and TSV leave the editor for their own Gradle module, as Markdown and Slang did: their languages, the table view and its code, the separator choice, their settings page (IDE-152) once the host publishes.'
  accept: 'Her installed exe: a .csv and a .tsv open as tables as before, pixel-identical; the editor (ditto-ide) names no table code.'
  progress: '12-15: row added; started. ditto-ide-csv (package ditto.ide.csv): DelimitedLanguage, the table code (was ditto.ide.table) and TableDocumentView with CsvModule; dittoCODE''s program lists it first among its modules, so the languages keep their order.'
- id: IDE-163
  title: Kotlin notebook editor
  area: ide
  status: open
  owner: ''
  priority: P2
  difficulty: 4
  model: opus
  deps: IDE-137
  spec: '"we will do kotlin notebook editor, don''t forget, but not right now" (12-15). Not started; to be designed when the owner asks for it.'
  accept: 'To be written with its design.'
  progress: '12-15: row added; not started, on hold until the owner asks.'
- id: IDE-146
  title: Image viewer module that renders the image
  area: ide
  status: in-progress
  owner: 'language modules thread (12-14)'
  owner: 'language modules thread (12-14)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-137
  spec: '"an image viewer should be able to just render an image" and "we need that too" (12-14). A views-only module on IDE-137''s API: PNG, JPEG, GIF, WebP, BMP and ICO open straight in a view that renders the image (actual size, scaled down to fit where larger), no text editor. SVG is text: Source / Split / Preview. Nothing more without her asking.'
  accept: 'Her installed exe: each of those files opened from the file tree shows the image, sharp at 100% and 150% scale; an SVG offers Source / Split / Preview.'
  progress: '12-14: row added. 12-15: ditto-ide-images, an editor module of dittoCODE''s program alone (ImagesModule, ImageDocument): PNG, JPEG, GIF, WebP, BMP, ICO open in a view of their own at their size, scaled down to fit, animated ones playing; the picture code Markdown had moved to ditto-ide (ditto.ide.pictures.Picture). Tests: ImageViewTest, IdeOpeningTest. SVG (Source / Split / Preview) left.'
- id: IDE-145
  title: HTML language module with Source, Split and Preview
  area: ide
  status: in-progress
  owner: 'language modules thread (12-14)'
  priority: P1
  difficulty: 4
  model: opus
  deps: IDE-137
  spec: '"an html viewer should be able to do a source/split/preview editor etc." and "talking of which we need that html viewer" (12-14). .html, .htm: colours, folding, problems (vscode-html-language-server), a formatter, and a preview drawn by the system''s own web engine, wired once in the editor module host so every program on it can show web pages (WebView2 on Windows, WKWebView on macOS, WebKitGTK on Linux) in its own process into the view (IDE-137 point 2), so it proves the plugin way of drawing a view. Never a browser of our own: "we don''t ship a browser, that much is for sure" (12-14, choosing the system''s engine). Compose has no web view of its own; the libraries that add one on the desktop (compose-webview-multiplatform, which dota-halp uses) bring Chromium through KCEF and run on the JVM only, so neither fits. Preview follows the source as it is typed; links open as the Markdown preview''s do.'
  accept: 'Her installed exe: an .html file opens with Source / Split / Preview; Preview shows the page as her browser does (CSS, images, scripts), Split scrolls with the source; killing the preview process leaves the editor running.'
  progress: '12-14: row added. 12-15: the language without its preview pushed: ditto-ide-html (HtmlModule: VS Code''s HTML grammar, its style and script coloured by CSS''s and JavaScript''s, indenting and folding as VS Code, vscode-html-language-server for problems in its style and script, hover, completion, outline; the project''s prettier) and ditto-ide-css (same, vscode-css-language-server). Both servers need their settings with defaults (null fails every check). Preview waits on HOST-WEBVIEW (host af0800c, docs/webview.md).'
- id: IDE-152
  title: Settings per language module, each its own Preferences page under Code
  area: ide
  status: in-progress
  owner: 'language modules thread (12-14)'
  priority: P1
  difficulty: 4
  model: opus
  deps: IDE-137
  spec: '"this needs a lot of work. All the per language-module settings etc." (12-15, on the Preferences > Code page). The Code page keeps what applies to every file (theme, saving, spelling); each language module declares its settings through the module API and gets its own page under Code (Kotlin, Rust, Markdown, Slang, CSV, ...): its formatter and format on save, its tools (rust-analyzer, rustfmt, slangd, clang-format) and its own options. Drawn with the host''s preference rows, found by Preferences search, kept in the code editor settings (shared with dittoCODE where chosen). A third-party module gets a page the same way. Host: pages under a page.'
  accept: 'In her installed exe: Preferences shows Code with a page per language under it; the global Format on save is gone, each language has its own; a plugin language shows its page.'
  progress: '12-15: row added. Host: PreferencesPage.pages, a page''s pages stand under it in the rail (67eb17f). dittoCODE: LanguageSetting (Toggle, Choice) kept as ide-<key>, LanguageModule.formatting/settings/name/icon, languagePages() under Code by name; Format on save per language (the old choice for all carries over), Kotlin''s Introduce Variable choices, Markdown Opens in (Live, Source, Split, Preview), CSV Opens as a table. Tests: LanguagePagesTest, CodeSettingsSourceTest. 12-15: host 0.26.3 published (55844c4, from her PC, all but the one Mac part); dittoCODE raised to it and the pages landed: every module with a formatter has Format on save (its formatter''s name where the module says nothing; a plugin''s page by its plugin), and a language''s save follows the module whose formatter formats it.'
- id: IDE-137
  title: Each file type is one language module, and others can be added like plugins
  area: ide
  status: in-progress
  owner: 'language modules thread (12-14)'
  priority: P1
  difficulty: 5
  model: opus
  deps: none
  files: 'ditto-ide/src/commonMain/kotlin/ditto/ide/code/Language.kt, code/languages/*, LanguageServices.kt, jvmMain DocumentAnalyses.kt, CodeFormat.{jvm,native}.kt, CodeDocuments.kt (Markdown and table views), a new language API module'
  spec: '"do we have modular filetype support? like we need a single module that provides syntax highlighting logic (not colors, we have themes), advanced code resolution features, an optional default code formatter, and additional IDE support, e.g. render view for slang type stuff?" and "we''d like people to be able to load those like plugins, so we can support 3rd party development for languages" (12-14). State 12-14 (d0d07e3): partly. Language.kt is one class per language for colouring (kinds of text, themes colour them), comments, brackets, indent and folding, but all in ditto-ide and listed by hand in Language.all; analysis is chosen by a `when` over Kotlin, Rust and Slang (DocumentAnalyses.kt), formatters by another `when` (CodeFormat.jvm.kt and .native.kt), and the Markdown preview and the CSV table view by `=== MarkdownLanguage` checks in CodeDocuments.kt; about 13 files outside the languages name a language. Java has no language at all (plain text). Nothing is loadable: the native exe links its modules at build time (host runEditor(modules)), the JVM finds EditorExtensions on its class path only. Design (12-14, third version; requirement from "Could it be a subset, an extension? This way we can Pass through all our codey-goodness but still support the full on plant editor module for plant files, the cad editor for dittocad files, etc.?" and "I want to make this a requirement because it''s going to come up, and we''re going to want to view HTML in moonshine, etc.", the owner, 12-14): (1) A language module is an editor module (the host''s EditorModule/EditorExtension), and works in every program on the host (dittoCODE, moonshine''s editor, dittoCAD). It claims its files as the host''s FileDocumentType does; a module that also implements dittoCODE''s code extension (published as its own artifact on repo.isycat.com: a lexer giving kinds of text, never colours; editing rules; folding; optionally analysis, a default formatter, an outline) gets every code feature of dittoCODE''s editor round it wherever dittoCODE''s editor module runs. A module without it (the plant editor for plant files, dittoCAD''s editor) opens its files in its own editor, in dittoCODE as in its own program. Such a module only ever reaches dittoCODE as a plugin loaded at run time, never as a build dependency: "we do not drag moonshine dependencies into dittoCODE ever though" (12-14); productFree holds. (2) In the host, for every program and module: views of a document with one Source / Split / Preview choice (Live where the view edits; a module may be views only, as an image viewer: "an image viewer should be able to just render an image"); views drawn by the module''s own Compose code, or by its own process into a shared GPU picture shown in the window; the system''s web view (WebView2, WKWebView, WebKitGTK; never a browser of our own); and plugins loaded from the program''s install and home (~/.dittocode/plugins for dittoCODE) in the native exe. A process view forces no text or document model: "if a plugin dev wants to embed doom, our API won''t get in the way?" (12-14). It gets its picture shown at the display''s full frame rate with no copy through the CPU (DXGI shared handle on Windows, dma-buf or Vulkan external memory on Linux, IOSurface on macOS), keys down and up as they happen (held keys, repeats, modifiers), the pointer with raw movement and pointer capture, the wheel, focus in and out, its size and scale; it plays its own sound. Tested by a test view process that animates at the display rate and echoes input, measuring frame pacing and input latency. Process views keep a plugin''s crash or GPU hang out of the program (IDE-83''s rule). (3) A plugin is not a module: it provides modules and other contributions ("a plugin can provide an editor module, it is not an editor module itself", the owner, 12-14); its folder holds a manifest, and either what needs no code in the program (a TextMate grammar, editing rules, programs to run: a language server, a formatter, a view process) or a Kotlin jar run in the JVM part through the module bridge. (4) Every language here becomes its own module on (1), Markdown and Slang first with their views; dittoCODE''s editor names no language (a check fails on one that does, as productFree).'
  accept: 'dittoCODE''s editor names no language (a check in the build). An HTML file opens with Source / Split / Preview in moonshine''s editor as in dittoCODE; a plant file opens in the plant editor inside dittoCODE. Each of Kotlin, Java, Rust, Slang, JSON, YAML, TOML, CSV/TSV and Markdown is its own module and looks and behaves pixel-identical to before. A plugin folder dropped in ~/.dittocode/plugins (grammar + server command, e.g. Go with gopls) colours, shows problems and formats in her installed native exe with no rebuild.'
  progress: '12-14: design in docs/language-modules.md (every code feature dittoCODE has and its interface, the plugin layer, the steps). Step 1 pushed 7b77e65: formatter, analysis and outline come from a LanguageModule per language. Step 2: each language''s editing features in its module (3ae1cd6, 8c4c9e2, b402b88). Step 3: views on the host''s Source / Split / Preview (host 0.23.1/0.23.3; 4a8fb3a, 95aa0cd). Step 4: Markdown its own build module ditto-ide-markdown, programs install their modules (006b1f0, 168b0cd; CI green). Next: Slang''s module.'
- id: IDE-138
  title: Makefiles language module
  area: ide
  status: in-progress
  owner: language modules thread
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-137
  spec: '"we also need module for makefiles, shell scripts, typescript & javascript, c, c++, go" (12-14). A language module on IDE-137''s API: Makefile, GNUmakefile, *.mk; tabs kept; make''s own targets in Go to Symbol. Zero false errors on her projects, as every language here.'
  accept: 'Her installed exe: a Makefiles file of one of her projects (or a known open project where she has none) colours, folds, shows only real problems and formats.'
  progress: '12-15: ditto-ide-makefile: Makefile, makefile, GNUmakefile, *.mk, *.mak by name and extension; VS Code''s make grammar (in the module''s own resources, copied beside the native program); tabs; folds by indentation as VS Code (IndentFolding); its targets in File Structure. Tests and a capture of the editor. Problems and formatting: make has no checker or formatter VS Code ships; none added. Next: her installed exe.'
- id: IDE-139
  title: Shell scripts language module
  area: ide
  status: in-progress
  owner: 'language modules thread (IDE-139..144)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-137
  spec: '"we also need module for makefiles, shell scripts, typescript & javascript, c, c++, go" (12-14). A language module on IDE-137''s API: .sh, .bash, .zsh; bash-language-server and shellcheck problems, shfmt formatter. Zero false errors on her projects, as every language here.'
  accept: 'Her installed exe: a Shell scripts file of one of her projects (or a known open project where she has none) colours, folds, shows only real problems and formats.'
  progress: '12-15: ditto-ide-shell: .sh, .bash, .zsh, .ksh, .fish, the shells'' start-up files (.bashrc, .zshrc, ...) and PKGBUILD, .envrc by extension and name; VS Code''s shellscript grammar (better-shell-syntax) in the module''s own resources; # comments; folds by indentation and #region markers (IndentFolding); its functions in File Structure. Tests. Server and formatter wired (12-15): bash-language-server (where installed, with shellcheck) for every editor feature through ditto.ide.lsp, shfmt told the editor's indent. Not wired yet: settings pages (wait for the host release). Next: her installed exe.'
- id: IDE-140
  title: TypeScript and JavaScript language module
  area: ide
  status: in-progress
  owner: 'language modules thread (IDE-139..144)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-137
  spec: '"we also need module for makefiles, shell scripts, typescript & javascript, c, c++, go" (12-14). A language module on IDE-137''s API: .ts, .tsx, .js, .jsx, .mjs, .cjs; typescript-language-server, the project''s prettier where it has one. Zero false errors on her projects, as every language here.'
  accept: 'Her installed exe: a TypeScript and JavaScript file of one of her projects (or a known open project where she has none) colours, folds, shows only real problems and formats.'
  progress: '12-15: ditto-ide-typescript: .ts, .cts, .mts, .tsx, .js, .es6, .mjs, .cjs, .pac, .jsx and jakefile; VS Code''s TypeScript, TSX, JavaScript and JSX grammars with their JSDoc injections in the module''s own resources; backtick quotes; folds by indentation and // region markers. Tests. Server and formatter wired (12-15): typescript-language-server for every editor feature through ditto.ide.lsp; the project's own prettier (node_modules/.bin, found upward from the file) formats, and says so where the project has none. Not wired yet: settings pages (wait for the host release). Next: her installed exe.'
- id: IDE-141
  title: C language module
  area: ide
  status: in-progress
  owner: 'language modules thread (IDE-139..144)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-137
  spec: '"we also need module for makefiles, shell scripts, typescript & javascript, c, c++, go" (12-14). A language module on IDE-137''s API: .c, .h; clangd with compile_commands.json found as a terminal would, clang-format. Zero false errors on her projects, as every language here.'
  accept: 'Her installed exe: a C file of one of her projects (or a known open project where she has none) colours, folds, shows only real problems and formats.'
  progress: '12-15: ditto-ide-c: .c and .i by extension; VS Code''s C grammar in the module''s own resources; folds as clangd folds (ClangdFolding: brackets, preprocessor branches, comments, #pragma region). .h is C++''s as in VS Code (a header may be either; the C++ grammar reads C), not C''s as this row first said. Tests. Server and formatter wired (12-15): clangd (compile_commands.json found as clangd finds it) through ditto.ide.lsp, clang-format told the file's path so it reads its .clang-format. Not wired yet: settings pages (wait for the host release). Next: her installed exe.'
- id: IDE-142
  title: C++ language module
  area: ide
  status: in-progress
  owner: 'language modules thread (IDE-139..144)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-137
  spec: '"we also need module for makefiles, shell scripts, typescript & javascript, c, c++, go" (12-14). A language module on IDE-137''s API: .cpp, .cc, .cxx, .hpp, .hh, .hxx; clangd, clang-format. Zero false errors on her projects, as every language here.'
  accept: 'Her installed exe: a C++ file of one of her projects (or a known open project where she has none) colours, folds, shows only real problems and formats.'
  progress: '12-15: ditto-ide-cpp: .cpp, .cc, .cxx, .hpp, .hh, .hxx, .h and the rest of VS Code''s C++ extensions; VS Code''s C++ grammar in the module''s own resources; folds as clangd folds (ClangdFolding). Tests. Server and formatter wired (12-15): clangd through ditto.ide.lsp, clang-format told the file's path. Not wired yet: settings pages (wait for the host release). Next: her installed exe.'
- id: IDE-143
  title: Go language module
  area: ide
  status: in-progress
  owner: 'language modules thread (IDE-139..144)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-137
  spec: '"we also need module for makefiles, shell scripts, typescript & javascript, c, c++, go" (12-14). A language module on IDE-137''s API: .go, go.mod; gopls, gofmt. Zero false errors on her projects, as every language here.'
  accept: 'Her installed exe: a Go file of one of her projects (or a known open project where she has none) colours, folds, shows only real problems and formats.'
  progress: '12-15: ditto-ide-go: .go by extension; VS Code''s Go grammar in the module''s own resources; // and /* */ comments, tabs as gofmt writes them, folds by indentation and // region markers (IndentFolding). Tests. go.mod and go.work are matched as Go (comments and blocks read as the grammar can; VS Code has a language of its own for them).Server and formatter wired (12-15): gopls through ditto.ide.lsp (go.mod and go.work with their own ids), gofmt for Go files. Not wired yet: settings pages (wait for the host release). Next: her installed exe.'
- id: IDE-144
  title: Java language module
  area: ide
  status: in-progress
  owner: 'language modules thread (IDE-139..144)'
  priority: P1
  difficulty: 3
  model: sonnet
  deps: IDE-137
  spec: 'The project goal names Java; today a .java file opens as plain text. A language module on IDE-137''s API: .java; colours, problems and usages from the Kotlin analysis'' Java side (it reads Java already), a formatter. Zero false errors on her projects, as every language here.'
  accept: 'Her installed exe: a Java file of one of her projects (or a known open project where she has none) colours, folds, shows only real problems and formats.'
  progress: '12-15: ditto-ide-java: .java, .jav by extension; VS Code''s Java grammar in the module''s own resources; folds by indentation and // region and // <editor-fold> markers. Tests. Problems, usages and the formatter come with the language-server-backed module kind and the Kotlin analysis'' Java side (other language modules thread), not wired here. Next: her installed exe.'
- id: IDE-147
  title: Double-click time comes from the system, in every window of the host
  area: host
  status: done
  owner: 'title bar double-click thread (12-14)'
  priority: P1
  difficulty: 3
  model: opus
  spec: 'Her Windows double-click time is 550 ms; the host uses Compose''s fixed 300 ms (ViewConfiguration.doubleTapTimeoutMillis), so her real double clicks between 300 and 550 ms are lost on the title bar and everywhere a double click is read (FilePicker, tabs). Read the time from each system (Windows GetDoubleClickTime, macOS NSEvent.doubleClickInterval, Linux the desktop setting, the JVM awt.multiClickInterval) behind one seam per system, and give it to every window through its ViewConfiguration. Platform seam listed in platform-code.txt.'
  accept: 'Her installed exe: a double click 400-500 ms apart maximises the window; changing the Windows double-click time changes it at once; Linux and macOS halves compiled in CI.'
  progress: '12-14: pushed: host a2fdfea (Windows GetDoubleClickTime, macOS NSEvent.doubleClickInterval, JVM awt.multiClickInterval; Linux native 400 ms default, browser 500; every window reads it through its ViewConfiguration; host CI green on Windows, Linux, macOS). Host 0.23.2 in the dittoCODE catalog. Not yet built: the Windows check on her PC waits for her to finish CS2. Linux native reads the desktop's setting (GNOME gsettings, KDE kdeglobals, GTK settings.ini; 400 ms where none), once per start (host c4ede25, in 0.23.2, host CI green; the Linux read is checked by its parser's unit tests only, not on a desktop). Catalog raised to 0.23.2. Built: installed 12-15 09:46 (31ef9dd8): a 450 ms double click maximises, which the previous exe did not do. The macOS and Linux reads have not run on those systems.'
- id: IDE-136
  title: Double-clicking the title bar maximises or restores the window, in the native exe
  area: host
  status: done
  owner: 'title bar double-click thread (12-14)'
  priority: P1
  difficulty: 2
  model: opus
  spec: '"you need to fix the fact that double clicking the title bar now does nothing: idk if its a host failure or dittocode but it needs fixing and that behavior should come from host" (12-14). Installed native ditto-ide.exe: a double-click on the tab bar''s empty part does nothing. The gesture is host code (toolkit-widgets WindowTabBar windowMoves, Win32TitleBar.toggleMaximised), shared by every program; the fix goes there. Test the cause before reporting it.'
  accept: 'Her installed exe, checked on a private desktop with a scratch home: a double-click on the empty tab bar maximises the window, a second puts it back; the maximise button and dragging the bar still work.'
  progress: '12-14: cause tested: Windows ignores the posted SC_MAXIMIZE while the second press still holds the mouse capture. Host e703fe5 waits for WM_CAPTURECHANGED, then maximises or restores; host 0.20.2. Built: installed 17:03 her time (dittoCODE 3ff84a68, exe of d0d07e35 with 7aca726); on a private desktop with a scratch home, posted clicks: double click maximises and restores in 5 of 6 starts, the maximise button 4 of 4. The one failing start (first, 120 ms gap) is unexplained and did not repeat in 5 more runs. Dragging the bar is unchanged and not checked (needs real mouse input). 12-14 follow-up, cause of the failed start tested from her PC logs: the test''s two clicks were 375 ms apart and Compose''s fixed 300 ms double-tap limit rejected them; 80 double clicks at 150-179 ms all passed. Also found by reading and tested with a failing-first unit test: the bar''s last-click sentinel was 0, a real time on a native window''s clock (host e480ede). Host 0.23.1 (published, includes e480ede) is in the catalog (12-14 18:05 UTC); built: installed 12-15 09:46 her time (dittoCODE 31ef9dd8, exe of 4029ff21); on a private desktop, her Windows double-click time 550 ms: gaps of 150 ms and 450 ms maximise and restore, 5 of 5 starts each; the maximise button 10 of 10. Dragging the bar still not checked (real mouse). 12-15: drag fix host c88d20a (the release the move loop swallows is given to the window, so the first double click after a drag works), served in host 0.26.2; dittoCODE catalog raised to 0.26.2. Pushed, not yet built or checked in her installed exe: not done until it is. 12-15 12:44 installed 14bef2e2 (host 0.26.2): double click without a drag works; the first double click after a drag is NOT proven (needs a real drag on a visible desktop; the private desktop refuses GetCursorPos). Stays open.'
- id: IDE-135
  title: Dragging or hovering a pane splitter shows the pointer finger, not the resize arrows
  area: host
  status: done
  owner: 'resize cursor thread (12-14)'
  priority: P1
  difficulty: 2
  model: sonnet
  spec: '"resizing panes gives a pointer finger cursor" (12-14); "Fix it after 1pm". Installed native ditto-ide.exe: a splitter shows the hand cursor instead of the horizontal or vertical double arrow. Likely the native frame''s cursor mapping or the splitter widget in the host (toolkit-ui host/PointerShapes.kt, toolkit-widgets); fix in the host so every program gets it, unless the cause is in dittoCODE. Test the cause before reporting it.'
  accept: 'Her installed exe: hovering and dragging a splitter shows the resize arrows (left-right on a vertical splitter, up-down on a horizontal one), checked on a private desktop with a scratch home.'
  progress: '12-14: cause found: the native widgets used the hand (InWindow), and the Windows and Linux windows mapped no size cursors. Host 53859e3 (widgets) and compose-native revision 9 (6db8814, window; revision 8 lacked the mapping, which made the first check on her PC fail: arrow, not arrows), published in host 0.22.1. dittoCODE catalog bump to 0.22.1 not pushed yet: she is playing CS2, a push builds on her PC. Then: install, read the cursor over the file tree splitter on a private desktop. Not tested yet. Built: installed 4029ff2 on her PC 12-15 09:41 (contains e69aea8, host 0.26.0), checked on a private desktop with a scratch home: the left-right resize pointer (SIZEWE) over the file tree splitter and during a 150 px drag; the drag moves it. Posted mouse messages, not a real mouse. The up-down pointer is untested: dittoCODE has no horizontal splitter.'
- id: IDE-134
  title: The line marking the tab in front lies on its left edge, and the home tab is narrower
  area: host
  status: done
  owner: 'tab edge thread (12-14)'
  priority: P1
  difficulty: 1
  model: opus
  spec: '"Our host selected tab highlight must be changed like this, with the colored line against the left edge, so as to not waste space. This also allows us to narrow the home icon, also in host code" (12-14, with dittoCAD mock-ups). In the host''s shared tab bar (toolkit-widgets TabBar), so every program on the host takes it.'
  accept: 'Her installed exe: the accent line runs up the left edge of the tab in front and round its top corner; the home tab is its icon with even space either side; nothing else in the window changes.'
  progress: '12-14: host 2f44cd5 (home tab 56 to 38 dp, document icon 12 dp from the edge, was 21; host picture test differs only in the tab row). Host 0.19.4, dittoCODE db517a6. Built: installed on her PC 12-14 02:31 (exe db517a60), checked on a private desktop with a scratch home: line on the left edge round the corner, home tab 58 px at 150% (38.7 dp), icon centred. 12-14 01:50Z she rejected the line bending round the corner ("a fat candy cane"): a straight line cut off by the corner instead, host b59e4da, published 0.20.1, raised here. Built: installed on her PC 12-14 13:54 her time (exe 9a72b5ab), checked zoomed in on a private desktop: a straight 3 px bar (150%), top cut at a slant by the corner, no accent along the top.'
- id: IDE-133
  title: The splash and the window come sooner, cold starts above all
  area: ide
  status: done
  owner: 'splash thread (12-13)'
  priority: P0
  difficulty: 4
  model: opus
  spec: '"we still need to improve splash screen time further" (12-13). dittoCODE is to be fast enough to replace Notepad for .txt and to open .md files: timed as opening a .txt or .md, cold (after a reboot, or after a game pushed it out of memory) above all. Measured without admin on her PC: a file''s cached pages and image go when it is opened uncached (random page reads 1 µs before, 97 µs after); starts on a private desktop, timed from just before CreateProcess by the windows'' shows; a sampling profiler (stack samples of the program''s threads, its DLL''s own symbols) where ETW needs admin. e927ac1, .md, warm: splash 17-40 ms, window 220-320 ms, first frame ~370 ms; cold: splash 21-240 ms, first frame 600-1000 ms. Profile: OpenGL''s start (ChoosePixelFormat loading and checking NVIDIA''s driver, the first wglMakeCurrent) is 45-50% of the time before the first frame, cold and warm, and waits on nothing of the program''s.'
  accept: 'Her installed exe opening a .md and a .txt from Explorer: first frame sooner warm and cold than the numbers above, each step measured before and after on her PC.'
  progress: '12-13: splash 12-16 ms after the process starts warm, 42-54 ms for a new exe whose file is not in memory: the wait is the window. Tried and dropped (no gain, measured): OpenGL started on a thread of its own at the top of main (197 -> 221 ms), the first frame composed while the driver starts (294 vs 293 ms); the driver holds the loader lock as it loads its libraries, and the main thread waits on it. Not the cause: Defender (75 ms for a new exe, once), the exe''s size. Done: compose-native revision 8 (host 0fb0357): the driver starts on a thread of its own, the window''s first frames are drawn on the CPU and painted with GDI until it is ready (she OKed CPU frames differing by up to 11/255 on text edges for ~150 ms). A/B on her PC, first frame: 236-258 -> 126-129 ms warm, 247 -> 133 ms cold. Host doc: docs/window-start.md. 12-14: installed 8ca199d (host 0.19.3) and checked on her PC against 1c8fc6e, first frame (medians): .md warm 451 -> 182 ms (busy PC), .md cold 307 -> 144 ms, .txt cold 272 -> 154 ms; splash 17-19 ms; no blank frame in the captured starts.'
- id: IDE-132
  title: Every process dittoCODE starts ends with it, however it ends
  area: ide
  status: in-progress
  owner: 'native start thread (12-12)'
  priority: P0
  difficulty: 3
  model: opus
  spec: '"ensure we never ever leak processes" (12-12). Measured 12-12: the JVM program killed left 3 Gradle daemons (and cmd, conhost); the native program left its Gradle daemon even after a normal quit. Host 0.17.2 (toolkit.shell.OwnProcesses, first in both mains): on Windows a job object the program puts itself in (kill on close), so the system ends everything it started, a crash or a kill included; what Outside opens for her (browser, file manager, her programs) breaks away and runs on. Linux and macOS stop their processes as the program ends; a killed program''s are not stopped there yet.'
  accept: 'In her installed exes, both programs killed with Gradle daemons running leave no process of theirs; what she opened from them runs on. Linux and macOS: the same for a killed program, by test.'
  progress: '12-12: host 0dda505 and 1f41593 (0.17.2; OwnProcessesTest kills a program that started a daemon the way Gradle does, and fails without it). Checked on builds of this commit: the JVM program killed ended its 2 Gradle daemons, cmd and conhost; the native program killed ended its daemon. Installed 3f09616 on her PC (23:17) and checked there: ditto-ide.exe and ditto-ide-native.exe, each killed with a Gradle daemon running, left no process. 12-13: Linux and macOS (host 0.17.3, 05c3c2b to 3088148): the program leads its own process group, which toolkit-keeper ends whole once the program has ended, with what it saw it start; the person''s programs start in a session of their own, by the keeper; Linux''s launcher''s app ends with the launcher. OwnProcessesTest kills a program on all three systems (CI green). The native Linux package carries toolkit-keeper beside the program. Installed 9834767 on her PC (12-13 00:48) and checked there: ditto-ide.exe and ditto-ide-native.exe, each killed with a Gradle daemon running, left no process. Open: the Linux and macOS packages run on a real machine (none at hand; covered by CI''s kill test).'
- id: IDE-166
  title: A 100 000-deep JSON file takes 30 s of CPU after it opens
  area: ide
  status: open
  priority: P2
  difficulty: 2
  model: opus
  spec: 'Found 12-15 checking IDE-131 in her installed exe b04da0e1: a one-line 100 000-deep JSON file opened, then used about 32 s of CPU in its first 23 s before going idle (a one-line 100 000-deep YAML file: 11.9 s). JsonChecks, JsonFolding and the outline each take under 100 ms on the JVM at that depth, so the time is elsewhere (the line''s colouring, bracket pairs or another pass over a 200 000-character line). Measure before changing anything.'
  accept: 'The same file in her installed exe is idle within 2 s of opening; typing in it stays responsive meanwhile.'
  progress: '12-15: row added.'
- id: IDE-131
  title: Deep YAML nesting crashes the native program on Windows
  area: ide
  status: built
  priority: P1
  difficulty: 2
  model: opus
  spec: 'YamlNativeTest.nestingDeeperThanTheStackHoldsIsAProblemNotACrash ends the mingwX64 test process (found 12-12 at 89337da; CI runs the native tests on Linux only, where it passes). Natively on Windows a stack overflow is not caught as on Linux: the YAML checks and formatter must not recurse past the stack there.'
  accept: ':ditto-ide:mingwX64Test passes; a 100 000-deep YAML file opened in the native program shows the problem, no crash.'
  progress: '12-15: CI''s Windows native job ran it and the test process ended: the native nesting limit was 128 levels at about 10 KB of stack each, over Windows'' 1 MB main thread; lowered to 64 (c9cdf01). On her PC (94638c2): passes, but the 100 000-deep test took 67 s natively (61.5 s CPU). Cause tested on the JVM: the YAML lexer copied the rest of the line at every token and searched it again for its end, quadratic on a long line (100 000 levels: checks 3.7 s, format 3.9 s). Fixed: the line is read in place and its end found once (checks 66 ms, format 61 ms). On her PC (f100bb8): YamlNativeTest passes, the deep test 2.4 s (was 81 s), 2.9 s CPU for both tests (was 61.5 s). Her installed exe (cb14a25f) still ended opening a 100 000-deep YAML or JSON file (stack overflow in ditto-ide.dll; 10 000-deep YAML after 8 s and 3.7 GB): the fold regions'' readers recursed once a level (found on the JVM on a 256 KB stack: JsonFolding, YAML''s IntelliJ-port parser, and File Structure''s JSON outline). Fixed: JSON''s folds and outline read with a stack of their own (any depth); YAML''s parser reads 1000 levels at most (YamlParser.MAX_NESTING, as JSON''s checks), past that no folds. Tests: DeepNestingTest (JVM, small stack) and DeepNestingNativeTest. Built: her installed exe b04da0e1 (12-15 13:24, contains b247716) opened 100 000-deep YAML (one line, and a bracket a line), 100 000-deep JSON, 10 000- and 3 000-deep YAML for 25 s each: no crash, exit 0, peak 525 to 701 MB (10 000-deep YAML was 3.7 GB and a crash). Not seen: the window''s problem (the runs take no picture); the checks'' problems are in YamlNativeTest. Slow JSON open split to IDE-166.'
- id: IDE-130
  title: A fresh build of the installable exes is fast
  area: packaging
  status: in-progress
  priority: P0
  difficulty: 4
  model: opus
  deps: none
  files: ditto-ide-program/build.gradle.kts, ditto-ide-program-library/build.gradle.kts, build.gradle.kts, ditto-ide/build.gradle.kts
  spec: 'ella 12-11: "A FRESH BUILD SHOULD NOT TAKE 10 FUCKING MINUTES"; reuse (build cache, kept outputs) is not the answer, the clean build itself must be fast. The install build is :ditto-ide-app:singleIde and :ditto-ide-app:singleIdeNative, run on her PC at 50% CPU.'
  accept: 'A clean worktree build of both exes on her PC (no build cache, 50% CPU job), measured per task before and after each change; every cut keeps the program as fast (native start and CPU time measured).'
  progress: '12-11 measured on her PC, 511e43e, clean worktree, --no-build-cache, 50% CPU job: 11 m 13 s. Critical path: the native DLL''s release link (:ditto-ide-program-library:linkReleaseSharedMingwX64) 8.3 min, alone 6.4 min: Kotlin/Native lowering ~1.7 min, LLVM module O3 116 s, LLVM LTO O3 74 s, machine code 81 s (one core each; -Xbackend-threads=0 no change). Before the link: Gradle start and buildSrc 31 s, configuration 20 s, compiles 125 s. JVM exe done at 7 min, in parallel. Tried, no gain over noise (6 to 7 min links, noise about 30 s): module O2, lto-pre-link<O3>, smallBinary (-Oz), release binary caches (option unknown in 2.3.20). Landed here: 7440016 LLVM optimises the whole program once, in its LTO pipeline (module passes globaldce): link 384 -> 259 s alone, DLL 31.2 MB (was 31.8), CPU of 10 starts drawing README.md 1.83 vs 1.87 s and docs/backlog.md 5.85 vs 5.78 s (same); clean build 7 m 41 s. 8265e76 no buildSrc (it held a copy of the host''s ProductFree and the Slang toolchain): configuration-only run 32 -> 17 s. Pushed 7a8b6e2 (CI green, run 48862454895), installed on her PC 20:58 (watcher record), the installed ditto-ide-native.exe started on a private desktop: first frame 206 to 286 ms over 4 starts. Same conditions, back to back at 21:00-21:20 (quieter PC than the 19:25 run): e146c10 (before) 6 m 43 s, link 308 s; 7a8b6e2 (after) 5 m 45 s, link 248 s. The 11 m 13 s at 19:25 ran beside other projects'' builds. Left on the critical path: the link (Kotlin/Native lowering ~100 s, LLVM LTO ~80 s, machine code ~80 s, each on one core) and ~70 s of start, configuration and native compiles before it.'
- id: IDE-125
  title: 'Markdown: an HTML table whose cells hold Markdown is drawn as GitHub draws it'
  area: ide
  status: built (511e43e, installed 12-11 19:33 her time)
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  spec: 'ella 12-11 ("markdown renderer needs SO much work still", her picture beside GitHub''s of a README section): a <table> of <tr>/<th>/<td> HTML blocks with fenced code between them (two versions of one change side by side) was drawn as code blocks one under another, no table, head or lines. GitHub reads the HTML blocks and the blocks between as one table: head cells semibold and centred, cells padded 6 by 13 px, a 1 px line round each, cells centred in their rows, columns as wide as their content (a code block never wraps), and the table scrolls sideways where it is wider than the page (display: block; width: max-content; max-width: 100%; overflow: auto).'
  accept: 'Beside GitHub''s HTML for the README in github-markdown-css 5.9.0 drawn by Chromium at the same width (1000 and 700 px): the same columns, rows and lines to the pixel; at 700 px the table scrolls; in the live view the code in a cell is edited where it stands and the HTML shows as its source while the caret is in it (HtmlTablesTest, MarkdownLiveTest.anHtmlTablesCodeIsEditedInPlaceAndItsHtmlShowsAsSource).'
  progress: '12-11: pushed 38875b8. Beside GitHub''s HTML for the README in github-markdown-css 5.9.0, Chromium, 1000 px: column and row lines on the same pixels (HTML table bottom 1 px off); at 700 px it scrolls sideways as GitHub''s. Pictures /mnt/project-files/dittocode/markdown-github/. Built: her installed exe (511e43e) drew the compost README off-screen with both tables and their pictures in place.'
  landed: 38875b8
- id: IDE-126
  title: 'Markdown: a table of pictures fills the page as GitHub''s does'
  area: ide
  status: built (511e43e, installed 12-11 19:33 her time)
  priority: P1
  difficulty: 2
  model: opus
  deps: none
  spec: 'ella 12-11, same picture: a Markdown table whose cells hold pictures (bold text then a picture) drew tiny pictures in narrow columns; GitHub''s columns grow to the pictures'' own widths (max-width: 100% pictures take none of a column''s least width) and fill the page. Also: a picture stands on the line''s baseline as a browser''s does, its line reaching below it by the text''s descent; and a picture is as many CSS pixels as it has pixels at every display scale (it was one device pixel each, so smaller on her 150% screen).'
  accept: 'The README''s picture table beside GitHub''s at 1000 px: same column widths, same picture sizes, same row heights.'
  progress: '12-11: pushed 0b7309f (column sizing by pictures in 38875b8). Beside GitHub''s at 1000 px: column lines and row lines on the same pixels. Built: her installed exe (511e43e) drew the compost README off-screen with both tables and their pictures in place.'
  landed: 0b7309f
- id: IDE-127
  title: 'Markdown: code blocks carry GitHub''s copy button'
  area: ide
  status: built (511e43e, installed 12-11 19:33 her time)
  priority: P1
  difficulty: 2
  model: opus
  deps: none
  spec: 'ella 12-11, same picture: GitHub draws a copy button at a code block''s top right (the copy octicon, 16 px, 16 px in from the top and right, muted colour; a check after copying); a block with one is at least 52 px tall.'
  accept: 'Beside GitHub''s: the icon at the same place and size; a click puts the block''s code on the clipboard (test), in the preview and the live view.'
  progress: '12-11: pushed 11aa127. Icon on GitHub''s pixels beside its HTML; MarkdownLiveTest: a click copies the code, caret unmoved. Built: her installed exe (511e43e) drew the compost README off-screen with both tables and their pictures in place.'
  landed: 11aa127
- id: IDE-128
  title: 'Markdown: links underlined as GitHub underlines them'
  area: ide
  status: built (511e43e, installed 12-11 19:33 her time)
  priority: P1
  difficulty: 2
  model: opus
  deps: none
  spec: 'ella 12-11, same picture: GitHub underlines every link in its colour, 0.2rem below the baseline (text-underline-offset: .2rem); dittoCODE underlined them only under the pointer.'
  accept: 'Beside GitHub''s at 1000 px: each link''s underline on the same pixel rows.'
  progress: '12-11: pushed 791cbaa. Underline on the same pixel row as Chromium''s under GitHub''s HTML at 1000 px. Ctrl over a link in the live view no longer draws a second line (the hand remains). Built: her installed exe (511e43e) drew the compost README off-screen with both tables and their pictures in place.'
  landed: 791cbaa
- id: IDE-129
  title: dittoCODE's own colours over the host's theme base, on every surface
  area: ide
  status: built (541bb48, installed 12-12 20:16 her time)
  priority: P1
  difficulty: 2
  model: opus
  deps: host 0.17.0 (156a729: theme base 80a5830, EditorProgram.colors, native bar icon)
  spec: 'ella 12-11: the host repainted its blue over every window, menu, popup and dialog; it is fixed on host dev (the theme is a base that keeps a program''s colours). Move dittoCODE onto the newest published host, put its own theme, colours and icon on the base, check every surface (title bar, menus, popups, dialogs, settings) for host blue or moonshine colours, and add a test that fails where a host default colour shows where dittoCODE sets its own. dittoCODE''s own colours: its logo purple (#9085E9) for the accent family, the base''s greys kept (decision card 12-11, recommended option).'
  accept: 'IdeColoursTest: the start page, the window with code, its menu, quick search, Find in Files, the save prompt and every Preferences page show none of the base''s accent, strong accent, selection or focus colours, and the same surfaces in the base do; native bar shows the dittoCODE mark; checked in her installed exe.'
  progress: '12-12: host commits landed on host dev and host 0.17.0 published from 156a729 (all 107 artifacts checked on repo.isycat.com); dittoCODE raised to it (a65f517) and IDE-129 pushed (7956af1). IdeColoursTest passes. CI green. Built: her PC installed 541bb48 at 20:16; that build''s off-screen smoke picture on her PC shows the file tree''s selection and the tab mark in dittoCODE''s purple, no host blue.'
  built: '541bb48, D:\w\dittoCODE-install, 12-12 20:16 her time; smoke picture checked'
  landed: 7956af1
- id: IDE-113
  title: A Kotlin script of a definition on its project's classpath (.dota.xml.kts) resolves
  area: ide
  status: done (c75cd79, installed 12-11 08:30)
  priority: P0
  difficulty: 3
  model: opus
  spec: 'Her 12-11: "we have to support .dota.xml.kts by inferring and loading the DSL from gradle". ktox-panorama puts com.isycat.ktox:dota-panorama-layout-dsl on the panorama project''s compileOnly; its jar names the template DotaPanoramaScript in META-INF/kotlin/script/templates (fileExtension dota.xml.kts). The IDE knew only Gradle''s script definitions, and --check-resolution walked only .kt and .gradle.kts: the scripts in src/main/layout were analysed by no definition and never counted.'
  accept: '--check-resolution of roshandatingsim, pocket2 and ktox-dota-example counts their .dota.xml.kts files, 0 errors, on her installed exe.'
  notes: 'Fix: a script (.kts, not .gradle.kts) in no set''s code is analysed with the main JVM set of its project (the deepest whose directory holds it) whose classpath carries a template; the definitions are read from that classpath as kotlinc finds them (META-INF/kotlin/script/templates), the loader closed once made. The check walks every .kts. Test: GradleBuildsTest.aScriptOfADefinitionOnItsProjectsClasspathResolves (a Java template in a jar; "Unresolved reference ''panel''" before the definition was read, 0 after). Dev build on her PC 12-11: rosh 96 files (3 scripts), pocket2 632 (2), ktox-dota-example 46, 0 errors each.'
- id: IDE-114
  title: A project with settings of its own that the build around it includes is that build's project
  area: ide
  status: done (c75cd79, installed 12-11 08:30)
  priority: P0
  difficulty: 2
  model: opus
  spec: 'Check 12-11 (dev build, her PC): ktox 22242 errors in 58 files, all of ktox-core; ktox-dota 495 false errors in 24 files of ktox-dota-lib. Both directories have a settings.gradle.kts and are also projects of the outer build (include("ktox-core")). The IDE took the nearest settings as the build: their own builds, which fail alone ("Gradle could not read ktox-core"), so nothing resolved.'
  accept: '--check-resolution of D:\w\ktox and D:\w\ktox-dota: no build failure for those directories and 0 errors in their files (true errors from uncommitted ktox work aside), on her installed exe.'
  notes: 'Fix: a build root whose enclosing build lists it as a project (a build script Gradle compiles, or source sets there; not an included build or buildSrc) is that build''s, as a terminal in the outer directory builds it; an enclosing build not read yet holds it until read. Test: GradleBuildsTest.aProjectWithSettingsOfItsOwnIsTheOuterBuildsWhereThatIncludesIt.'
- id: IDE-115
  title: An applied script plugin (apply(from = "gradle/x.gradle.kts")) is analysed as Gradle compiles it
  area: ide
  status: done (c75cd79, installed 12-11 08:30)
  priority: P0
  difficulty: 2
  model: opus
  spec: 'Check 12-11: ktox/gradle/ktox-v8.gradle.kts, ktox-zig.gradle.kts and ktox-conformance-ledger.gradle.kts are scripts of no project in the model, so --check-resolution skips them and the editor analyses them without the Kotlin DSL''s classpath.'
  accept: 'The three files counted by --check-resolution of D:\w\ktox with 0 errors, on her installed exe.'
  notes: 'Fix: after the build''s scripts are read, a .gradle.kts under the build root that is no build, settings or init script and not one Gradle listed (not under src, buildSrc, made directories or a nested build that is no project) is asked for once more by the Kotlin DSL model''s explicit scripts property, as Gradle compiles a script plugin. Model format 13 so kept models are read again. Test: GradleBuildsTest.aScriptPluginABuildScriptAppliesResolves. Installed exe c75cd79 12-11: ktox 2336 files, 0 errors (the three counted).'


- id: IDE-96
  title: Opening a build with Kotlin/Native targets shows no false Gradle error
  area: ide
  status: done
  commit: 9c136b4
  built: 'installed 1c5617c5, 12-10 18:39:30 (her PC), exe 18:38:16'
  owner: dittoCODE thread "Fix false Gradle error on opening dittoCODE" (12-10)
  priority: P0
  difficulty: 2
  model: opus
  spec: 'Pipeline check 12-10, her exe 2b5e3eef: opening the dittoCODE directory shows a Gradle error over the editor about :ditto-commonmark. Zero false errors: read the build as a terminal would.'
  accept: 'No unresolved-configuration failure for a build with native targets (this repository, the multiplatform fixture with linuxX64); her installed exe opens dittoCODE with no Gradle error.'
  notes: 'Cause (tested): the IDE model reads each native compilation''s compile task libraries, which hold the Kotlin/Native distribution''s, mapped from downloadKotlinNativeDistribution''s output; Gradle refuses that before the task ran ("Querying the mapped value of task ... nativeDirectoryLocation before ... has completed is not supported"). Every native compilation of all four KMP modules failed so. Fix: a native compilation''s libraries beyond its configuration are read from its cinterop tasks (its own and its associated compilations''); the distribution''s stay the target line''s. Running the download task at open was tried and rejected: it downloads LLVM and sysroots (about 1 GB) on first open. GradleBuildsTest.aMultiplatformBuildResolvesEveryFile now has a linuxX64 target and asserts no unresolved configuration: fails before the fix, passes after. Her PC 12-10: installed exe 1c5617c5 --check-resolution D:\w\dittoCODE (no window, 153 s, Gradle read 43.8 s): no unresolved configuration, no downloadKotlinNativeDistribution error; ditto-commonmark''s files 0 errors.'
- id: IDE-97
  title: ditto-ide's jvmTest sees ditto-ide's internal code, with no false errors
  area: ide
  status: done
  commit: 0e97ee2
  built: 'installed ce62db8b, 12-10 19:34:39 (her PC)'
  ci: 'build.yml 48609988432 green'
  owner: dittoCODE thread "Fix false Gradle error on opening dittoCODE" (12-10)
  priority: P0
  difficulty: 2
  model: opus
  spec: 'Found 12-10 by IDE-96''s check on her PC (exe 1c5617c5, --check-resolution D:\w\dittoCODE): 44 files of ditto-ide/src/jvmTest, 531 errors, almost all INVISIBLE_REFERENCE (the tests are not given the internals of ditto-ide''s main since it became multiplatform, dfecbeb); TableInputTest.kt also 5 UNRESOLVED_REFERENCE (line 20 setComposingText). Gradle compiles them, so these are false errors.'
  accept: '--check-resolution of the dittoCODE directory: 0 errors in ditto-ide/src/jvmTest, on her installed exe.'
  notes: 'Cause (tested): ditto-ide''s jvmTest uses ditto-ide-testing, which uses ditto-ide''s main; the analysis made the modules of jvmTest''s commonTest first, reached main through ditto-ide-testing as a plain dependency, and kept that module when main came again as the friend, so main''s internals were hidden. Fix: a set''s friends are its friends however they are first met (KotlinColouring.gradleModules). The multiplatform fixture''s core jvmTest now uses :lib (which uses core): INVISIBLE_REFERENCE before the fix, 0 after. Cloud --check-resolution of dittoCODE: 580 errors to 49 (jvmTest 0; the rest IDE-98). TableInputTest''s setComposingText errors went with them. Her PC 12-10: exe ce62db8b --check-resolution D:\w\dittoCODE: 445 files, 0 errors.'
- id: IDE-98
  title: Code in a directory added to a native target's compilation sees that target's cinterop bindings
  area: ide
  status: done
  commit: ce62db8
  built: 'installed ce62db8b, 12-10 19:34:39 (her PC)'
  owner: dittoCODE thread "Fix false Gradle error on opening dittoCODE" (12-10)
  priority: P0
  difficulty: 2
  model: opus
  spec: 'Found 12-10 by IDE-96''s check on her PC: ditto-ide-oniguruma/src/onigurumaNative/kotlin/ditto/ide/textmate/Oniguruma.native.kt, 48 errors from "Unresolved reference ''onig''" (lines 3-5). The directory is added to each native target''s main; the model now gives the cinterop klib (9c136b4) but the file is not analysed with it (the klib may be missing until built, or the directory not matched to the compilation).'
  accept: '--check-resolution of the dittoCODE directory: 0 errors in Oniguruma.native.kt, on her installed exe.'
  notes: 'Cause (tested): the 49 errors left after IDE-97 are code compiled against files a build task makes, absent in a checkout not yet built: Oniguruma.kt against onigurumaMachine''s classes (built in the cloud, its error went), Oniguruma.native.kt against its cinterop klib. Fix (coordinator approved 12-10, terminal-like): the model names each file of an analysed compilation''s classpath that a task of the project makes and that is not its code''s classes or jars (make lines, from the classpath collections'' build dependencies: no module named); after a read (or on open where any is missing) GradleBuilds runs those tasks on a thread of its own, after the start, in a low-priority Gradle daemon (org.gradle.priority=low: nice 10) on half the cores, with --continue; the files compiled against them wait as resolving, then are analysed again (a new environment per make). A directory given to several native targets'' sets is read as the host target''s. Fixture app compiled against a Sync task''s output: unresolved before, 0 after. Cloud check of dittoCODE: onigurumaMachine made, Oniguruma.kt 0; the cinterop fails here only on download.jetbrains.com (blocked), shown as the build''s failure. Left: her PC (cinterop made, Oniguruma.native.kt 0, added time warm). Her PC 12-10, exe ce62db8b on D:\w\dittoCODE: cold (cinterop not made) Gradle read 169.7 s (IDE-96''s read 43.8 s; other sessions'' builds ran meanwhile), cinterop and generated classes made, 445 files 0 errors; warm read 23.8 s, 0 errors.'
- id: IDE-99
  title: Publishing is all or nothing
  area: ide
  status: in-progress
  owner: this project
  priority: P0
  difficulty: 2
  model: sonnet
  files: .github/workflows/publish.yml, build.gradle.kts, scripts/publication-check.py, scripts/published-artifacts.txt
  spec: 'ella 12-11: "That can NEVER happen". The 0.7.0 publish uploaded ditto-ide but not ditto-ide-module (native targets built empty) and the repository refuses the version a second time. Every artifact and variant of every system is built into a local stage and checked before any upload (promised list, files named by each .module present, non-empty, archives with content, version not yet on the repository); after the upload every artifact''s maven-metadata.xml must list the version and every file must be served byte for byte as staged. Same in the editor module host.'
  accept: 'A dry-run dispatch builds and checks the stage and uploads nothing; a publish that misses any artifact fails before the first upload; after a publish each artifact is verified on repo.isycat.com.'
- id: IDE-95
  title: Publish ditto-ide-module 0.7.0 on editor module host 0.12.0
  area: ide
  status: done
  owner: this project
  priority: P1
  difficulty: 1
  model: sonnet
  risk: Host 0.12.0 changed KeyDeclaration (key scopes); dittoCODE's positional calls stay valid, CI proves it.
  deps: host 0.12.0 (published)
  files: gradle/libs.versions.toml
  spec: 'Moonshine needs a ditto-ide built on host 0.12.0: ditto-ide 0.6.0 fails 157 moonshine tests there. Raise the catalog to 0.12.0, CI green, publish 0.7.0 only after the exe from that commit (or later) is installed on her PC, then tell moonshine.'
  accept: 'repo.isycat.com serves com.isycat:ditto-ide, ditto-ide-module and ditto-ide-native 0.7.0 built from a commit whose exe is installed on her PC.'
  progress: '12-10: 0.7.0 failed partial, 0.7.1 lacked the test fixtures (moved to ditto-ide-test-fixtures, efc175b) and the classifier on ditto-ide (37a04bb), both fixed in 0.7.2. 12-10: catalog raised to 0.12.0 (10b23df), 2 local commits of the aborted host move brought over (114b376, af9dc6e), publish.yml publishes from one macOS job (1e11fc6, CI green, exe 1e11fc66 installed on her PC 18:33). Publish run 48605776829 FAILED at :ditto-ide:generateMetadataFileForLinuxX64Publication: ditto-ide declares linuxX64, mingwX64 and macosArm64 but has no commonMain sources, so compileKotlinLinuxX64 and linuxX64Klib are NO-SOURCE and no klib exists. Left on repo.isycat.com from that run: ditto-ide, ditto-ide-native, ditto-ide-textmate and ditto-ide-oniguruma 0.7.0 (partial); ditto-ide-module stays 0.6.0. Next: ditto-ide needs common code (IDE-NATIVE-START), then publish again.'
  landed: '10b23df (host 0.12.0 catalog), 114b376, af9dc6e, 1e11fc6 (publish.yml: one macOS job); host later raised to 0.13.0 (e5a65c8)'
  built: 'published 0.7.2 from 37a04bb (Publish run 48718206492, green): ditto-ide (with the jdk-parameter-names classifier), -jvm, -linuxx64, -mingwx64, -macosarm64, ditto-ide-module, -native, -textmate, -oniguruma, -services, ditto-commonmark and the new com.isycat:ditto-ide-test-fixtures, all 0.7.2 on repo.isycat.com. 37a04bb''s build was up to date, so its exe is the one efc175b built; 239feed0 (contains 37a04bb) installed on her PC 12-11 06:02 local. Moonshine: use 0.7.2 (0.7.0 partial, 0.7.1 had no fixtures), raise ditto-ide and the host to 0.13.0 together, take the fixtures as ditto-ide-test-fixtures.'
- id: IDE-NATIVE-START
  title: dittoCODE runs as a native program; its usable window in under 0.5 s on her PC
  area: ide
  status: in-progress
  owner: 'JwGJ (dittoCODE side); host side IDE-74, IDE-71 and launcher: Jfx2'
  priority: P0
  difficulty: 5
  model: opus
  risk: Large port; every language and view must keep its looks pixel-identical and its behaviour; the Kotlin and Gradle parts move behind a process boundary.
  deps: IDE-74 (host, Jfx2) for the JVM worker and its service protocol; com.isycat.compose native releases
  files: ditto-ide, ditto-ide-module, ditto-ide-app, ditto-ide-services
  spec: '12-10: "we need to beat 0.5s", "and actually deliver that in the exe", "we shouldn''t be scared of native. If native solves the launch then wtf are we doing". Measured 12-10: JVM to main 0.3-0.6 s, window 1.4-1.8 s on a real directory (README +0.2-0.35 s), her real start Starting 1511 + Opening 667 ms (new exe each install: AV scan + 0.8 s unpack). dittoCODE becomes a Kotlin/Native program on the host native frame (runEditor); its views are common code built native; only Kotlin analysis and the Gradle model stay on the JVM, in a worker process the program starts beside its first frame (IDE-74), their results crossing as data. Steps: (1) ditto-ide split into common text, languages, Markdown, files and views, JVM-only parts (Kotlin Analysis API, Gradle Tooling, JVM regex TextMate) behind interfaces; (2) native file, clipboard and key access through the host seams; (3) ditto-ide-app native main on runEditor, packaged as ditto-ide.exe by the single-file launcher; (4) Kotlin analysis and Gradle reads served from the worker; (5) start report and the PC check.'
  accept: Her installed ditto-ide.exe, started warm on her PC with a real project (moonshine-engine or roshandatingsim), shows a usable window (files, README or file drawn, typing works) under 500 ms from launch, measured by the launcher's start report and the card's timings, 5 starts; every view pixel-identical to the JVM build's; Kotlin colours and problems arrive from the worker.
  progress: '12-10: split agreed with Jfx2 (host: worker process bridge, native frame releases, Windows GUI and DPI, dialogs, launcher starting a native program). Installs start each new exe once after install, so AV scan and unpack leave her click. JwGJ stopped 12-10 16:5xZ (dittoCODE to its own project); state at stop: see the progress of IDE-NATIVE-START-c. 12-10 (project dittoCODE thread): pushed dfecbeb ditto-ide multiplatform in place (jvm, linuxX64, mingwX64, macosArm64; src/jvmMain, src/jvmTest; test fixtures in ditto-ide-testing); host 35678ce programDirectory() (toolkit-files) and PointerEvent.wheelLines (toolkit-widgets common), 7735c17 its CI fix, d72b2fc Build jobs stop at 30 min (a 3-core macOS runner took 55 min), 30ff6f2 raised to 44 min as a stopgap (back to 30 once the split jobs fit); host 0.13.0 published from 30ff6f2; dittoCODE e5a65c8 raises the catalog to it; db443d2 the code view, themes, grammars and languages in commonMain (seams: Unicode tables and NFC from the JDK, WorkThread and shared maps, Bundled, Disk, EditorSettings, clipboard, XmlElement for .icls), JVM 661 tests pass, linuxX64 compiles. Natively not yet: Find (CodeFind on java.util.regex), Kotlin/Rust/YAML folding (LanguageParsers), the system spell checker, the formatters. Next: native main (-c).'
  numbers: 'Her PC 16:02Z exe 28e06752 (JVM, warm-started by installs): Starting 723 ms (was 1511), Opening 685. Her PC JVM warm, 72% load: main 592, window made 1155, laid out 1416, drawn 1540, presented 1916 ms. Cloud JVM warm: main 339, composition 539, window made 719, laid out 1349, presented 1549. JFR: the first frame keeps the EDT busy throughout (Compose first run), no idle gaps; fonts matched ahead (drawn median 1475 vs 1480, 10 interleaved) and the tab bar (<2%) were tested and gain nothing. Native baseline: the host notes program (:editor-module-desktop-app:linkReleaseExecutableLinuxX64, run --timed --quit-after 1) first frame 140-170 ms (cloud Xvfb). Native is the only route under 0.5 s.'
  traps: 'Cloud Kotlin/Native (K/N 2.3.20, llvm-19 deps): /opt/konan-llvm19 is linked as both llvm-19-x86_64-linux-essentials-103 and -109; its bin/clang -> llvm-19 (cinterop PCH), bin/clang++ -> llvm-20 (K/N bitcode link; 19 gives "Invalid record"), lib/libclang.so -> /usr/lib/x86_64-linux-gnu/libclang-19.so.19, the rest -> llvm-20. A target''s cinterop is per target: interop-calling code cannot sit in nativeMain (CI''s metadata compile fails "Unresolved reference onig"); cinterop commonization needs every target''s cinterop on one host (no macOS off a Mac), and -Xcompile-source needs the legacy -Xccall-mode indirect: both rejected. Configuration cache: capture plain values in onlyIf, never the target. JVM onig.wasm accepts "(unclosed" (never null); native returns null.'
- id: IDE-NATIVE-START-a
  title: ditto-ide speaks the host's FilePath and KeyChord instead of java.nio.file and AWT key events
  area: ide
  status: blocked
  blocked: 'Split 12-10 (coordinator): IDE-NATIVE-START-a1 (keys, path handling) and -a2 (I/O, host files API first).'
  priority: P0
  difficulty: 2
  model: sonnet
  risk: Mechanical; FilePath == Path compiles and is always false with no warning, so grep every comparison after the port.
  deps: 'none (host types exist since 0.4.0: toolkit.files.FilePath and its file operations, toolkit.appshell.keys.KeyChord)'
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
  owner: dittoCODE thread "Switch Markdown to common parser" (12-10)
  priority: P0
  difficulty: 3
  model: sonnet
  risk: Mechanical but large (about 11,400 Java lines); any parse difference changes the Markdown view's GitHub looks, so the spec tests and the IDE's Markdown picture tests are the judge.
  deps: none
  files: 'new module ditto-commonmark (KMP: jvm, linuxX64, mingwX64, macosArm64); ditto-ide markdown/Markdown.kt, MarkdownView.kt, MarkdownLive.kt, toml/TomlSchema.kt switch their imports; gradle/libs.versions.toml drops commonmark*'
  spec: 'Step toward IDE-NATIVE-START: the README live view (MarkdownLive, MarkdownView) parses with commonmark-java 0.32.0, which is JVM only. Port to common Kotlin, same behaviour line for line: org.commonmark core (node, parser, parser.beta, parser.block, parser.delimiter, text, internal, internal.inline, internal.util incl. Html5Entities and its entities file) and the extensions the IDE uses (gfm-tables, gfm-strikethrough, task-list-items, autolink with its org.nibor.autolink 0.12.0 dependency, footnotes). Renderers (html, markdown, text) are not ported: the IDE uses none. Package ditto.commonmark (keep sub-package names). Sources: the 0.32.0 -sources.jars on Maven Central (BSD-2-Clause; autolink MIT): keep their licence headers and add both to the third-party notices. No java.* in commonMain: regex via kotlin.text.Regex where the Java code uses Pattern, BitSet as a LongArray, Character.* via the Kotlin stdlib (code points by hand where needed).'
  accept: 'commonmark''s own spec tests (spec.txt of commonmark-test-util 0.32.0, and the extensions'' tests) pass on jvm and linuxX64; :ditto-ide:test (Markdown picture tests included) passes unchanged with ditto-ide on the port; ./gradlew build and CI green on 3 OSes; no commonmark-java jar left in the IDE.'
  notes: '12-10 B1mq: intellij-markdown 0.7.2 checked first, as asked (same crude HTML comparison for both parsers): commonmark spec.txt 569 of 652 examples pass against commonmark-java''s 637; gfm-spec.txt 574 of 670 against 637 (fails most in links, emphasis, autolinks, lists, raw HTML, tables). Its tree differs from cmark-gfm''s, which the GitHub looks follow, so the port goes line for line.'
  progress: '12-10 B1mq, pushed to dev: 04a5638 the core (module ditto-commonmark): all 652 examples of spec.txt parse to commonmark-java 0.32.0''s trees, source spans included, on jvm and linuxX64 (SpecTest against spec.dump; JavaTreesTest checks spec.dump is commonmark-java''s, -Pditto.commonmark.writeDumps=1 rewrites it). 7342e88 the five extensions plus nibor autolink: every example of gfm-spec.txt and of extensions.txt (footnotes, task lists, tables, strikethrough, autolinks) with the IDE''s extension set, and extensions.txt with their options, match commonmark-java''s trees on jvm and linuxX64; :ditto-commonmark:build passes. Deliberate difference: TableBlockParser never adds a null source span to TableBody (commonmark-java does without source spans). Kotlin/Native regex mishandles possessive groups: EMAIL and OPENTAG use plain * (equivalent, anchored). Left: (1) switch ditto-ide: imports org.commonmark -> ditto.commonmark and implementation(project(":ditto-commonmark")); started, patch /mnt/project-files/dittocode/ide-native-start-b-switch-wip.patch (not pushed); compile then fails only on nullable String? (literal, info, destination are String? as in Java; ditto-ide relied on platform types), 18 sites in MarkdownLive.kt, MarkdownView.kt, TomlSchema.kt; (2) :ditto-ide:test unchanged; (3) drop commonmark* from the catalog and third-party.txt row 31 / ditto-ide THIRD-PARTY.txt commonmark text, add the port''s notices (BSD-2-Clause, autolink MIT, spec texts CC-BY-SA); (4) build, CI on 3 OSes; (5) her installed exe. ./gradlew build in a cloud container fails only at ditto-ide-oniguruma cinterop (no libclang.so) and macosArm64 compile (environment). 12-10 17:05, pushed to dev: eea5bd8 (port: literal, info and destination typed String, as the parser sets them on every node, so no call-site null patches; licence headers on every ported file; ditto/commonmark/THIRD-PARTY.txt; third-party.txt: the port''s file line, the spec texts as CC-BY-SA-4.0 test data, commonmark/autolink lib lines dropped) and the switch (ditto-ide on project(:ditto-commonmark), commonmark-java now only ditto-commonmark''s jvmTest judge, its notices dropped from ditto-ide THIRD-PARTY.txt). Redone from these notes (the WIP patch was not in the shared folder). CI build.yml run 48597349316 on the same tree: build, :ditto-commonmark jvmTest and linuxX64Test, :ditto-ide:test (Markdown picture tests), integrationTest green, 3-OS jobs green. Left: her installed exe (built), then done.'
- id: IDE-NATIVE-START-c
  title: dittoCODE's native main on the host's native frame, packaged as ditto-ide.exe by the single-file launcher
  area: ide
  status: in-progress
  owner: 'thread "Start dittoCODE natively on the host frame" (12-10); launcher starting a native program: Jfx2'
  priority: P0
  difficulty: 4
  model: opus
  deps: IDE-NATIVE-START-a1, IDE-NATIVE-START-a2, IDE-NATIVE-START-b; host native frame releases (Jfx2)
  spec: 'Step (3) of IDE-NATIVE-START: ditto-ide-app gets a Kotlin/Native main on runEditor (host native frame); the single-file launcher packages and starts it as ditto-ide.exe. Views are the common code; anything JVM-only stays behind IDE-NATIVE-START-d.'
  accept: 'Her installed ditto-ide.exe is the native program; it opens a real directory with files, README and typing working; every view pixel-identical to the JVM build.'
  gaps: 'Before the native exe ships (closed 12-11: (1), (2), (3), (4), (5), (7), (8), (9), (10), (12); (11) closed but its Open with row: natively the General page has the interface rows, and no Open with row until the host registers a native program as the opener of its files (Windows registry, Linux .desktop file, macOS bundle) and shows its bar): (1) ditto-ide''s native test executable does not link (skia symbols missing), so K/N Regex on yaml/emoji-regex.txt is unchecked natively; (2) emoji-regex.txt (Bundled) must be packaged beside the native program; (3) a stack overflow on deeply nested YAML is not caught natively (it would crash the program); (4) the host''s native write (NativeFiles.writeWhole) does not keep a file''s permissions, which the JVM save does (a host change). From -c1 (ff744fe), 12-10. (5) a link followed from a document does not open natively: the host has no native toolkit.shell.Outside (openOutside returns false); (6) natively AltGr is not told from Ctrl+Alt (KeyEvent.altGraph false), so AltGr+L would reformat on keyboards where it types: needs the host''s native key events to carry it. From the CodeDocuments move, 12-10. From the IDE module move, 12-10, all must close before the native exe ships: (7) natively a file deleted in the files has no recycle bin and is deleted for good (the host needs a native trash in toolkit.shell); (8) natively the files show dotfiles and git-ignored files, with no eye menu: the host''s FileVisibility and GitIgnore are JVM-only (being ported to common by the thread that owns host releases); (9) natively files copied in the files stay in the process, not the system clipboard; (10) natively Import a theme is disabled: no file dialog for a module (HOST-NATIVE-SERVICES). From the native main (12-11): (11) the native program has no General page in Preferences (interface size and theme rows, the Open with offer): the host''s InterfaceRows and FileTypesOffer are JVM-only; (12) a directory given to the native program, or a file''s project root, does not open as its directory: runEditor opens every argument as a document (a host change: runEditor opens a directory for a program that works in directories); (13) natively there is no opening card and no window icon, and the start page''s logo is drawn by Compose, not from the JVM''s AWT picture.'
  progress: '12-10 pushed (thread "Start dittoCODE natively on the host frame"): 11fda8e Find in Files'' search in common code on the host''s file walk (ProjectFindTest), Find Usages on a common Usages; 41ac26d Slang index in common code; 71766c5 the documents'' keys from KeyChord, not AWT; then the code documents, navigation, Find Usages, Find in Files, IDE keys, document commands and word completion in common code, the JVM-only parts behind LanguageServices (analysis, library sources, .editorconfig, dialect names, project words), openOutside, interruptible and KeyEvent.altGraph; native compiles, JVM tests pass. Next: ditto-ide-module to common, then the native main. 12-10 pushed: 4c7caa1 Kotlin, Rust and Slang analysis behind one seam (DocumentAnalysis); e327cdc text encodings in common code (TextCharset, checked against the JDK''s); d84c9a4 code documents on FilePath, file I/O through Disk, the interface thread a seam. 12-10 thread "Start dittoCODE natively on the host frame" (owner from 12-10 21:45Z): Kotlin/Native set up in the cloud (linuxX64 compiles). Measured: every jvmMain file outside code/kotlin and gradle moved to commonMain as it is fails the native compile with 2,561 errors over 57 files (java.nio Path 300, other java.* 220, the Java YAML lexer 120, Kotlin analysis types 90). Split: -c1 (YAML) and -c2 (tables, TOML, schemas, Find, settings) are mechanical, for cheaper threads; this thread does the rest: the language services seam (Kotlin analysis, completion, refactorings, ktlint, rust-analyzer, slangd as services the JVM gives and native lacks until -d), CodeDocuments on FilePath and the seams, FindBar, IdeKeys, the module, the native main, its packaging and the measure. Earlier, by JwGJ (none yet in a native exe): ditto-ide-oniguruma 981fcce (expect object Oniguruma {warm, compile, search}, OnigurumaExpression freed by a Cleaner; JVM = onig.wasm via Chicory, generator moved here; native = Oniguruma 6.9.5_rev1 C, VS Code''s version, vendored in src/nativeInterop/oniguruma with a hand config.h, compiled by CompileOniguruma with run_konan clang + llvm-ar, cinterop oniguruma.def). Fixes: 0379e3d (native side in src/onigurumaNative, added to each target''s main, not nativeMain), 8af261a (C compiled only where the host builds the target; the target''s toolchain fetched first by PlatformManager.platform(t).downloadDependencies()); CI on 8af261a green (run 48594442190); the run before it failed on compileOnigurumaMacosArm64 on Linux, which 8af261a skips. ditto-ide-textmate b45a67d: the TextMate engine (Grammar, Rules, Tokenizer, TextMateTheme, Scanner, RawGrammar) in common code for jvm, linuxX64, mingwX64, macosArm64; Joni seam (joni on the JVM, none on native: every expression to Oniguruma); plist read by a common XML reader (PlistReadTest compares it with the DOM); atomicfu locks; TokenizeTest passes on JVM and linuxX64. Next, in order: (2) code view to common once IDE-NATIVE-START-a2 (Jfx2) has moved ditto/ide/code off java.nio; TextMateLexer needs the code package types; (3) Markdown view on ditto-commonmark (row b); (4) ditto-ide-app native main on runEditor opening a directory (file tree, README, typing), packaged by the launcher, measured on her PC. MUST FIX before the native exe ships (from -c3): web images are not read natively (ditto.ide.WebFetch native actual returns null: needs a host HTTP client); OpenTrail keeps no trail natively (native actual is a no-op: needs toolkit.crash natively, -c2 adding it to the host). 12-10/11: 90cb6a3 the IDE module multiplatform (code, directory, file tree, panel in common; Disk public; ProjectBuilds); 064c3a2 third-party paths after the move; new module ditto-ide-program: the program (start page, brand) in common code, which the JVM app now runs, and the native main on runEditor, linked as ditto-ide with ditto/ide and fonts/toolkit-symbols.ttf beside it. Linux, cloud Xvfb, software GL: first frame 150 to 170 ms after process start, warm; the start page and a coloured Kotlin file draw. Next: gaps (11) to (13), Windows link, the launcher, her PC. 12-11 measured on her PC (c92916e, mingwX64 release link, run on a private desktop through toolkit-desktop.exe, README.md of dittoCODE, warm): first frame 335 ms median of 5 (293 to 393), a Kotlin file 291 ms; the JVM build takes 1.4 s. Not yet her installed exe: packaging (launcher) and gaps first. 12-11 gaps (1) to (3) closed: native tests link (skiko''s linuxX64 compiler cache off, as the host has it) and run in the build (ditto-ide linuxX64Test: emoji widths through K/N Regex, deep nesting); the IDE''s files go beside each native test and the program; natively the YAML composer stops at 128 nested collections with the JVM''s Maximum call stack size exceeded problem, where the stack would have ended the program. CI''s build: the Windows program links on Windows only (on Linux it cost 5 min). 12-11 04:07 her time: the native program directory installed on her PC from 06a7f60 (D:\w\moonshine-engine\build\package\ditto-ide-native\ditto-ide.exe; her JVM exe unchanged), first frame 445 to 592 ms with her CPU 83% busy. Host 52b2911 and 47f9ca0: the single-file launcher runs a native program''s library in its own process on Windows (program.h), programDirectory() the module''s, --icon; d7835d7 ditto-ide.dll. The single-file ditto-ide.exe (singleIdeNative) follows host 0.14.0. 12-11: host 0.14.0 taken: natively a document''s links open in the browser (Outside), the file tree hides dotfiles and git-ignored files with the eye''s menu (TreeVisibility in common code on the host''s FileVisibility and GitIgnore), Import a theme uses the system''s file dialog on every target (toolkit-dialogs), a directory given opens as the directory (checked: dittoCODE''s own, its README in front); singleIdeNative writes the native single program (Windows: ditto-ide.dll run by the launcher, wearing dittocode.ico; Linux: the executable), Linux single file 24 MB, first frame 150 to 160 ms warm under Xvfb. (6) AltGr waits on the host''s build logic taking compose-native 1.12.2-3 (0.14.0 has revision 2). 12-11: 639dc4b the Windows library is its own module (:ditto-ide-program-library; its C export failed on the program''s Compose functions), 26923fd named ditto-ide-native.dll: the single file is ditto-ide-native.exe, which unpacks into apps\ditto-ide-native-<key>, apart from the JVM exe''s copy. Built: ditto-ide-native.exe from 03c55b9 installed beside the JVM ditto-ide.exe at 08:04 her time (both 03c55b9); 5 starts 1.1-5.7 s, median 1251 ms, all at 100% CPU from other builds, so a speed measure is still owed on a quiet machine (335 ms median idle at 261b235). moonshine''s promote removes both exes from build\package (07:14, 07:39). 12-11 (thread "Close native exe gaps"): host 0.15.0 (a306ee5; compose-native 1.12.2-4) taken: (9) the files copied in the file pane are a file list on the system clipboard (Windows CF_HDROP, X11 text/uri-list and x-special/gnome-copied-files, macOS NSPasteboard file URLs), checked on Linux under Xvfb: copy offers both targets, a list set by another program pastes, names with spaces and accents kept; (7) a deleted file goes to the recycle bin (toolkit.shell.moveToTrash: gio trash, SHFileOperationW with FOF_ALLOWUNDO, NSFileManager.trashItemAtURL), checked on Linux (the file is in the trash with its .trashinfo); (4) the host''s POSIX write keeps the replaced file''s permissions (host test fails without it); (11) the General page is common code (ditto-ide-program GeneralPage.kt, shared by the JVM program): natively the interface rows (language, size, window buttons, search bar), with no Open with row until the host can register a native program as a file opener. Windows and macOS halves of (9) and (7) are compiled by the host''s CI (green on all three) and not yet run: they need her PC (Windows) and a Mac. Built: ditto-ide-native.exe from 039f316 (has afd99f0) installed beside ditto-ide.exe 12-11 10:30 her time; checked there on a private desktop: (9) Ctrl+C puts a CF_HDROP list on the system clipboard and a list set by PowerShell pastes (Ctrl+V and the menu), (7) Delete moves the file to the recycle bin with its original location, (4) Ctrl+, opens Preferences and a General row writes its setting; the General page was not seen drawn (a hidden desktop gives no picture of the native window), only checked by its effects.'
- id: IDE-NATIVE-START-c1
  title: YAML's lexer, tree, folding, checks and formatter in common code
  area: ide
  status: done
  priority: P0
  difficulty: 2
  model: sonnet
  risk: Mechanical; the JFlex lexer's tables must stay exactly as generated, so the YAML tests are the judge.
  deps: none
  files: 'ditto-ide src/jvmMain/java/ditto/ide/yaml (YamlLexer.java, YamlTokenTypes.java, YamlType.java) to Kotlin in commonMain; ditto/ide/yaml/*.kt and ditto/ide/yaml/format/*.kt from jvmMain to commonMain'
  spec: 'Part of IDE-NATIVE-START-c. Port the three Java files to Kotlin line for line (same tables, same states, same token types) and move the YAML Kotlin files to commonMain. java.* goes through the seams db443d2 made (ditto.ide.code Platform.kt, Concurrency.kt, Unicode; ditto.ide.Disk); a file read takes a toolkit.files.FilePath. No behaviour change. Measured 12-10: moved as they are, they fail the native compile with about 280 errors, most of them the Java lexer missing.'
  accept: ':ditto-ide:jvmTest passes unchanged (YAML tests included); :ditto-ide:compileKotlinLinuxX64 passes; no .java left under ditto/ide/yaml; CI green.'
  progress: '12-10 (Sonnet thread): pushed ff744fe. YamlLexer, YamlTokenTypes and YamlType are Kotlin (generated tables kept; octal escapes written as \u escapes); ditto/ide/yaml/** is in commonMain. Lexer output checked against the original Java lexer on a sample (YamlPortTest). java.* gone from it: parallel folding through parallelMap, the emoji width through Bundled yaml/emoji-regex.txt and Kotlin Regex, number parsing without BigInteger, @Synchronized through an atomicfu lock, two seams in yaml/ (availableProcessors, isStackOverflow). The formatter core is formatYaml (commonMain); YamlFormat, the CodeFormat.Formatter adapter, stays in jvmMain until CodeFormat is common. :ditto-ide:compileKotlinLinuxX64 passes; :ditto-ide:jvmTest 661 run, 0 failed (20 skipped as before). Open: (1) native run of the lexer, formatter and emoji widths not tested (a ditto-ide native test executable does not link here: skia symbols), so Kotlin/Native Regex on emoji-regex.txt is unchecked; (2) yaml/emoji-regex.txt must be shipped beside the native program for Bundled; (3) a stack overflow on deeply nested YAML is not caught natively. Not built or installed yet.'
  built: 'installed b00f2a9e, 12-11 00:14:47 (her PC, local time), exe 00:13:43; the commit is in it (ff744fe and b00f2a9 are ancestors)'
- id: IDE-NATIVE-START-c2
  title: Tables, TOML, JSON schemas, Find and the IDE's settings in common code
  area: ide
  status: in progress
  priority: P0
  difficulty: 3
  model: sonnet
  risk: Mechanical; JSON schemas are fetched over HTTP (SchemaSource) and need a seam with the JVM's client kept as it is.
  deps: none
  files: 'ditto-ide jvmMain to commonMain: ditto/ide/table/*, ditto/ide/toml/*, ditto/ide/schema/*, ditto/ide/code/CodeFind.kt, code/FileLanguages.kt, code/CheckMemory.kt, code/rust/RustSyntax.kt, code/languages/JsonFormat.kt, IdeSettings.kt, CodeThemePreferences.kt, keys/KeyPresets.kt, LanguagePicker.kt, Navigation.kt, OpenTrail.kt, WordCompletion.kt, CodeCompletion.kt, TomlCompletion.kt, EditorMenu.kt, RefactoringChoice.kt'
  spec: 'Part of IDE-NATIVE-START-c. Move each to commonMain as it is; java.nio paths become toolkit.files.FilePath, reads and writes go through ditto.ide.Disk or toolkit.files.systemFiles, threads and maps through ditto.ide.code Concurrency.kt, System.* through Disk/Platform; java.util.regex.Pattern through kotlin.text.Regex where they match the same (CodeFind: Find''s regex mode is Java''s regex on the JVM, kept so behind an expect where Kotlin''s differs). A seam that needs a host API goes to the coordinator, never a local copy. No behaviour change.'
  progress: '12-10 (thread "Port tables, TOML and settings to common"): pushed b978382, 9a2d856, 63a3235; :ditto-ide:jvmTest and compileKotlinLinuxX64 pass on each (jvmTest changed only where Path became FilePath and URI became SchemaUri). In commonMain now: table/*, toml/* but TomlFormat, schema/*, CodeFind, FileLanguages, CheckMemory, JsonFormat, KeyPresets, LanguagePicker, TomlCompletion. Seams made: FindPattern (Java Matcher on the JVM, Kotlin Regex natively), Heap, Disk.write/windows, EditorSettings.productId, schema Identity/Download/StackOverflow, tomlConfigSchema (Taplo, JVM only). Own common code tested against Java on the JVM (JavaEquivalenceTest): SchemaUri vs java.net.URI, Decimal vs BigDecimal, sha256Hex vs MessageDigest, globRegex vs PathMatcher. Natively not run (no linuxX64 tests in ditto-ide): FindMatcher, the schema seams. Native gaps: no HTTP client (schemas come from the cache), no Taplo, no heap limit (CheckMemory always fits). Still in jvmMain, waiting on: WordCompletion (SlangIndex, YamlAnchors), IdeSettings (toolkit.files.Product is JVM only), CodeThemePreferences (toolkit.ui.LocalFileDialogs is JVM only), Navigation (CodeDocuments), RustSyntax and TomlFormat (JNI: toolkit.libraries is JVM only), RefactoringChoice (ChoiceList), OpenTrail (toolkit.crash is JVM only; now -c3).'
  accept: ':ditto-ide:jvmTest passes unchanged; :ditto-ide:compileKotlinLinuxX64 passes; CI green.'
- id: IDE-NATIVE-START-h1
  title: Native file dialogs in the host (toolkit.ui LocalFileDialogs in common code)
  area: ide
  status: open
  priority: P1
  difficulty: 4
  model: opus
  risk: 'FileDialogs is java.nio.Path and LWJGL nfd on the JVM; a native implementation per system, behind one interface, with FilePath as the type. Callers in ditto-ide (CodeThemePreferences) and the host change with it.'
  deps: IDE-NATIVE-START-c2 (waits on it)
  files: 'ditto-editor-module-host'
  spec: 'Host: move toolkit.ui FileDialogs, LocalFileDialogs and FilePicker to common code on FilePath, with a real native implementation for Windows, Linux and macOS (each run on its system). dittoCODE then moves CodeThemePreferences to commonMain.'
  accept: 'The host publishes it; dittoCODE raises its catalog and the named files compile on linuxX64; CI green.'
- id: IDE-NATIVE-START-h2
  title: Crash handler (toolkit.crash) with a native implementation
  area: ide
  status: open
  priority: P1
  difficulty: 4
  model: opus
  risk: 'toolkit-crash is a JVM module (JNI handler from toolkit-crash-native, Zig built, Java 22 MappedFile); native needs its own handler and trail. ziglang.org is blocked in the cloud container.'
  deps: IDE-NATIVE-START-c2 (waits on it)
  files: 'ditto-editor-module-host'
  spec: 'Host: toolkit.crash gets a Kotlin/Native implementation of Crashes (the trail the crash handler writes), real on Windows, Linux and macOS. dittoCODE then moves OpenTrail to commonMain (IDE-NATIVE-START-c3 takes it).'
  accept: 'The host publishes it; dittoCODE raises its catalog and the named files compile on linuxX64; CI green.'
- id: IDE-NATIVE-START-h3
  title: Library loading (toolkit.libraries) for native programs
  area: ide
  status: open
  priority: P1
  difficulty: 4
  model: opus
  risk: 'NativeLibraries loads JNI libraries (Taplo, Rust syntax); natively the same code is linked in or called through cinterop, so the seam is the work.'
  deps: IDE-NATIVE-START-c2 (waits on it)
  files: 'ditto-editor-module-host'
  spec: 'Host: toolkit.libraries gets a native actual; dittoCODE then moves RustSyntax and TomlFormat (Taplo) to commonMain behind it.'
  accept: 'The host publishes it; dittoCODE raises its catalog and the named files compile on linuxX64; CI green.'
- id: IDE-NATIVE-START-c3
  title: The Markdown views (Preview, Live, the selection bar) in common code
  area: ide
  status: done
  priority: P0
  difficulty: 3
  model: sonnet
  risk: Mechanical but large (about 3,300 lines); the Markdown picture tests judge that its GitHub looks stay pixel-identical.
  deps: IDE-NATIVE-START-b (ditto-commonmark, done)
  files: 'ditto-ide jvmMain to commonMain: ditto/ide/markdown/MarkdownView.kt, MarkdownLive.kt, MarkdownSelectionBar.kt, Markdown.kt (the leaves MarkdownFormat, MarkdownEdits, MarkdownLook, CssText, SourceMap, TextLines and Squiggle go with -c2)'
  spec: 'Part of IDE-NATIVE-START-c (split 12-10). Move each to commonMain as it is: paths as toolkit.files.FilePath, files through ditto.ide.Disk, threads through ditto.ide.code Concurrency.kt, the interface thread through ditto.ide.interfaceThread, java.* through the seams that exist; a missing host API goes to the coordinator. No behaviour change, no look change.'
  accept: ':ditto-ide:jvmTest passes unchanged (Markdown picture tests included); :ditto-ide:compileKotlinLinuxX64 passes; CI green.'
  progress: '12-10 (Sonnet thread): the four views plus their leaves (MarkdownLook, CssText, SourceMap, TextLines, MarkdownEdits, MarkdownFormat, Squiggle, OpenTrail) are in commonMain; :ditto-ide:compileKotlinLinuxX64 passes, Markdown jvmTest (65 tests, picture tests included) passes, ditto-ide-app and ditto-ide-module compile. Seams: WebFetch (JVM HttpClient; native none yet: web images not read natively until IDE-NATIVE-START-d), WeakKeyMap, Unicode.isFormat, OpenTrail (native keeps no trail until a native crash reporter), Markdown.preparse (the file read-ahead stays JVM in markdown/MarkdownReadAhead.kt until CodeDocuments is common). Pictures decode through Skia Codec in common; images read through Disk.bytes. Native formatterOf now returns MarkdownFormat. Not yet in an exe on her PC.'
  built: 'installed b00f2a9e, 12-11 00:14:47 (her PC, local time), exe 00:13:43; the commit is in it (ff744fe and b00f2a9 are ancestors)'
- id: HOST-NATIVE-SERVICES
  title: File dialogs, crash reports, native libraries, links and AltGr in a native program
  area: host
  status: in-progress
  owner: dittoCODE thread "Make host dialogs and crash handling native" (12-10)
  priority: P0
  difficulty: 4
  model: opus
  risk: 'FileDialogs on FilePath is an API change for JVM consumers (moonshine takes it when it next raises the host). Windows and macOS native code is checked by CI alone (no machine of either in the cloud).'
  deps: none
  files: 'isycat/ditto-editor-module-host: docs/native-services.md, toolkit-libraries, toolkit-dialogs (new), toolkit-ui, toolkit-crash, toolkit-crash-native, editor-module-frame'
  spec: 'Coordinator 12-10, for IDE-NATIVE-START: the host modules dittoCODE needs natively and that are JVM only today (toolkit.ui.LocalFileDialogs on java.nio Path and LWJGL; toolkit.crash on JNI and a Zig-built handler; toolkit.libraries, a JNI loader) get native versions for Linux, Windows and macOS alike, one common API on FilePath, the JVM unchanged. Design: host docs/native-services.md. (1) toolkit-libraries common: platform(), fileName(name); native NativeLibraries.file(name) in programDirectory() and NativeLibrary.load(file).function(name) through dlopen/dlsym and LoadLibraryExW/GetProcAddress, no JNI. (2) toolkit-dialogs, a new module: FileDialogs, FileScope, LocalFileDialogs and expect object SystemDialogs in common code on FilePath; JVM = today''s NativeDialogs (LWJGL nfd); Linux xdg-desktop-portal over GIO, Windows Common Item Dialogs, macOS NSOpenPanel/NSSavePanel, moved from the frame and given openFiles; the frame''s native HostDialogs ask them. (3) toolkit-crash multiplatform: CrashContext, CrashKind and expect object Crashes (context, native, install, ended, exception, crashOnPurpose) common; crash.c gets a C interface (crash.h) with its JNI part only in the JVM library (still Zig-built, unchanged); natively crash.c is compiled by Kotlin/Native''s clang through cinterop (no Zig, no JNI), every crash signal reported then passed on, breadcrumbs in the same mapped file layout, gathered by the next launch; unhandled Kotlin exceptions reported through the unhandled exception hook. Added 12-10 (from -c): (4) native Outside opens links and files (browse, open): xdg-desktop-portal OpenURI over GIO, ShellExecuteW, NSWorkspace, behind the same allowed gate; (5) AltGr told apart from Ctrl+Alt natively: a common KeyEvent.isAltGraph from the X11 level-3 modifier, Windows'' right Alt with its added left Ctrl, false on macOS, AWT''s isAltGraphDown on the JVM.'
  accept: 'linuxX64, mingwX64 and macosArm64 compile and their tests pass on their CI runners (a native library loaded and called; dialogs compile with openFiles; a native crash on purpose in a child process leaves a report with the breadcrumbs, and an ended run is gathered; Outside.browse refused in tests and kept; isAltGraph true for an AltGr key event and false for Ctrl+Alt on Linux and Windows); JVM tests unchanged and green; the host published and dittoCODE''s OpenTrail and theme import use the common APIs.'
  progress: '12-10: design written (host docs/native-services.md). Host dev: 6e7e65f toolkit-libraries (native NativeLibrary); 0b8e9c5+6797eff+6b97017 toolkit-dialogs (SystemFileDialogs on FilePath, 4 targets); d0a8523 toolkit-crash multiplatform (native handler, no Zig; Linux native tests pass); 8965a18 native Outside.browse/open; ddaf1cb compose-native 1.12.2-3 AltGr (needs its publish, then REVISION 3 + toolkit-widgets KeyEvent.isAltGraph). Waiting: host release; then dittoCODE native actuals (openOutside, altGraph, dialogs, crashes).'
- id: HOST-NATIVE-CRASH-WER
  title: A native run's crash report carries what Windows Error Reporting kept
  area: host
  status: open
  priority: P3
  difficulty: 2
  model: sonnet
  deps: HOST-NATIVE-SERVICES
  spec: 'The JVM''s gathering adds Windows Error Reporting''s copy of a crash (WindowsErrorReports, JVM code) to a run''s report; a native run''s gathering does not yet. Move WindowsErrorReports to mingwX64 common use so both gather it.'
  accept: 'A native Windows run killed by a crash no handler saw is gathered with its WER report, as the JVM''s is (CI Windows).'
- id: IDE-NATIVE-START-d
  title: Kotlin analysis and the Gradle model served to native dittoCODE from the JVM worker
  area: ide
  status: in-progress
  owner: 'native start thread (12-11)'
  priority: P0
  difficulty: 4
  model: opus
  deps: IDE-74 (host worker process and service protocol), IDE-NATIVE-START-c
  spec: 'Step (4) of IDE-NATIVE-START: ditto/ide/code/kotlin and ditto/ide/gradle run in the worker process the program starts beside its first frame; their results (colours, problems, completions, the Gradle model) cross as data.'
  accept: 'In her installed native ditto-ide.exe, Kotlin colours and problems and the Gradle model arrive from the worker, the same as the JVM build shows them; the first frame does not wait for the worker.'
  progress: '12-13: ditto-ide.exe is the native program ("i thought we were launching native?", the owner, 12-13): build/package-native/ditto-ide.exe, installed as ditto-ide.exe, which her icon and file types start; first frame 0.18 s warm, 0.29 s on a new install''s first start (measured on her PC, the launcher adds 16 ms). 12-13 21:1x: back to one program, the native ditto-ide.exe, with Rust and Slang (IDE-103) and Rust in Go to Symbol; the JVM exe and ditto-ide-native.exe no longer installed ("beside, NO", the owner). Still JVM-only: Kotlin dialect names, library sources, project spell words, the Gradle model. 12-13 23:31 installed cbb4c63 and checked on her PC: the JVM part maps its class cache (it was refused at every start: the native image copied the jars with new modified times, 1c8fc6e), and a start that ends well leaves no record in apps\launches (the Windows launcher kept one whenever the app wrote to its standard error, host 0.19.1, 6109233); the 156 records left from before removed. 12-14 00:40 installed 29905e3 and checked on her PC: library sources open read-only natively (c6b1d40), and the web is read natively (host 0.19.2 toolkit.shell.Web: WinHTTP, NSURLSession, libcurl), so Markdown's web images and JSON schema downloads work there (a web image seen in the installed exe). 12-14 02:31 installed db517a6 (has 8ca199d, host 0.19.3) and checked on her PC: spelling natively (the Windows speller, the word lists beside the exe, the project's and the standard library's words; typos underlined in the installed exe), and a saved .editorconfig reaches ktlint in the JVM part. Left: dialect names, which only embedding programs have. 12-12: the worker is a JVM the native program starts inside itself on the first call (host module bridge, 0.17.1: concurrent, cancellable calls; the program''s JVM options). Kotlin''s whole editor is one common class (KotlinDocumentAnalysis) over KotlinAnalyses, a service: colours, problems, hints, queries, completion, actions, rename, introduce variable, extract function, inline, File Structure (3466dfd, 60019fa, d9c3790, 5e43840, 89337da). The native single-file program carries the JVM program''s jars and Java (jvm/); first frame 346 ms on a private desktop. KotlinAnalysesBridgeTest (native) checks the compiler''s problems, colours, uses and completion through the bridge. Left: Rust and Slang natively, the Gradle model, dialect names, library sources, spell words, Go to Symbol; then her icon on the native program.'
- id: IDE-100
  title: The resolution check counts Rust's errors too, beside the compiler's
  area: ide
  status: in-progress
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  files: ditto-ide/src/jvmMain/kotlin/ditto/ide/code/kotlin/ResolutionCheck.kt (or a Rust one beside it), ditto-ide-app Main.kt
  spec: 'Part of full Rust support (ella 12-11, docs/rust-support.md). `--check-resolution <dir>` also opens every .rs file of each Cargo workspace under the directory through dittoCODE''s own rust-analyzer client (RustAnalyzer.Server: opened, the problems it publishes once loaded), as the editor shows them, and prints each file''s errors and the totals, with what `cargo check --workspace --all-targets --message-format json` (the compiler) reports for the same files beside them. Exit 1 on any editor error.'
  progress: '12-11: RustResolutionCheck counts Rust too (`--check-resolution`, or `--check-resolution-rust` for Rust alone; 5-7 minutes on compost). Measured on compost, rust-analyzer 1.99.1 shipped path, 4 cores, 1,054 .rs files in 8 Cargo workspaces, per file in the report. Before IDE-101 (0a7c4d5): editor 0 as typed, cargo check 0 after save. With IDE-101 steps 1 (83f6fcf) alone: 118 as typed and after save (112 compost-winit X11 false errors, 3 accesskit windows text.rs, 3 android-activity lib.rs), the compiler 0. With step 2 (120d95d): 6, as typed and after save: crates/compost-accesskit/adapters/windows/src/text.rs 3 (WeakRange cannot be dereferenced; Windows-only code, which cargo check does not compile on Linux) and crates/compost-android-activity/android-activity/src/lib.rs 3 (compiles only for Android: unresolved module, feature errors); main workspace (731 files) and compost-winit 0. The 6 cannot be confirmed or refuted by the compiler on Linux. 5 example workspaces fail cargo check itself (package believes it is in a workspace). Not in her exe yet. 12-11 PC check on 91bb1b04 (has 04ef919): 1,159 files, 0 with editor errors, 0 false errors, 20.2 min. Fixed after it: the totals left out the compiler''s errors in no file it counted (a path dependency''s, or a workspace''s rust-analyzer could not read; 3 in android-activity''s): now in the totals and said; and the check rewrote 3 tracked Cargo.lock files in compost: Cargo (its own cargo check, rust-analyzer''s and BuildCause''s) now resolves into a copy of each workspace''s lockfile (CARGO_RESOLVER_LOCKFILE_PATH, toolchains from 1.97). Exit 0 with 7 workspace failures: Main exits 1 there, and the launcher (single.c, GetExitCodeProcess) and toolkit-desktop (desktop.c) both pass the code on; not reproduced in code, to be read from the next PC run (the launcher writes a record on a non-zero exit).'
  accept: 'On compost with toolchain 1.99.1, before IDE-101: the editor''s errors (123, from rust-analyzer diagnostics 12-11) and the compiler''s 0 listed per file; within 10 minutes on 4 cores. Test on a small Cargo fixture.'
- id: IDE-101
  title: Rust errors as you type, only those the compiler confirms
  area: ide
  status: in-progress
  owner: dittoCODE thread "Add full Rust support" (12-11)
  priority: P1
  difficulty: 4
  model: opus
  deps: none
  files: ditto-ide/src/jvmMain/kotlin/ditto/ide/code/rust/RustAnalyzer.kt, DocumentAnalyses.kt, RustDocumentTest
  spec: 'Measured 12-11: through dittoCODE''s client rust-analyzer publishes only syntax errors as files open and change (its log: fetch_native_diagnostics ran syntax_diagnostics alone, also with diagnostics.experimental.enable); every error shown comes from cargo check on save. Step 1: find why (test the cause) and get its semantic errors as you type, as RustRover gives them. Step 2, zero false errors: its own errors are its reading, not the compiler''s (its command line gives 123 on compost where cargo check gives none). The compiler is the truth. As you type, rust-analyzer''s errors show (the compiler has not read that text). Once a check (`cargo check` on save) has read the file''s text, an error of rust-analyzer''s own that the compiler does not report there was false: it stays hidden while the code it covers is unchanged, moving with edits elsewhere, and shows again once that code is edited. The compiler''s own errors always show. A file no check reads (another system''s code, a crate whose build stops first) is in no dep-info: rust-analyzer''s errors there cannot be confirmed and are not shown.'
  progress: '12-11 step 1, cause tested: every toolchain''s rust-analyzer up to 1.100.1 (stable on 12-11) never fetches its own (semantic) diagnostics once build scripts have run: main_loop.rs fetch_semantic tests fetch_build_data_queue.last_op_result().is_none() (inverted; rust-lang/rust 1.97.0 to 1.100.1; rust-analyzer releases from 2026-11-02 have is_some()). Proved with a raw LSP client: semantic errors appear with build scripts and proc macros both off, or with the shipped 2026-12-07 release. Fix: dittoCODE runs the rust-analyzer it ships first, as VS Code does (proc macros still by the toolchain''s own server); the fetch task moved to ditto-ide so its tests run on it; ErrorsAsYouTypeTest fails on the toolchain''s, passes on the shipped. With it, compost-winit shows 112 false errors (cargo check 0): step 2 is needed. Landed 239feed. Then: a file opened before rust-analyzer loaded still got no errors of its own until an edit (push alone); the client now asks for them (textDocument/diagnostic, refresh support), as VS Code''s does. Landed 83f6fcf. Step 2 landed (see the next commit): CompilerChecked refutes rust-analyzer''s own errors where the compiler compiled the file clean as it is (crate .rmeta newer than every file in its dep-info; strict, so equal times never count); CompilerTruthTest fails with refutation off, passes with it; CompilerCheckedTest: an error in one file makes the whole crate unclean. dittoCODE''s own client on compost-winit (178 files, toolchain 1.99.1, shipped rust-analyzer): 112 errors with refutation off, 0 with it. Then (coordinator, from IDE-100 7983225): compost still showed 6 errors, all in code for other systems (compost-accesskit adapters/windows/src/text.rs, compost-android-activity lib.rs), files in no dep-info here (their workspaces'' checks stop at ndk-sys, wayland-sys, objc-sys build scripts). rust-analyzer''s errors in a file no check read are now hidden as unconfirmable; CompilerCheckedTest: a crate behind a failing build script is not reached. Analysing such code for its own target would need that target''s sysroot and build; not done. Left: her PC. Step 2 draft (not landed): /mnt/project-files/dittocode/ide-101-compiler-truth-draft.patch. CompilerChecked reads rustc''s dep-info (<target>/debug/deps/*.d) and calls a file compiled clean where a crate''s .rmeta is newer than every file it read (tested: a failed check rewrites the .d but not the .rmeta); refuted errors move with edits; a flycheck $/progress end shows every file again. Its test (CompilerTruthTest) skipped then for want of semantic errors; with the shipped rust-analyzer it can run.'
  accept: 'Fixture (a glob import''s None beside an explicit import of Option::None; rust-analyzer 1.99.1 says E0308, the compiler nothing): the error goes once the file is saved and checked and stays gone after an edit on another line; a real type error still shows before and after saving. compost: 0 errors in the resolution check (IDE-100) and on her PC.'
- id: IDE-102
  title: A Rust build that cannot run shows its one cause, not thousands of errors
  area: ide
  status: in-progress
  owner: dittoCODE thread "Add full Rust support" (12-11)
  priority: P1
  difficulty: 3
  model: opus
  deps: IDE-101
  spec: 'Measured 12-11: compost (rust-version 1.98) on toolchain 1.97: a terminal''s cargo check says one line, requires rustc 1.98; what the editor shows then is not yet measured; with IDE-101''s errors as you type it would show thousands (rust-analyzer''s command line: 17,436). Where the build cannot run (toolchain too old, a build script or proc macro that fails, a lock file to update), that cause is shown once, as a Gradle build failure is, and the errors that follow from it are held back. The toolchain is the one a terminal in the workspace runs (rust-toolchain file, else rustup''s default).'
  progress: '12-11: measured through dittoCODE''s client on toolchain 1.97: compost shows 0 errors (the build never runs, so IDE-101 confirms none) while a terminal''s cargo check stops at once (requires rustc 1.98): the cause was never shown. rust-analyzer''s status names none (Failed to load workspaces; Failed to run build scripts, refer to the logs), as VS Code shows it. BuildCause: once rust-analyzer reports its health other than ok, Cargo is run as a terminal in the workspace runs it (metadata, then check); where it fails with no error in the code, its first error, on one line with a build script''s panic message, is told once (a warning, as a Gradle build that cannot be read). BuildCauseTest: a failing build script is the one cause, no error follows. compost on 1.97 through the client: 1,054 files, 0 errors; the main workspace tells rustc 1.97.0 is not supported (cargo-compost@1.1.0 requires rustc 1.98), each of the 5 example workspaces that it believes it is in a workspace when it is not. Left: her PC.'
  accept: 'compost on 1.97: one problem naming the toolchain the build needs; no other error. A build script failing in a fixture: its message, once. Also measured 12-11 (IDE-100): five nested example workspaces in compost fail cargo check itself (package believes it''s in a workspace), and compost-accesskit and compost-android-activity stop at ndk-sys, wayland-sys and objc-sys build scripts on Linux; each such workspace shows its one cause.'
- id: HOST-CHILD-PROCESS
  title: A program starts another and talks to it through its input and output, on every system natively
  area: host
  status: done (host 0.19.0 from 918c18e; in dittoCODE 9af8e9b, installed 12-13 22:34)
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  files: 'isycat/ditto-editor-module-host: toolkit-shell'
  progress: '12-13 pushed host aada515 (toolkit-shell ChildProcess: posix_spawn with pipes on Linux, NSTask on macOS, CreateProcessW with pipes and a handle list on Windows, in the program''s job; the JVM''s Process; ChildProcessTest native and JVM). mingwX64 and JVM tests pass on her PC; Linux and macOS on CI. 17a373b fixes the macOS test da98af2 broke (quick search is Cmd+K there). Next: CI green, publish, dittoCODE takes it (IDE-103).'
  spec: 'For Rust (and slangd) in the native dittoCODE: a common ChildProcess in toolkit-shell: start(command, dir, environment), write to its input, read its output and errors as bytes, its exit, end it. JVM on ProcessBuilder; Linux and macOS posix_spawn with pipes; Windows CreateProcessW with pipes, in a job object so every child ends with the program (no leftovers on her PC). One interface, one implementation per system.'
  accept: 'linuxX64, mingwX64, macosArm64 and JVM tests on CI: a child echoes what it is sent, its exit code is read, ending it ends it, a child left running ends with the program.'
- id: IDE-103
  title: Rust analysis in the native dittoCODE
  area: ide
  status: done (9af8e9b, installed 12-13 22:34)
  priority: P1
  difficulty: 4
  model: opus
  deps: HOST-CHILD-PROCESS, IDE-NATIVE-START-c
  files: ditto-ide code/LanguageServer.kt, code/rust/RustAnalyzer.kt, RustCompletion.kt (jvmMain to commonMain), LanguageServices.native.kt
  spec: 'The language server client and the Rust analysis move to common code (kotlinx.serialization JSON already; java.nio paths to FilePath, threads to coroutines) on HOST-CHILD-PROCESS. The native program starts rust-analyzer itself: no JVM worker for Rust.'
  accept: 'Her installed native ditto-ide.exe on compost: problems, hover, definition and completion as the JVM build gives them; RustAnalyzerTest and RustDocumentTest run on linuxX64 too.'
  progress: '12-13: the language server client (LanguageServer on ChildProcess), RustAnalyzer, CompilerChecked, BuildCause, Slangd, the Rust editor (RustDocumentAnalysis, RustCompletion, RustRename, RustIntentions) and Slang''s problems in common code; the native program starts rust-analyzer and slangd itself, found where the JVM program finds them (the launcher''s ditto.ide.rustAnalyzer and ditto.ide.slangd, read natively from the .cfg it carries). JVM Rust and Slang tests pass on her PC (RustDocumentTest 21, RustAnalyzerTest, RustColoursTest, CompilerTruthTest, ErrorsAsYouTypeTest, ShippedSlangdTest, LanguageServicesTest). Built here as the native single file and run on a private desktop: a Cargo package''s main.rs shows rust-analyzer''s type error, parameter hints and usages; a .slang file shows slangd''s unknown name; no rust-analyzer or slangd left after the program ends. 12-13 22:34 installed 9af8e9b on her PC as ditto-ide.exe (the only program) and checked there with the installed exe: a Cargo package''s main.rs shows the type error, parameter hints and usages. RustAnalyzerTest and RustDocumentTest run on the JVM only (no Rust toolchain in the linuxX64 tests yet). rustfmt and clang-format still through the JVM part.'
- id: IDE-104
  title: Find Usages in Rust
  area: ide
  status: in-progress
  owner: dittoCODE thread "Add full Rust support" (12-11)
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'Alt+F7 on a Rust name lists its uses from rust-analyzer''s textDocument/references (declaration left out) in Kotlin''s Find Usages list (FindUsagesState, a Usages for Rust), across the workspace.'
  progress: '12-11: Alt+F7 (and the menu''s Find Usages) on a Rust name asks rust-analyzer''s textDocument/references, declaration left out, and lists them in Kotlin''s list; an open file''s ranges are read in its text as edited, another''s on disk. RustDocumentTest: a function used in main.rs and other.rs lists both; the chosen one opens with its name selected. Left: her PC.'
  accept: 'RustDocumentTest: Alt+F7 on a function used in two files lists both uses; Enter opens the chosen one.'
- id: IDE-105
  title: Rename in place in Rust
  area: ide
  status: in-progress
  owner: dittoCODE thread "Add Rust rename and refactorings" (12-11)
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  files: ditto-ide KotlinRename.kt (made one in-place rename with a language behind it)
  spec: 'Shift+F6 on a Rust name renames it in place as Kotlin''s does (every use in the file edited at once, Enter applies the rest, Esc puts it back). rust-analyzer''s prepareRename says whether it can; its rename gives the edits, a module''s file renamed with it. Kotlin''s rename becomes the shared in-place rename with Kotlin and Rust behind it; its looks and keys unchanged.'
  progress: '12-11: Shift+F6 (or F2) on a Rust name renames it in place as Kotlin''s does. InPlaceRename is the shared rename (typing phase, keys, Enter/Esc, status line, undo folding), with KotlinRename and RustRename behind it. Rust: prepareRename says whether it can; the carets go on its references here written as the name; Enter puts the old name back, asks textDocument/rename and applies its edits in order (open files in their editors, the rest on disk, files renamed with MovedFile, an open document following its file), folded into one step undone from any file. Tests: RustDocumentTest (a struct in two files, a field through a shorthand initialiser, a module renamed with its file, each undone), KotlinRenameTest (new, by its keys). Left: her PC.'
  accept: 'Kotlin rename tests unchanged and green; Rust: a struct used in two files renamed, both files edited; a field renamed through shorthand initialisers as rust-analyzer gives it.'
- id: IDE-106
  title: Alt+Enter actions, quick fixes and the bulb in Rust
  area: ide
  status: pushed
  priority: P1
  difficulty: 3
  model: sonnet
  deps: none
  risk: Kotlin's actions list may be typed to Kotlin's intentions; make it take any language's actions without changing its looks.
  spec: 'rust-analyzer''s textDocument/codeAction (assists and quick fixes, resolved as chosen) in Kotlin''s Alt+Enter list and caret-line bulb.'
  accept: 'RustDocumentTest: on an unresolved name, Alt+Enter offers its import and choosing it adds the use line; the bulb shows on that line.'
  progress: '12-11: Alt+Enter and the bulb are one actions UI for every language (IntentionsUi, a source per language: Kotlin''s unchanged, Rust''s RustIntentionSource). Rust: textDocument/codeAction at the caret (fixes first, as IntelliJ lists them), edits asked by codeAction/resolve as one is chosen, applied as one undo step; edits in other files made in their documents. RustDocumentTest: an unresolved HashMap shows the red bulb on its line, Alt+Enter offers its import, Enter adds the use line, one undo takes it away. Left: CI on three systems, her PC.'
- id: IDE-107
  title: Extract function, introduce variable and inline in Rust
  area: ide
  status: pushed
  priority: P1
  difficulty: 2
  model: sonnet
  deps: IDE-106
  spec: 'Kotlin''s keys for extract function, introduce variable and inline run rust-analyzer''s matching assists (refactor.extract.function, refactor.extract.variable, refactor.inline) on the selection or caret; the new name is then renamed in place.'
  accept: 'RustDocumentTest: each of the three on a fixture gives the code rust-analyzer gives.'
  progress: '12-11: Kotlin''s keys for introduce variable, extract function and inline run rust-analyzer''s assists (Extract into variable, Extract into function, Inline variable or call) on the selection or caret, one undo step; the edits'' snippet tab stop (client capability snippetTextEdit) says where the new name is and it is renamed in place (InPlaceRename). RustDocumentTest: each of the three gives the code rust-analyzer gives, and the new name typed at both its uses. Left: CI, her PC.'
- id: IDE-108
  title: Parameter names before arguments in Rust
  area: ide
  status: pushed
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'rust-analyzer''s inlay hints of parameter kind as DocumentMarks.hints, with Kotlin''s looks and rules.'
  accept: 'RustDocumentTest: a call to fn f(width: u32) shows width: before its argument; a variable named width shows none.'
  progress: '12-11: rust-analyzer''s parameter-kind inlay hints (textDocument/inlayHint over the file, a moment after the text rests and again at its workspace/inlayHint/refresh) are DocumentMarks.hints, drawn and moved with edits as Kotlin''s; only parameter hints are worked out (the other kinds are off in its settings). RustDocumentTest: f(width, 4) shows height: before 4 and nothing before width, and the hint moves with text typed before it. Left: CI, her PC; the whole file is asked for, not its visible lines.'
- id: IDE-109
  title: Uses of the Rust name at the caret are marked
  area: ide
  status: pushed
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'textDocument/documentHighlight marks the uses of the name at the caret and their scrollbar ticks (DocumentMarks.stripes), as Kotlin''s do.'
  accept: 'RustDocumentTest: caret on a local marks its three uses; moving off clears them.'
  progress: '12-11: textDocument/documentHighlight at the caret (a short rest first) marks the uses and a scrollbar tick for each (DocumentMarks.stripes), cleared as the caret leaves or selects. Under a theme whose grammar colours Rust (every VS Code theme, her default GitHub Dark Default) the marks cannot go through keys (CodeEditor.colouredByKeys is false, so Kotlin''s markOver is a no-op there), so the view paints them in the theme''s word highlight (CodeEditor.uses, drawn as the find bar''s matches are); under a JetBrains scheme the same keys as Kotlin''s. Looked at: four n marked on a fixture in GitHub Dark Default. Ticks show where the theme styles the key, as Kotlin''s. RustDocumentTest: caret on a local marks its declaration and three uses, an empty line clears them. Left: CI, her PC.'
- id: IDE-110
  title: Usage counts above Rust declarations
  area: ide
  status: pushed
  priority: P1
  difficulty: 2
  model: sonnet
  deps: IDE-104
  spec: 'As Kotlin''s usage counts above declarations (DocumentMarks.visions), from rust-analyzer''s reference code lenses; a click lists them (IDE-104).'
  accept: 'RustDocumentTest: a function used twice shows 2 usages above it.'
  progress: '12-11: rust-analyzer''s reference lenses (textDocument/codeLens, each resolved; counts are the locations of its showReferences command, which it gives a client that declares the command) are DocumentMarks.visions in Kotlin''s row above the declaration ("2 usages", "no usages"), asked 400 ms after the text rests and at workspace/codeLens/refresh; a click is Find Usages on the name (IDE-104). Run, debug and implementations lenses are off in its settings. Looked at: a fixture in GitHub Dark Default, same row as Kotlin''s. RustDocumentTest: add_one used twice shows 2 usages, an unused function no usages, the click lists lines 8 and 9. Left: CI, her PC.'
- id: IDE-111
  title: Rust colours from analysis
  area: ide
  status: in-progress
  owner: dittoCODE thread "Add Rust rename and refactorings" (12-11)
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  spec: 'rust-analyzer''s semantic tokens colour Rust as Kotlin''s analysis colours Kotlin: macros, mutable bindings, unsafe calls, traits and types told apart, through the theme''s existing semantic colours. The grammar''s colours stay until the analysis answers, with no flicker; where analysis agrees with the grammar nothing changes.'
  progress: '12-11: done under VS Code themes (the default and every bundled one), JetBrains schemes next. Under a VS Code theme (the default), as VS Code with rust-analyzer colours Rust: textDocument/semanticTokens (augmentsSyntaxTokens, as VS Code asks) give each token a class (language, type, modifiers; SemanticTokenClasses), marked in the highlighter as an analysis'' marks are; the TextMate lexer lays each class''s style over the grammar''s, resolved as VS Code''s ColorThemeData.getTokenStyle does: the theme''s semanticTokenColors by selector score, else the default rules'' scopes (VS Code''s registry and rust-analyzer''s semanticTokenScopes, as `*.mutable` underlined) through its tokenColors, only where the theme turns semantic highlighting on. Marks move with edits until the next answer, so nothing flickers. Tests: RustColoursTest (each bundled VS Code theme: the mutable binding and macro call take its semantic styles, `let` keeps the grammar''s; Dark 2026 worked out by hand: underline, #569CD6; the open file coloured and its colours moving with an edit). Pictures in build/rust-colours. Left: JetBrains schemes (RustRover''s keys), her PC. 12-11 JetBrains schemes: each token laid on as the Rust plugin''s key (org.rust.*, RustKeys, fallbacks as intellij-rust''s RsColor), over the grammar''s key; Darcula and Default carry the plugin''s RustDarcula.xml and RustDefault.xml (MIT). Under Islands Dark: mut count underlined #BCA5C4, println! #4EADE5, let as the keyword (RustColoursTest). Left: her PC check.'
  accept: 'Picture test on a fixture per bundled theme: tokens the grammar cannot tell apart (a macro call, a mutable binding) take the theme''s colours; the rest unchanged.'
- id: IDE-112
  title: Rust speed measured against VS Code and written down
  area: ide
  status: open
  priority: P2
  difficulty: 2
  model: opus
  deps: IDE-101
  spec: 'docs/rust-support.md gets the numbers: compost opened in her installed exe, time to rust-analyzer loaded and to the first problems; hover, completion and definition p50 and p95 over 50 requests each; the same in VS Code on the same rust-analyzer. Anything dittoCODE adds over rust-analyzer''s own time is a bug.'
  accept: 'The numbers from her PC in the doc; dittoCODE within 5 ms of rust-analyzer''s own answer time at p95.'
- id: IDE-116
  title: 'Go to implementation in Kotlin and Rust'
  area: ide
  status: built (511e43e, installed 12-11 19:17 her time)
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'ella 12-11 (decision card in the Rust support thread: navigation VS Code and RustRover have that dittoCODE lacks, in every language, and type hints after let). Ctrl+Alt+B (IntelliJ''s key, the host keymap''s where bound) on an interface, trait, abstract or open member lists its implementations in Kotlin''s Find Usages list (one opens at once). Kotlin from its analysis; Rust from rust-analyzer''s textDocument/implementation.'
  accept: 'Kotlin: an interface with two classes lists both. Rust: a trait implemented by two structs lists both; Enter opens the chosen one.'
  progress: '12-11: Ctrl+Alt+B (IntelliJ''s GotoImplementation; VS Code''s Ctrl+F12, editor.action.goToImplementation; also in the editor menu) lists the implementations in the Find Usages list under "Implementations of <name>", one alone opened at once. Kotlin: KotlinUsages.implementations, the module''s classes that extend the class or interface (a library''s too) however far down, interfaces left out, and the non-abstract overrides of a member (GoToImplementationTest). Rust: rust-analyzer''s textDocument/implementation (RustDocumentTest: a trait''s two impls, its method''s two implementations, Enter opens the chosen one). Left: her PC. 12-11: built in 511e43e (D:\w\dittoCODE-install, 19:17); checked in the installed exe: its classes and all 8 key presets carry the command; smoke start off-screen clean (no snapshot exception).'
- id: IDE-117
  title: 'Parameter info in Kotlin and Rust'
  area: ide
  status: built (511e43e, installed 12-11 19:17 her time)
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'ella 12-11 (decision card in the Rust support thread: navigation VS Code and RustRover have that dittoCODE lacks, in every language, and type hints after let). Ctrl+P inside a call''s parentheses shows the callee''s parameters, the current one marked, following the caret, as IntelliJ''s; also shown as a call''s opening parenthesis is typed. Kotlin from its analysis; Rust from rust-analyzer''s textDocument/signatureHelp. One shared popup, the looks of hover.'
  accept: 'Kotlin and Rust: the caret after the first comma of a two-parameter call marks the second; Esc closes.'
  progress: '12-11: Ctrl+P (IntelliJ''s ParameterInfo; VS Code''s Ctrl+Shift+Space, editor.action.triggerParameterHints; also on typing a call''s opening parenthesis) shows above the line the callee''s signatures, its overloads too, the parameter the caret''s argument goes to in bold, the chosen overload in the text colour, as a hover tip looks. It follows the caret and the text, closes outside the call, on a selection and on Esc. Kotlin: KotlinParameterInfo from the file''s analysis (named arguments, varargs, defaults shown; KotlinParameterInfoTest). Rust: rust-analyzer''s textDocument/signatureHelp (RustDocumentTest). Left: her PC. 12-11: built in 511e43e (D:\w\dittoCODE-install, 19:17); checked in the installed exe: its classes and all 8 key presets carry the command; smoke start off-screen clean (no snapshot exception).'
- id: IDE-118
  title: 'Go to symbol in Kotlin and Rust'
  area: ide
  status: built (511e43e, installed 12-11 19:17 her time)
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'ella 12-11 (decision card in the Rust support thread: navigation VS Code and RustRover have that dittoCODE lacks, in every language, and type hints after let). Ctrl+Alt+Shift+N (IntelliJ''s; Ctrl+T in VS Code) asks for a name and lists matching declarations across the project as typed, fuzzy-matched, file and line beside, as Search Everywhere''s symbols. Kotlin from the project''s declarations; Rust from rust-analyzer''s workspace/symbol. Within budget: a list after each key in under 50 ms on compost.'
  accept: 'Typing a partial camel-case name lists the declaration in another file; Enter opens it at the name.'
  progress: '12-11: Ctrl+Alt+Shift+N (IntelliJ''s GotoSymbol; macOS Cmd+Alt+O; VS Code''s Ctrl+T, workbench.action.showAllSymbols) opens a popup over the editor: a name typed lists the project''s declarations it matches, letters at word starts or running on (GoToSymbolState sqAr, square_area by sqar; SymbolMatch), whole name first, then fewer runs, then from the start, then shorter; each with its kind''s mark as completion shows it, what holds it, and its file and line; Enter opens it at the name. Kotlin: KotlinSymbols parses each .kt/.kts once per size and time (not build, target or hidden directories), no locals; measured in the cloud: dittoCODE 17,059 symbols read in 2.3 s first, 44 ms again, 10 to 17 ms a key; moonshine-engine 83,264 in 7.1 s first, 15 to 20 ms a key. Rust: rust-analyzer''s workspace/symbol, all symbols of the workspace (not only types, as VS Code''s default), its own started for a Cargo.toml directory. Left: compost''s per-key time on her PC; her PC. 12-11: built in 511e43e (D:\w\dittoCODE-install, 19:17); checked in the installed exe: its classes and all 8 key presets carry the command; smoke start off-screen clean (no snapshot exception).'
- id: IDE-119
  title: 'File structure popup in every language'
  area: ide
  status: built (511e43e, installed 12-11 19:17 her time)
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  spec: 'ella 12-11 (decision card in the Rust support thread: navigation VS Code and RustRover have that dittoCODE lacks, in every language, and type hints after let). Ctrl+F12 (IntelliJ''s File Structure popup; VS Code''s Ctrl+Shift+O) lists the open file''s declarations as a tree, filtered as typed, the one at the caret chosen, Enter goes to it. A popup over the editor, not a panel: the dropped Structure view (12-09) brought back the Files title bar she removed. Kotlin from its analysis, Rust from rust-analyzer''s documentSymbol, JSON/YAML/Markdown/TOML from their own outlines.'
  accept: 'Kotlin, Rust, Markdown: the tree of a fixture file; typing filters it; Enter moves the caret to the declaration.'
  progress: '12-11: Ctrl+F12 (IntelliJ''s FileStructurePopup; KDE Ctrl+0; VS Code''s Ctrl+Shift+O, workbench.action.gotoSymbol) opens a popup over the editor: the file''s declarations as a tree, indented, each with its kind''s mark and its detail straight after its name (area(): Double, side: u32), the innermost at the caret chosen; typed letters keep matching declarations and those holding them (SymbolMatch), best match chosen; Enter puts the caret at the name, Escape closes. Kotlin: KotlinStructure from the file parsed alone (no locals; receivers, parameter types and written types shown). Rust: rust-analyzer''s hierarchical documentSymbol (impl blocks holding their functions). Markdown: MarkdownOutline (ATX and setext headings nested by level, none in fences). FileStructureTest, RustDocumentTest. JSON (and JSONC), YAML, TOML: DataOutlines, keys holding the keys of the objects they hold, an array''s objects by index, TOML tables holding their keys, marks o object, a array, p value. Left: her PC. 12-11: built in 511e43e (D:\w\dittoCODE-install, 19:17); checked in the installed exe: its classes and all 8 key presets carry the command; smoke start off-screen clean (no snapshot exception).'
- id: IDE-120
  title: 'Expand macro in Rust'
  area: ide
  status: built (511e43e, installed 12-11 19:17 her time)
  priority: P1
  difficulty: 1
  model: sonnet
  deps: none
  spec: 'ella 12-11 (decision card in the Rust support thread: navigation VS Code and RustRover have that dittoCODE lacks, in every language, and type hints after let). An action (Alt+Enter''s list and the editor menu) on a macro call shows its expansion, as rust-analyzer''s rust-analyzer/expandMacro gives it, read-only, Rust-coloured, in a popup the size of its text.'
  accept: 'A macro_rules call shows its expanded body.'
  progress: '12-11: on a macro call, Alt+Enter''s list ends with "Show recursive expansion of <name>!" (as RustRover''s) and the editor menu has Expand Macro: rust-analyzer''s rust-analyzer/expandMacro shown under the call''s line on the code''s own background, coloured as Rust, as wide and tall as its code up to 760 by 480 dp then scrolled, selectable to copy; it closes on Esc, a press outside, or as the caret or text moves (MacroExpansionState; RustDocumentTest). Left: her PC. 12-11: built in 511e43e (D:\w\dittoCODE-install, 19:17); checked in the installed exe: its classes and all 8 key presets carry the command; smoke start off-screen clean (no snapshot exception).'
- id: IDE-121
  title: 'Type hints after let in Rust and Kotlin'
  area: ide
  status: built (511e43e, installed 12-11 19:17 her time)
  priority: P1
  difficulty: 2
  model: sonnet
  deps: none
  spec: 'ella 12-11 (decision card in the Rust support thread: navigation VS Code and RustRover have that dittoCODE lacks, in every language, and type hints after let). Inferred types shown after a binding''s name where none is written (Rust: let x = ..., closure parameters; Kotlin: val/var), as RustRover and IntelliJ show them, with IDE-108''s hint looks and rules: not where the type is obvious from the right-hand side (a constructor call, a literal of its own type). Rust from rust-analyzer''s type inlay hints; Kotlin from its analysis.'
  accept: 'Rust: let v = vec![1u8] shows : Vec<u8>; let s = String::new() shows none. Kotlin: val n = list.size shows : Int; val p = Point(1, 2) shows none.'
  progress: '12-11: types drawn after a binding''s name, in the hints'' looks. Rust: rust-analyzer''s type inlay hints (let bindings, closure parameters and closures), hideNamedConstructor on, so String::new() shows none, and none where a binding is given a literal (= 5;, = "x";). RustDocumentTest: v: Vec<u8>, total: usize, |x: u8|; s and n none. Kotlin: KotlinParameterHints.types, every val/var with no type written, local or not, its type in short names as Specify Type writes it; none for a constructor call, a literal or an error type (TypeHintsTest: n: Int, firsts: List<Int>, pair: Pair<Int, String>; Point(1, 2), 5, "game" none). Left: her PC. 12-11: built in 511e43e (D:\w\dittoCODE-install, 19:17); checked in the installed exe: its classes and all 8 key presets carry the command; smoke start off-screen clean (no snapshot exception).'
- id: IDE-122
  title: 'Find in Files field: each letter typed replaced the query'
  area: ide
  status: built (511e43e, installed 12-11 19:17 her time)
  priority: P0
  difficulty: 1
  model: opus
  deps: none
  spec: 'Found 12-11 while building Go to Symbol: the field passed the host TextInput live = true with selection = the whole query, which TextInput applies again at every change of the value, so after each letter the query was selected and the next letter replaced it.'
  accept: 'Letters typed one after another, a frame between them, add up to the query (ProjectFindTypingTest, failing before the fix).'
  progress: '12-11: the field selects what was looked for last as it takes the keyboard (selectOnFocus), not at each key. Left: her PC. 12-11: built in 511e43e (D:\w\dittoCODE-install, 19:17); checked in the installed exe: its classes and all 8 key presets carry the command; smoke start off-screen clean (no snapshot exception).'
- id: IDE-123
  title: '"dittoCODE closed unexpectedly" on every launch'
  area: ide
  status: done
  owner: thread "Fix false closed-unexpectedly card" (12-11)
  priority: P0
  difficulty: 2
  model: opus
  deps: none
  spec: 'ella 12-11: every launch shows the card for a run that ended just now. Cause (tested): every report since 12-10 is the install loop''s warm run (directory D:\w\zz-scratch\installs), which starts the installed exe with --off-screen and stops it outright once it has started; its crash session sat in her apps\crashes\ide and her next launch reported it. An off-screen run is a check''s, never hers, and keeps nothing of hers (preferences, opening timings): its crash reports neither.'
  accept: 'A run ended outright is reported as the next opens; one off the screen ended outright leaves nothing in the crash reports (IdeCrashReportsTest, failing before the fix). On her PC: after an install and its warm run, her launch shows no card.'
  landed: 8f5ebf7
  built: '8f5ebf7 installed on her PC 12-11 17:48 her time (D:\w\dittoCODE-install\ditto-ide.exe). Checked there: the install''s warm run (pid 14388) was stopped by taskkill /F at 17:48:52 and left no session in apps\crashes\ide\running. The session of the 17:28 warm run (pid 9720, from before the fix) is still there and shows once more as she next opens it.'
- id: IDE-124
  title: 'Crash at start: Find in Files state read by a composition older than it'
  area: ide
  status: built (511e43e, installed 12-11 19:17 her time)
  priority: P0
  difficulty: 1
  model: opus
  deps: none
  spec: 'Smoke run of 8f5ebf7 on her PC: IllegalStateException "Reading a state that was created after the snapshot was taken" at ProjectFindState.drawnBy from ProjectFindPopup in the files panel (FilesPanel IdeLayer). Cause (reproduced): the host reads a file it opens off the interface''s thread (HostDocuments opensOn), and the first open made the context''s IdeCode, its Find in Files state with it, there, while the files panel''s composition ran with an older snapshot. Older than the navigation rows (IdeCode has been made by the first open since the module API).'
  accept: 'IdeCodeThreadsTest: the IDE''s code made on another thread while a frame of the IDE''s layer composes leaves Find in Files readable (failed before the fix with the smoke run''s exception). ditto-ide-app IdeWindowTest passes.'
  progress: '12-11: IdeCode.opened, used by the host''s open, makes the context''s IdeCode on the interface''s thread (ditto.ide.onInterfaceThread) where it is not made yet; made already, it is used as it is. Reverted at once: the ditto-ide-app IdeWindowTest host''s files no longer opened (run 48831062801); being fixed. Fixed instead where it is read: the IDE''s layer takes the code outside the composition (produceState), so a composition draws Find in Files only once the code is older than its snapshot; opening stays as the host does it. 12-11: built in 511e43e (D:\w\dittoCODE-install, 19:17); checked in the installed exe: its classes and all 8 key presets carry the command; smoke start off-screen clean (no snapshot exception).'
- id: IDE-83
  title: dittoCODE's own shader editor (no moonshine), with input values and a render preview
  area: ide
  status: blocked
  blocked: Parked by the owner, 12-09 13:34 ("park the separate shader editor stuff for now").
  priority: P2
  difficulty: 5
  model: opus
  risk: Needs a standalone rendering piece; a GPU hang must not take the IDE down.
  files: ditto-ide (Slang language support stays reusable), a new shader editor module
  spec: '12-09: "dittoCODE having a shader editor functionality without touching moonshine directly, depending on some rendering piece at most"; "that includes input values, render preview etc."; "shader development inherently requires preview"; "preview needs to be able to be toggled off and we need to not run into IDE freeze-up situations if we load an impossibly complex shader". So: parameter values edited beside the code; a preview that can be turned off; compile and render off the UI thread, with a time budget, cancellable; a GPU hang or TDR never takes the IDE down. A host program (moonshine) builds its engine-specific shader editor module on these libraries.'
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
  spec: '12-02: "miles from instant"; second and third starts are no faster. Inside the app: JVM flags, one class/AOT archive beside the exe or in it (never AppData; ~/.moonshine small files only), class loading, Compose/Skia init, Vulkan device and swapchain, first frame, workspace open, Gradle model read async and off the critical path, analysis start off it. No hacks, no fake splash. Launcher and unpacking are IDE-20.'
  notes: '12-02 b396c1af: Java 21''s archive was good only at the path packaging made it at (moved: 1,172 classes from it, 5,329 from jars), so no warm start used it; the IDE is now on the pinned Java 25 with an AOT cache trained at packaging, which holds when moved if file times are kept (17,878 from it). Cloud window drawn 2.06 to 1.52 s. bf0f2815: the opening card is made on its own thread and the start no longer waits for it (every program with the card), 1.43 to 1.23 s. Class loading on the critical path is now from the cache; what is left in the cloud (main to window drawn, ~0.75 s) is cold code and native set-up: window made 140 ms, GL surface 100 ms, first composition 190 ms, first layout 105 ms. fed89185: code fonts'' faces found once a process, the first off the interface thread, 1.35 to 1.24 s. Sampled rest of the first screen (cloud): first layout 18%, X11 surface lock and theme read 14% (Linux only), tab bar icons 11% (5% is Skia''s first colour filter), file tree 6% (listing and .gitignore on the interface thread), code view 6%. Waiting on her PC''s timeline (measure.ps1) to pick the next cut there. 12-02 22:33 on: --timed on Linux read high by a different 0-1 s every boot (Java''s process start rounds the boot time to the second): 254 ms on 12-02, so 1.24 s is not comparable. ProcessAge reads /proc; the editor''s StartTimes too. Cloud, by an outside clock: window drawn 1.38-1.77 s, main 0.29-0.39 s (JVM with its cache made 0.27-0.33 s). An AOT cache without class linking: window 0.5-0.9 s later, rejected. 12-03: moonshine''s native libraries load from one place (toolkit-libraries NativeLibraries): an app''s own directory, named by its launcher; no copy to the temporary directory. Crash reports step 91 to 51 ms (15 alternating runs, outside clock); window drawn unchanged within the cloud''s noise (1303 vs 1347 ms median). 12-03 d10d161f (first composition, traced by composable in the cloud): logo drawn once for every window and title bar, not twice (120-200 ms on the interface thread); a Markdown file given parsed on its own thread as the window opens (60-93 ms). Window drawn, 30 starts each: median 1299 to 1240 ms, fastest 1101 to 975 ms; first picture identical. Left, measured by sampling the interface thread: first layout 140-190 ms, cold text layout spread over many paragraphs, no single cut; GL surface (EGL display and context) about 80 ms at window creation. 12-03 b9b2d54f: on Linux the interface''s OpenGL context (EGL display and context) is made on its own thread while the first window is composed: window drawn median 1159 to 1120 ms, fastest 1000 to 960 ms (30 starts each, own clock); first picture identical. LWJGL is handed libEGL, as its own library search deadlocked against AWT''s loading (PLAT-12). Windows half (WGL context on a hidden popup of its own) on branch claude/project-thread-hp3u8t (8c2668e0), waiting for a run on her PC before it lands. Next: first layout. 12-07: Windows half of the GL context landed 13735e1a (her PC, hidden start: level with the installed IDE, first 2184 vs 2112 ms, warm about 1650 vs 1700). Logo drawn off the interface thread measured as noise (1090 vs 1085 ms), dropped. First layout with a Kotlin file is about 40 ms (the 140-190 ms was Markdown starts, which load about 900 classes the class cache lacks). Window made to drawn sampled: the file tree''s listing was about 12% of the interface thread there, from git''s ignore rules looked up again per entry; read once a directory (GitIgnore.within): same rows, 26-40 to 7-10 ms, window drawn median 1599 to 1549 ms (30 starts each). 12-07 (dev c3929a4c, cloud, 10 starts): JVM to main 320 ms, directory opened 600, window made 970, window drawn 1595 ms median. 17,811 classes come from the AOT cache (preloaded in the first 0.3 s), about 130 from jars before the window. From directory opened to window drawn the interface thread waited for a core as long as it ran (about 350 ms each, /proc schedstat): the Kotlin analysis, TextMate, coroutine workers and the JIT compilers keep the 4 cores busy, and the IDE never raised its interface thread (only the editor did). UiThreadPriority moved into toolkit-ui, raised as runApplication starts and every frame, for every app on the toolkit (Linux by RealtimeKit, Windows above normal, macOS user-interactive): window drawn median 1650 to 1389 ms, fastest 1409 to 1219 (19 starts each, RealtimeKit running). Window icon converted to Skia whole, same bytes: 8-10 ms to under 1 ms (within noise of a start). Serial GC: 150 ms slower, dropped. Background work held until the first picture (coordinator 12-07): the Kotlin analysis'' threads held until an application''s first picture, with the interface thread raised: window drawn mean 1308 vs 1295 ms (38 starts each, sd 97-123), no measurable gain, not landed. TextMate cannot be held: the code theme is published once its grammars are ready, so the first picture would change.'
  splash: '12-09 the owner: the splash stays on screen after the app opens. Host 128a64d: the launcher passes a claim channel (named pipe / Unix socket) and the IDE says close at its first frame; replaced finding the launcher by its depth in the process chain. LauncherSplashTest with real windows passes on Linux and Windows CI. Ships with host 0.7.1 from dev.'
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
  spec: '12-06 18:25: "Fix the gradle-related code resolution issues: it''s still bad." Follows IDE-24 (repo 0 errors); her roshandatingsim not yet checked.'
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
  note: 'Part 1 landed d5ea64f: analyses stop where text or build changed, one Gradle run for both models; warm: model 4.4-5.7 -> 3.7-5.3 s, analysis with model 21.7 -> 13.6-15.6 s (docs/ide-performance.md). 6d05301: trees of unchanged files kept across analyses, warm analysis after an edit 2.2-2.5 -> 1.4-1.6 s. First code-view frame (test JVM, warm window): 230 ms cold, a third class loading, the rest cold code spread through Compose, no single cause; the 600 ms seen in the benchmark is the directory''s tree and the file in one frame. Remaining: on-demand analysis (Kotlin Analysis API, IDE-11), parser environment for folds made at start (start thread), first code view frame 600 ms (class archive, start work).'
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  spec: '12-06 18:25: "gradle resolution very slow, kotlin resolution in general slow, we need basic interaction loaded INSTANTANEOUSLY and then the rest to load as fast as physics/k2 allows." Typing, caret, selection, lexer colours, folding, find and file navigation never wait on Gradle or analysis; analysis keeps what has not changed (docs/ide-performance.md open items).'
  accept: 'Measured (docs/ide-performance.md): editing works in the first frame with Gradle read and analysis pending; Gradle model read and first analysis times before and after, both lower.'
- id: IDE-32
  title: 'ALL supported languages have basic interactions working'
  area: ide
  status: done
  landed_note: 'ce3040b, 6c8322f, 8cecb19, 1d23635; Slang errors moved to IDE-90'
  owner: 'IDE start thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJwGJ9nsuSYi6ABx3snABhV), from Jfx2 12-09'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  spec: '12-06 18:25: "ALL supported languages etc. need basic interactions working." Per language: colours, comment toggle, brace matching, folding, indent, find, go to where the language has names.'
  accept: 'A table per language in docs of what works, tested per language; every gap fixed.'
- id: IDE-90
  title: 'Slang errors in the editor, from Slang''s own language server (slangd) bundled'
  area: ide
  status: done
  landed_note: '9fac22a; smokeSlangd runs locally on each system, CI left as it is, her choice 12-09'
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
  status: done
  landed_note: 'd36e6d7, d2286d5, ff97ee9, 94f52be, c8fd8d6, 3bce4ff, 86f266e, a54e3f6'
  owner: 'IDE-57/IDE-31 thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ8VqBpf18qvE2YTPqfZzS5x)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-06 18:25: "Support TOML". Lexer, colours, folding, structure, basic interactions; gradle/libs.versions.toml as the first use.'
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
  spec: '12-06 18:25: "Support csv/tsv with a proper table view (togglable to edit source view) with search tools etc. a la dataspell".'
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
  spec: '12-06 18:25: "Support Rust PROPERLY, not just basic syntax highlighting". Through rust-analyzer as the person''s toolchain runs it (no settings), as IntelliJ''s RustRover does.'
  accept: 'Test on a Cargo fixture: go to definition, completion, problems and hover from rust-analyzer; nothing needed but cargo on PATH.'
  done: 'dittoCODE 894f849 (problems, hover, go to definition, completion with use lines), a4678f7 (toolchain''s rust-analyzer else the shipped one), 3ea1676 (ships rust-analyzer 2026-12-07); docs/rust-support.md'
- id: IDE-38
  title: 'The file tree shows Gradle source and test source directories (not green)'
  area: ide
  status: done
  landed_note: '4d41a52'
  owner: 'IDE start and splash thread (JwGJ)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  spec: '12-06 18:25: "no indication in file tree of dirs marked as gradle source set or test source set (e.g. intellij makes their icons green; i don''t like green here)".'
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
  spec: '12-06 18:25: "Default bindings experience: missing config in user dir, aka new user, should prompt for a preset to start with (moonshine, IDEA, vscode). moonshine defaults need to look more like MY (ella/isycat''s) intellij bindings rather than stock intellij, e.g. search etc. with more windowsy binds, not complex obscure alt+f7 shit". Keymap in the shared PersonKeymap (ED-15).'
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
  spec: '12-06 18:25: "confirm support and good performance for giant yaml/json/toml/md".'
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
  spec: '12-09 23:30: dittoCODE frozen with Open recent open. Dumps of the frozen process: no thread busy, no frame asked of the refresh clock.'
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
  spec: '12-07 14:09: "I have also created https://github.com/isycat/dittoCODE for the IDE: to contain the standalone and module itself. We need to rebrand the IDE for this as well. ditto-ide, dittoCODE branding/naming, 2 line stylized on splash screen etc. small text "ditto" large text colored "CODE" next line." Move list: docs/ide-separation.md. After IDE-42.'
  notes: '12-07: the program is dittoCODE (ditto-ide, two-line card, a C mark until the owner gives a logo). Next: modules/packages to ditto-ide/ditto.ide, then the move into isycat/dittoCODE after IDE-42. 12-07 night plan: the libraries publish to https://repo.isycat.com/ through GitHub Actions (group com.isycat; artifacts editor-module-host and editor-module-frame, renamed in 5d62712c), with a README onboarding guide; dittoCODE takes them first, then moonshine takes the artifacts in place of its copies.'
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
  spec: '12-07 14:09: "In future we should move stuff like keybindings, the contextualizable ctrl+space action thing, quick lists, quick actions, etc. into submodules of this thing." Later, not now. 12-07 14:14: "in future stuff to move to generic host includes the settings panel too".'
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
  spec: '12-07 20:55: "Markdown: Our spacing doesnt match other renderers. I think we should use github as a good minimum. It doesnt have great feature coverage but it does look good".'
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
  spec: '12-08 01:37: ''We need the IDE core, the editor module, to be multiplatform and native BTW. Moonshine and the host etc need to support this. The host and frame need to also be multiplatform. We need editor modules to be native or JVM and/or multiplatform and moonshine and other apps using the host setup need to support that as well. Some of apps (e.g. Dittocad) are multiplatform including webassembly. Moonshine should also consume the editor module via gradle repo.isycat.com. The standalone is obviously a standalone app and that part must not be published to maven''. ditto-ide-module (the code editor: editing, colouring, folds, files, search) in commonMain for JVM, native and wasm. Kotlin analysis uses the Kotlin compiler, which runs only on the JVM: it stays a JVM service the editor talks to through an interface (in-process on JVM, a JVM helper process for native; none on wasm).'
  accept: 'Code editor module builds and its tests pass on JVM, native and wasm; native dittoCODE opens and colours a Kotlin file with resolution through the JVM service.'
- id: IDE-78
  title: 'Ctrl held over a Markdown link shows it as a link, with the hand'
  area: ide
  status: done
  owner: 'Markdown Ctrl+hover thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3G9hu4TKd1fAPkvbjbN36g)'
  priority: P0
  difficulty: 2
  model: opus
  spec: '12-09 12:04: "markdown: still no cursor change when i hold ctrl over a link, or change to the link visually". Feedback, affordance, consistency: as Ctrl over a name in code (IDE-29).'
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
  spec: '12-09 12:34: "bad rendering fail, no other markdown renderer does this" / "the text overflow i mean": code block lines ran past the blocks right edge.'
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
  status: done
  landed_note: 'e5f5863'
  owner: 'IDE start and splash thread (JwGJ)'
  priority: P1
  difficulty: 2
  model: opus
  spec: 'IDE-31 measured folds 1.0 to 1.1 s after the file shows: KotlinParsing made its compiler environment (0.7 s) on first use, then its first, cold parse (0.4 s).'
  accept: 'A Gradle directory makes the parser''s environment once the first window has drawn; a file opened with the window parses as before. StartInteractionBenchmark with -Pditto.ide.bench.delay (the file opened 4 s after the directory): folds after the file shows, before and after.'
- id: IDE-87
  title: 'A README directory start: the Markdown live view draws its plain lines without composing a text per line'
  area: ide
  status: done
  landed_note: 'fc4ee93'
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
  spec: 'Coordinator 12-09 20:47 (from IDE-35 "structure"): an IDE-wide panel, its own editor module (modularity rule), fed by every language. Bar against IntelliJ''s Structure and VS Code''s Outline: follow the caret, filtering, sort, instant updates while typing. Not requested by the owner (12-09 22:31): dropped.'
  notes: 'Dropped 12-09: the owner never asked for a structure view, and its tab strip brought back the Files title bar she had removed. Reverted on dev (2790caf, 1609f81, 3b1ad63, c1446aa; the TOML typing fix 36b5687 stays). The host panel-command work was not landed.'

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

# Rows moved from the game engine's backlog on 12-10 (host, frame and IDE work, done ones kept as history).
- id: IDE-THEME-CAPTURES
  title: The IDE's theme captures of Markdown fold links alike on every run
  area: tests
  status: done
  commit: 'dittoCODE 73bb2ae'
  reopened: '12-10: back to open, no live thread works it (the cheap-backlog thread B1mq is resolved; was owned by: GATE-TIME thread). Work done so far stays in its notes.'
  owner: 'CSV tables thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3CEswU4WREudktu8pJX7z2)'
  priority: P2
  roadmap: P1 fast gate and runners
  difficulty: 2
  model: opus
  risk: 'Low: a capture''s determinism.'
  files: moonshine-ide
  spec: 'The IDE theme Markdown captures (purple, dracula, green) fold their links differently from run to run on the same code.'
  accept: 'Each capture is identical from run to run at one commit.'
  result: '12-03: cause tested. The editor finds a language''s fold regions off the interface''s thread, and ThemeImportTest saved each capture once highlighting had caught up, sometimes before the regions came and collapsed Markdown''s long link addresses. Three runs on dev differed in 6 of the 10 Markdown captures, links folded in one and not in another. The test now draws until the first regions are given (5d4d433e9 locally). Three runs with it: every Markdown capture''s links fold alike. Left: 3 of 63 captures still differ by the caret alone, which blinks on a real-time 530 ms delay, not the scene''s clock.'
  done: '12-10: in dittoCODE (ThemeImportTest moved there; the fold wait was in already). Two runs differed in 9 of 63: the caret phase and Kotlin one line apart after folding. The test scrolls again once regions fold, draws until nothing moves, shows the caret afresh: 3 runs, all 63 identical.'
- id: IDE-F2-FREEZE
  title: The standalone IDE froze drawing a file after F2
  area: ide
  status: done
  done: 'e1095fdb6. Timings before and after, one 16-char-unit run with no tokens: 10k chars 294 ms to 23 ms, 20k chars 1108 ms to 10 ms; 40-char token runs 20-43 ms either way. Whether this is what froze her PC is unconfirmed until ide-hang dumps or her report say so.'
  owner: cheap-backlog thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  risk: Low.
  files: moonshine-ide ShapedText.kt, ShapedTextTest.kt
  spec: 'The owner''s installed IDE (51f77b64f) froze with a file selected. Three dumps show the UI thread at 100% CPU in CodeShaper.Collector.finish (ShapedText.kt:174), not deadlocked. Cause: finish looked through every glyph of the run for each cluster, so a very long line took time in the square of its length. Each glyph is now placed in its cluster once. The test below fails on the old code.'
  accept: ShapedTextTest.aVeryLongLineIsShapedInTimeInStepWithItsLength fails on the old code and passes.
- id: IDE-PREVIEW-TAB
  title: A click on a file opens a preview tab the next click replaces
  area: ide
  status: done
  owner: cheap-backlog thread
  priority: P1
  roadmap: P2 IDE (code editors)
  done: 'A click in the file pane opens a preview tab (italic name) that the next click replaces; a click in its code, typing, or a second click on the file keeps it; scrolling does not (IdeWindowTest). A click on the tab itself takes the keyboard into its code, which keeps it.'
  commit: 14ce4d181
  difficulty: 2
  model: sonnet
  risk: 'Low-medium: what counts as use (click in content, typing, edit) must not include scrolling.'
  files: moonshine-ide-app Workspace.kt, tab strip, IdeWindowTest
  spec: '11-25: every click on a file opens a new tab. docs/ux-standards.md W13: the click opens a transient
    preview tab (italic name) that the next click replaces; it turns permanent on a click in its content, typing, an
    edit, or a double click on the tab or the entry. Scrolling does not.'
  accept: UI test the first click opens one preview tab, a second file's click replaces it, a scroll leaves it a preview, a click in the text makes it permanent and the next file opens beside it.
- id: IDE-BIGFILE-KEY
  title: Typing into a big file costs no more than into a small one
  area: ide
  status: done
  owner: IDE-08 usage counts thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQWtCrPmnxytdsdJpGWhXma4)
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  files: moonshine-ide Folding.kt (Folds, FoldRows), CodeView.kt (fold markers, fold finding), TextBuffer.kt (placeOf)
  spec: 'Found by LONG-LINE-COLOURED-KEY (11-30): a key into 5 MB of short JSON lines took 36-48 ms in the cloud, and on
    her PC (35caa3f1c) a 42 ms key and a 55 ms slowest frame. Typing into large files must not cost more as the file grows.'
  accept: A key and an idle frame in 5 MB of short lines cost what they do in 50 KB, measured on the view's thread.
  done: 'With a big file''s folds found (28 k in 5 MB of JSON), every frame looked at every fold to draw the gutter''s
    markers, every key moved every fold and expanded none of them by a pass over all, the rows were worked out over every
    line where any was collapsed, taking found folds was a pass over all on the view''s thread (27 ms), and a place from
    an offset worked out every line''s start to the end. Now the folds'' ends are kept in order with a Fenwick tree of
    line shifts, so an edit moves only the ends on the lines it touched; markers are drawn for the folds on the lines in
    sight; the rows search the folded rows; folds are found and put in order off the view''s thread. UI-thread CPU,
    cloud, 50 KB vs 5 MB with its folds: a key 5.6 vs 5.8 ms (was 6 vs 11), an idle frame 1.6 vs 2.0 ms (was 2 vs 6),
    folds taken 1.6 vs 1.9 ms (was 2 vs 27). Checked against a model over 3,000 random edits (FoldsUnderEditsTest).
    Left over: with most of a big file''s folds collapsed, each key still works the folded rows out again (3.5 ms with
    28 k collapsed). The test scene''s frames were never freed until a collection (4 MB each); renderUntil frees them.'
  commit: see the commit that keeps folds'' ends in a tree of shifts
- id: IDE-01
  title: 'Alt+Enter: De Morgan'
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  risk: Low.
  files: moonshine-ide (Kotlin intentions)
  spec: Invert a boolean expression by De Morgan's law, as IntelliJ's intention.
  accept: Test cases for &&, ||, negations and parentheses; the test compiles the result with the IDE's Kotlin analysis
    and finds no errors.
  done: 'DeMorgansLaw in KotlinIntentions (a port of IntelliJ''s ConvertBinaryExpressionWithDemorgansLawIntention): 47 offers and 47 results of IntelliJ''s own in the conformance corpus match exactly, and DeMorgansLawTest (IntentionRun helper: each result read by the IDE''s analysis with no error).'
  commit: 53d0ea6fa
- id: IDE-02
  title: 'Alt+Enter: ''when'' to ''if'' and back'
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  risk: Low.
  files: moonshine-ide
  spec: Convert a when with conditions to an if chain and back.
  accept: Round-trip tests; the test compiles the result with the IDE's Kotlin analysis and finds no errors.
  done: 'WhenToIf and IfToWhen in KotlinIntentions: IntelliJ''s own offers (3,679 across the conformance corpus) and its 7 when-to-if results match exactly, 0 differ; WhenIfTest has 14 cases (subjects, in/is, blocks, an if body, else-if chains from any if in them, round trip) each read by the IDE''s analysis with no error. The if-to-when results are not in IntelliJ''s dump; they are checked by the analysis and the round trip.'
  commit: 938abcbdf
- id: IDE-03
  title: 'Alt+Enter: add import for an unresolved name'
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  risk: 'Medium: index lookups.'
  files: moonshine-ide
  spec: Offer imports for an unresolved reference from the project and libraries, sorted by likelihood.
  accept: 'Test: unresolved Vec3 offers moonshine''s import; import placed sorted.'
  done: 'Alt+Enter on an unresolved name offers Import ''pkg.Name'' (a chooser where several): the project''s other files'' top-level classes, functions and properties first, then library and JDK public classes (KotlinImportIndex: each jar or directory read once, kept by short name; JDK java and javax), ranked by packages the file already imports from, moonshine, kotlin, java.util/io/nio/time, then the rest. The import goes where IntelliJ''s layout puts it, sorted among the file''s. AddImportTest: unresolved Vec3 offers moonshine.math.Vec3 (type and constructor call), sorted placement, JDK and stdlib classes, a chooser for several, nothing for a resolved or unknown name.'
  commit: 6fc616728
- id: IDE-04
  title: 'Alt+Enter: string concatenation to template'
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  risk: Low.
  files: moonshine-ide
  spec: Convert "a" + x + "b" to a string template and back.
  accept: Tests (each result compiled by the IDE's analysis with no errors) including escapes and expressions.
  done: 'ConcatenationToTemplate (the intention and the inspection fix IntelliJ lists beside it) and TemplateToConcatenation in KotlinIntentions: all 534 + 27 offers and the 13 results IntelliJ gives in the conformance corpus match exactly (0 differ); ConcatenationTemplateTest has 12 cases (escapes, $ and quotes, chars and numbers, braces before identifier characters, parentheses, empty-string prefix) each read by the IDE''s analysis with no error. Raw strings are left as they are.'
  commit: 2abe50aa3
- id: IDE-05
  title: 'Alt+Enter: scope functions'
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  risk: Medium.
  files: moonshine-ide
  spec: Convert between let/run/apply/also and plain code, as IntelliJ's intentions.
  accept: Tests per conversion; result compiles and behaves the same.
  done: 'Convert to with, run, also and apply in KotlinIntentions (the four scope intentions IntelliJ lists; its dump has no let-to-run style conversions): all 3,861 offers and 3,664 results and carets in the conformance corpus match IntelliJ (0 differ); ScopeFunctionTest has 9 cases, each result read by the IDE''s analysis with no error. One rule is read from IntelliJ''s results, not from its code: a statement whose receiver is a local declared earlier in the block is laid out over lines (the corpus has one such case).'
  commit: 2cb77c5e7
- id: IDE-06
  title: 'Alt+Enter: quick fixes for common errors'
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  risk: Medium.
  files: moonshine-ide
  spec: Fixes for the commonest compiler errors (missing return type, type mismatch casts, unused variable, missing override).
  accept: Test per fix.
  done: 'Alt+Enter offers, as errors or inspection fixes where the caret is on the finding, Remove redundant cast, Remove unnecessary non-null assertion (!!), Remove variable (keeps an initializer that does something), Change to ''val'' (a local var never assigned again), Add ''override'' modifier (VIRTUAL_MEMBER_HIDDEN), Cast expression to the declared type, Change type of the declaration (initializer and return mismatches); Specify return type explicitly was there. QuickFixTest has a test per fix, each result re-analysed error-free; offers match IntelliJ''s in the conformance corpus (0 of 3102 carets differ).'
  commit: f132db7dc
- id: IDE-07
  title: Parameter-name hints
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  risk: Medium.
  files: moonshine-ide
  spec: Inline hints naming arguments for literals and nulls, as IntelliJ.
  accept: Snapshot tests; typing cost unchanged (caret test timing).
  done: 'Parameter-name hints before literal arguments (numbers, characters, true/false, null, strings without templates, negated numbers) of Kotlin calls whose parameter names are fixed, drawn as dimmed chips in no column of the text (LaidLine hint runs: the text after one is further across, carets, clicks, selections and brackets still go by columns). Read by the Kotlin analysis on its own thread with the colouring, kept by the document and moved with edits like the compiler''s marks, so typing costs what it did: a line without hints is laid out and cached exactly as before (LineLayouts keys by hints too). Named, lambda, spread and vararg arguments get none; soft-wrapped views count a hint''s cells in their rows (WrapRows wraps a line again where its hints change; FoldRows follow its version; a row that begins at a hinted argument begins with its hint, LaidLine.xStart; picture /mnt/project-files/ide/parameter-hints-wrapped.png). ParameterHintsTest (which arguments), LineHintsTest (layout, caret and click columns, cache, wrapping), HintsInViewTest (drawn view; picture /mnt/project-files/ide/parameter-hints.png). IntelliJ''s own hint list is not in the conformance dump, so the rule is the spec''s (literals and null), not a parity-checked one.'
  commit: 52946e99e
- id: IDE-08
  title: '"N usages" above declarations'
  area: ide
  status: done
  owner: IDE-08 usage counts thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQWtCrPmnxytdsdJpGWhXma4)
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  files: moonshine-ide BlockRows.kt, CodeView.kt, CodeDocuments.kt, kotlin/KotlinUsages.kt, KotlinColouring.kt, KotlinAnalysis.kt
  spec: A count of usages above each declaration, clickable to list them, computed off the interface thread.
  accept: Test counts; no frame over 16 ms while typing.
  done: 'As IntelliJ''s code vision: "no usages", "1 usage", "N usages" on a dimmed row of its own above each class,
    function and property (members and top level; not locals, enum entries, companions), counted across the module
    from one analysis of it, once the text and its colours settle, on the analysis thread, giving way to colouring
    (a count stops as a colouring waits). The rows are a BlockRows over the folded rows, so carets, scrolling, clicks
    and folds count them; the line at the top stays put as the counts come. A click lists the declaration''s usages as
    Find Usages does. UI-thread CPU, cloud, 2,000 declarations: a key 4.3 ms with counts shown, as without; the counts
    coming 5.6 ms. Left over: the counts move with each edit by a pass over them (as problems and hints do), and
    operators'' uses (a plus for plus()) are not counted.'
  commit: see the commit that shows usage counts above declarations
- id: IDE-08b
  title: Operator usage counts; marks, hints and folds moved locally per edit
  area: ide
  status: done
  owner: IDE-08 usage counts thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQWtCrPmnxytdsdJpGWhXma4)
  priority: P2
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  files: moonshine-ide kotlin/KotlinAnalysis.kt, KotlinUsages.kt, Highlighting.kt, Folding.kt, CodeView.kt, CodeDocuments.kt
  spec: Count operator uses (plus, get, invoke, delegates and the rest) as IntelliJ does; counts, problems and hints
    move with each edit only near it; collapsed folds not rebuilt on every key (3.5 ms with 28 k collapsed); 5 MB JSON
    in short lines, wrap off, under 16 ms for the slowest frame and a key (her PC 17.5 / 19.1 ms at f9fa5efc0).
  accept: Tests; per-key cost independent of the number of marks, hints, counts and collapsed folds.
  done: 'Operator uses count where the compiler resolved an operator function (signs, index brackets, an implicit
    invoke''s arguments, a delegate''s by), listed by Find Usages, left by rename (KotlinUsageCountsTest). Problems, hints
    and usage counts are an Anchored store: an edit moves those on its lines one by one and those after it by a Fenwick
    tree over their lines; the view asks only for those on the lines it shows (AnchoredTest checks thousands of random
    edits against each moved alone). Collapsed folds: the folded rows are kept and only those on an edit''s lines are
    chained and wrapped again; 27,907 collapsed, a key 5.9 to 2.2 ms UI CPU (FoldsUnderEditsTest checks kept rows
    against fresh ones). 5 MB JSON in short lines: 32 lines or more to colour go to the reader thread, so the view no
    longer lexes in its frames. Her PC''s idle run at e4d8300 (/mnt/project-files/perf/ide-longline-6.txt): 5 MB JSON
    in short lines, wrap off, slowest frame 4.95 ms and a key 4.33 ms (from 17.5 / 19.1); every 5 MB case under 16 ms.
    In the cloud''s headless scene a still frame of anti-aliased text is 8 ms of UI CPU (the software rasteriser),
    which her PC does far faster. Left over: BlockRows
    and WrapRows still take a pass over their lines (a few thousand ints) per edit.'
  commit: see the commits titled IDE-08b
- id: IDE-09
  title: 'Kotlin refactoring: extract variable'
  area: ide
  status: done
  done: 'Done 11-30: engine dd9ac3c (IntelliJ K2 port, 212/217 of its cases exact, 5 deviations listed in the test), editor
    command b9354b895 (Ctrl+Alt+V, menu, lists with preview, one undo step, name typed in place).'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  risk: Code transformation correctness.
  files: moonshine-ide
  spec: Extract variable with a preview and one undo step.
  accept: Tests; results compiled by the IDE's analysis with no errors.
- id: IDE-09b
  title: 'Kotlin refactoring: extract function'
  area: ide
  status: done
  owner: Add Kotlin extract variable to the IDE thread
  done: 'Done 12-01: 5999a51 (IntelliJ K2 port, Ctrl+Alt+M: expressions, then where it goes, problems listed first, one undo step, the name typed in place; 304 of IntelliJ''s 386 cases the same, the other 82 in known-differences.txt, which only shrinks), ee2e44c and 175d84d (moonshine-ide unit tests 232 -> 165 s of processor time).'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  risk: Code transformation correctness.
  files: moonshine-ide
  spec: Extract function with a preview and one undo step.
  accept: Tests; results compiled by the IDE's analysis with no errors.
- id: IDE-FIR-2320
  title: The IDE's Kotlin analysis on the 2.3.20 compiler (FIR API)
  area: ide
  status: done
  owner: Add Kotlin extract variable to the IDE thread
  done: 'Done 12-01: 57ec505 (games-kotlin 2.3.20; the IDE''s analysis, the shader check, the particle compiler and the behaviour rewrites on its FIR API; three 2.3.20 behaviour changes followed: extension-less light-tree sources read as scripts, initializer mismatches reported on `=`, local classes'' members `isLocal`).'
  priority: P2
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  files: moonshine-ide KotlinAnalysis.kt, ShaderAnalysis.kt, KotlinParsing.kt; moonshine-shader-dsl ShaderCompiler.kt; gradle/libs.versions.toml
  spec: 'Port the code built on the compiler''s FIR API to Kotlin 2.3.20 (25 errors in 4 files, 84142bf93): FirJvmSessionFactory''s session signatures, ModuleCompilerAnalyzedOutput, createPendingReporter, FirResult. Then bump games-kotlin to 2.3.20, which unblocks GAME-COMPILE-CANCEL.'
  accept: 'Everything compiles on 2.3.20; the IDE''s conformance tests (introduce variable, extract function, colouring, carets, intentions) pass as before.'
- id: IDE-09e
  title: Extract function and extract variable the same as IntelliJ in every case
  area: ide
  status: done
  owner: Add Kotlin extract variable to the IDE thread
  priority: P2
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  files: moonshine-ide KotlinExtract*.kt, KotlinExtraction*.kt, KotlinIntroduceVariable.kt
  progress: 'Done (455aea7): extract function 377 of 386 the same as IntelliJ, introduce variable 217 of 217. The 8 that need Java sources are IDE-JAVA-SOURCES; commentPlacement stays a known difference (IntelliJ''s whitespace merging, which its sources alone do not show). Its first commits say IDE-09d, which IDE-09d (introduce variable''s choices) already had.'
  spec: 'The cases of IntelliJ''s own tests that still differ: extract function 82 of 386 (known-differences.txt: string templates, opt-in annotations, context parameters, duplicates, Java sources, local functions, multi-line expressions and the rest), introduce variable 5 of 217 (the deviations its test lists).'
  accept: 'Each case fixed comes off its list; progress reported as cases the same out of the total.'
- id: IDE-JDK-NAMES
  title: The JDK's parameter names, read from its src.zip, in naming, completion and hints
  area: ide
  status: done
  owner: Add Kotlin extract variable to the IDE thread
  priority: P2
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  files: moonshine-ide (KotlinAnalysis, KotlinIntroduceVariable, completion, parameter hints)
  spec: 'The JDK''s compiled classes keep no parameter names, so a Java method''s parameters read as p0, p1 and a name taken from an argument (`ArrayList(c)`) cannot be had. IntelliJ reads them from the src.zip that ships with the JDK. Index each JDK method''s parameter names from src.zip once (kept on disk by JDK version), and use it wherever a parameter name shows: introduce variable''s names, completion, parameter hints, extract function''s arguments.'
  accept: 'Introduce variable''s explicateTypeArguments/NestedCall and DeeperNestedCall match IntelliJ (off the deviations); completion and hints show a JDK method''s own parameter names; the index costs no time after its first build.'
  progress: 'Names read from the JDK''s lib/src.zip (JdkParameterNames), each class''s source once per process, the overload by its parameters'' types: introduce variable (217 of 217), extract function, parameter hints and completion (9279d30). The packaged IDE and editor, whose jlink runtime has no src.zip, carry an index of the java.* and javax.* names made from their JDK''s sources as they are packaged, kept in Gradle''s user home by JDK version (about 10 s once per JDK, 380 KB).'
- id: IDE-JAVA-SOURCES
  title: Java sources read by the Kotlin analysis, for refactorings across Kotlin and Java
  area: ide
  status: done
  owner: 'CSV tables thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3CEswU4WREudktu8pJX7z2)'
  commit: 'dittoCODE b844903'
  priority: P3
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  files: moonshine-ide (KotlinAnalysis, KotlinExtraction)
  spec: 'The Kotlin analysis reads Kotlin sources and compiled classes, not .java files, so Kotlin code that calls a project''s own Java reads it as unresolved. IntelliJ analyses both together: nullability annotations (`@NotNull`, `@Nullable`) give a Java method''s return type, and a getter is a synthetic property (`name` for `getName()`). Feed a module''s .java files to the analysis as Java sources. moonshine game code is Kotlin only, so this serves Kotlin/Java projects opened in the IDE.'
  accept: 'The 8 extract function cases of IntelliJ''s tests that need Java (javaAnnotatedNotNull, javaAnnotatedNullable, javaNoNullabilityAnnotation, javaSyntheticProperty, javaSyntheticPropertyWithDelegation, javaSyntheticPropertyWithOverride, callWithPlatformTypeReceiver, mutablyFlexibleType), and inline''s flexibleType (refactoring/inline, its flexibleType.1.java) match IntelliJ, their .java files added to the corpus from the same tag; no gate time added.'
  done: '12-10 in dittoCODE: the analysis already took a source set''s Java roots (KotlinColouring javaSources); the corpus lacked the cases'' .java files. Added from tag idea/253.30387.90; each Java case gets its own analysis over a root of its Java (each top-level type in a file of its name, as the compiler''s Java finder looks classes up), with JetBrains'' annotations; extract function writes a Java platform return type as its nullable bound, as IntelliJ does. All 9 match IntelliJ, and introduce variable''s capturedType (Java) now runs and matches. A package-private second class in a .java file of another name: IDE-JAVA-SECOND-CLASS.'
- id: IDE-09c
  title: 'Kotlin refactoring: inline'
  area: ide
  status: done
  done: 'Done 12-02: 409 of IntelliJ''s 412 inline cases as they should be (IntelliJInlineConformanceTest), the 3 left recorded with why.'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  risk: Code transformation correctness.
  files: moonshine-ide
  spec: Inline a variable or function with a preview and one undo step.
  accept: Tests; results compiled by the IDE's analysis with no errors.
  progress: 'Ported from IntelliJ''s K2 inline (KotlinInline*Handler, CodeInliner, InlinePostProcessor), measured against its own test data (refactoring/inline, the 412 Kotlin cases its K2 test runs; the Java ones wait on IDE-JAVA-SOURCES): 409 as they should be: 404 the same as IntelliJ''s, and 5 where IntelliJ''s result is wrong held to the right one instead (corrected.txt: a function type receiver without the parentheses it needs, a comment written three times twice, comments at broken indents twice); the 3 that differ listed in known-differences with why (flexibleType waits on IDE-JAVA-SOURCES; InferredType, where IntelliJ also deletes an import nothing read, and GenericTypeArgument2, which needs another case''s file, deliberate).txt ( names shadowed at the use, formatting); every result also checked by the IDE''s own analysis, which must find no error IntelliJ''s result has not; callable references inlined as lambdas; the code''s variables renamed where their names are taken where it goes; its comments kept with what they are by; a receiver a nearer one hides written with its label (this@foo), a label that names the nearest left out; an argument the code gives a call left out where the use leaves it to a default the same as the one it goes to, those after it named; a null the code gives typed (null as Int?); a use in another use inlined first, its code then in the other; what the code names by an import alias imported by it; a call given as an argument or default given its inferred type arguments, those not needed then left out; an array spread where the code spreads it given as its elements; a lambda''s break and continue labelled with the loop they leave where an inline function calls it in a loop of its own; context parameters given those of the use (contextOf<T>() where unnamed); a functional property called on its receiver given the value called in its place; a[i] and a[i] = v uses made calls of get and set; an unused value kept where its receiver or arguments do something; a lambda left in parentheses where its parameter is not of a function type; the blank lines kept the more of those around what is deleted; a(x) uses of invoke made calls; a when subject variable made its value; an unused value left out before its parameters are counted; a let parameter named where it would hide what the arguments read; a lambda a function gives typed; an operator spaced before a sign; an import only the replaced uses read deleted; nested uses in a lambda made an anonymous function; a parameter list''s ) on its own line after a default made lines; a function with no body refused as one with no sources; this kept before a private member read outside its class; a reference given where its parameter is called made a call of what it names; a run block ending on its value without parentheses; a parameter with a receiver called on a this left out given its receiver; a library declaration (also, let, apply, println, Int.MAX_VALUE) inlined from its sources, found as IntelliJ attaches them: the sources jar beside the library''s jar or in the Gradle cache, else downloaded from the build''s repositories, unpacked read-only into the cache (JarSources), the library kept; a bound reference given where its parameter is called made a call on its receiver; a variable made for an argument read braced in a string; type aliases inlined (functionTypeToFunctionType differs on purpose: IntelliJ writes a function type receiver without the parentheses it needs, which makes another type). A companion object''s member qualified by its class where the use is outside the class or a name there hides it; a block''s closing brace put on a line of its own after the code. The code''s calls given a parameter the use names have it and those after it named, and only the trailing arguments left to their defaults are dropped, as IntelliJ does; a receiver the code leaves out where a receiver of its own is nearer is written with its label (`this@function2.builder()`). A value kept for a called lambda''s or anonymous function''s parameter named for the `invoke` parameter it goes to (`p2`), as IntelliJ names it; a `this.` the code is given left out before whatever it calls that is seen there. A `when`''s subject that no branch tests, given a value with no effects, left out with its parentheses (`when {`). A value put in an `if` or `while` condition given the formatter''s continuation indent, and its range operators written against their operands (`1..2`). Type arguments found redundant inner call first, as IntelliJ goes through them (`Foo<List<String>>(listOf())` kept). A value of more than one line put in a string''s `${}` on lines of its own between the braces, indented. Ctrl+Alt+N and Inline in the right-click menu: IntelliJ''s choices (inline all and remove, all and keep, this only), each marking what it changes; what the code made would break asked about first; one undo step across every file it changes, open or not (KotlinInlineUiTest).'
- id: IDE-09d
  title: 'Kotlin introduce variable: var and explicit type while naming, destructured names in place'
  area: ide
  status: done
  done: 'Done 12-01 in "IDE-09d: Introduce variable''s var and type choices while naming, destructured names in place"
    (KotlinIntroduceVariableUiTest, IntroduceVariableScreenTest).'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  risk: Code transformation correctness.
  files: moonshine-ide
  spec: As IntelliJ's in-place introducer, while the name is typed, "Declare with var" (Alt+V) and "Specify type explicitly" (Alt+T, with the imports the type needs), both kept for the next; a destructuring declaration's names typed in place one after another (Tab, Shift+Tab).
  accept: Tests; results compiled by the IDE's analysis with no errors.
- id: HOST-PRODUCT-FREE
  title: 'The editor module host names no product: a productFree check in its `check`, every hit cleaned'
  area: ide
  status: blocked
  blocked: 'Host part done (host dev a5613d8, productFree in check, 0 hits); waits for host 0.10.0 (Jfx2), whose moonshine bump (first-start thread JwGJ, with format 7) carries the switch renames dd77b0cdf (branch claude/project-thread-6bgz6k).'
  owner: 'CSV tables thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQ3CEswU4WREudktu8pJX7z2)'
  priority: P1
  difficulty: 2
  model: opus
  risk: 'Low; renames the build plugin''s switches (moonshine.native.targets, moonshine.android -> ditto.*), the toolkit''s env and property names (-> toolkit.*) and the build caches'' directory; moonshine''s build, scripts and installs move with the host bump.'
  files: 'isycat/ditto-editor-module-host (every file naming moonshine, licence texts excepted; product-free.txt; the check), moonshine (scripts and docs passing the renamed switches)'
  spec: '12-02: the editor-module API "should contain no moonshine stuff". 12-10 the host held "moonshine" 236 times in 70 files: build-logic switches and cache paths, test agent messages, env names (MOONSHINE_CHROMIUM), doc comments naming moonshine classes, tests using moonshine as test data, docs, its third-party registry listing moonshine''s own libraries. Coordinator 12-10: add a check like dittoCODE''s productFree to the host''s check, clean every hit, rename env/system properties to toolkit.*; host first, then moonshine in the same bump, in Jfx2''s release order.'
  accept: 'Host `./gradlew check` runs productFree and passes with zero hits outside licence texts; moonshine builds and gates on the release with its switches renamed.'
- id: IDE-CONTEXT-MENU
  title: 'IDE: right-click in the editor opens a context menu'
  area: ide
  status: done
  owner: cheap-backlog thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  risk: Medium.
  files: moonshine-ide (CodeView, CodeDocuments)
  spec: '11-30: still no right-click menu in the IDE. Find the cause by testing (the ruler''s awaitFirstDown was primary-only). Then a full menu as IntelliJ''s: cut, copy, paste, select all, go to definition, find usages, rename (F2), and in markdown spelling suggestions with add to dictionary, each with its keys from the global keymap.'
  accept: 'A UI test right-clicks in the editor and checks the menu and that a row runs.'
  done: '11-30: cause: the right-click menu was the spelling menu only, which opened where a misspelled word lay and nowhere else (the click itself arrives: Press with the secondary button). Now EditorMenuState (EditorMenu.kt): spelling rows on a misspelled word, then Cut, Copy, Paste, Select All, and in Kotlin Go to Definition and Rename…, each row showing its keys from the keymap; a right click outside the selection moves the caret there first. The commands are on the keys page (context code: cut, copy, paste, select-all, go-to-definition, rename), rebindable. Tests: SpellMenuTest, CodeContextMenuUiTest (Live, Source, plain text, Kotlin). Gaps: Find Usages is not built (IDE-FIND-USAGES); the editor''s hard-wired keys still answered Ctrl+X/C/V/A, F12 and F2 as well as rebound ones (closed by IDE-KEYS-KEYMAP).'
  commit: d42931b
- id: IDE-FIND-USAGES
  title: 'IDE: Find Usages (Alt+F7) in Kotlin, in the context menu'
  area: ide
  status: done
  owner: Build editor and UI Opus rows
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  risk: Medium.
  deps:
  - IDE-CONTEXT-MENU
  files: moonshine-ide (Kotlin analysis, CodeDocuments, EditorMenu)
  spec: '11-30: the context menu has Find Usages as IntelliJ''s: the name at the caret, every use of it in the project listed with its line, a click going there; Alt+F7 in the keymap and a row in the menu where the language has it. The uses come from the same analysis as rename.'
  accept: 'A unit test of the uses found across two files; a UI test right-clicks a name, picks Find Usages and a use opens.'
  done: '11-30: Find Usages as IntelliJ''s usages popup (FindUsages.kt): Alt+F7 (a keymap command, find-usages, with the same key where no keymap answers it) or Find Usages in the right-click menu, in Kotlin, lists every use in the game''s code of what the name at the caret stands for, its declaration left out: each use''s line with the name marked, its file and line number, the chosen one shown in its file below (Find in Files'' rows and preview, shared); Up and Down choose, Enter or a click opens it there with the name selected, as a jump Back returns from; Escape closes; none found says so in a hint at the caret. The uses are rename''s (KotlinColouring.uses), unsaved text included, and carry the texts they were found in, so a file with Windows line breaks lists its uses on their lines and nothing is read on the interface thread. Tests: FindUsagesTest (a property''s uses across two files with their lines, the declaration left out; Windows line breaks; a name used nowhere; opening a use), CodeContextMenuUiTest (a right click on a name, Find Usages with Alt+F7 shown, both calls in the other file listed, a click opening the second there). Picture: docs/images/editor/find-usages.png.'
- id: IDE-KEYS-KEYMAP
  title: 'IDE: a rebound code editor command leaves its old key'
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  risk: Medium.
  files: moonshine-ide (CodeKeys, CodeEditor, KotlinRename, CodeDocuments), moonshine-ide-editor (EditorCode)
  spec: 'docs/ux-standards.md K15: every command is a rebindable setting. Cut, copy, paste, select all, go to definition and rename (IDE-CONTEXT-MENU) were commands on the keys page, and a rebound one was answered by its old hard-wired key as well.'
  accept: 'A test rebinds Ctrl+C and sees the old key do nothing.'
  done: '11-30: cause: CodeKeys and KotlinRename answered Ctrl+X/C/V/A, Shift+Delete, Ctrl+Insert, F12, Ctrl+B, Ctrl+Enter, F2 and Shift+F6 themselves, whatever the keymap held. Now CodeEditor.keymapCommands names the commands the host''s keymap answers (the editor sets all six, CODE_COMMANDS); CodeKeys and KotlinRename leave those keys to it. The keymap''s defaults gained the alternates the hard-wired keys had (Shift+Delete cut, Ctrl+Insert copy, Ctrl+Enter go to definition). A code view without a keymap (shader panel, material graph, find popup) keeps its own keys. Test: CodeContextMenuUiTest presses Ctrl+A, Ctrl+C, Ctrl+Insert; copy rebound to Ctrl+J, Ctrl+C and Ctrl+Insert copy nothing and Ctrl+J copies; cut left with no key, Ctrl+X and Shift+Delete do nothing. The rest of CodeKeys (movement, selection, deletion, line moves, carets, folding, wrap, undo) becoming commands is IDE-KEYS-KEYMAP-2.'
  commit: 433c7a97f
- id: IDE-KEYS-KEYMAP-2
  title: 'IDE: every key of the code editor is a command in the keymap'
  area: ide
  status: done
  owner: Build editor and UI Opus rows
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  risk: Medium.
  files: moonshine-ide (CodeKeys), moonshine-ide-editor (CodeTab key actions)
  spec: 'docs/ux-standards.md K15. After IDE-KEYS-KEYMAP the six edit commands are the keymap''s; the code editor''s other keys (CodeKeys: movement, selection, deletion, line moves, carets, folding, wrap, undo) are still hard-wired and not on the keys page. Make each a command with its default chord, through CodeEditor.keymapCommands as the six are, so rebinding takes the old key away; the keys page lists them by context.'
  accept: 'A test per command family presses its key, and one rebinds a key of each family and sees the old key do nothing.'
  done: '11-30: every key the code editor answered itself is a command (CodeKeyCommands, 62 in six families: Move and select, Carets, Lines, Edit, Folding, View), each with IntelliJ''s or VS Code''s default keys, on the keys page under Code editor and answered from the keymap alone (CODE_COMMANDS), so a rebound or cleared one leaves its old key. CodeKeys runs the same commands from their defaults where no keymap answers them. The commands are heard from the text''s own keys (KeyAction.fromWindow false), so a key the window hears from a field or a preview leaves the text alone (cut, copy, paste and select all are heard from the window too, as before), and quick search runs them all; a command that did nothing lets its key go on; Escape closes the find bar before it puts the match''s selection away; Markdown Live breaks and joins its blocks through the same commands (KeyView.command). Tests: CodeKeyCommandsTest (each family''s key with no keymap, nothing once a keymap answers it, read only), CodeKeymapUiTest (a key of each family through the keymap, rebound to F7/F8/F9 or cleared, the old key doing nothing; keys from the text only, quick search; Escape and the find bar).'
- id: IDE-STRING-MANIPULATION
  title: 'IDE: string manipulation in the code editor, as JetBrains'' String Manipulation plugin'
  area: ide
  status: done
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  risk: Low.
  deps:
  - IDE-CONTEXT-MENU
  files: moonshine-ide (code actions, CodeEditor), moonshine-ide-editor (CodeTab key actions)
  spec: '11-30: the IDE supports string manipulation natively (docs/ux-standards.md K10: quick search in the code editor lists them, contextual to the selection). Case: camelCase, PascalCase, snake_case, SCREAMING_SNAKE, kebab-case, dot.case, Title Case, Sentence case, UPPER, lower, toggle; lines: sort (ascending, descending, by length, case-insensitive), reverse, shuffle, remove duplicates, trim, join; escape and unescape (Java, JSON, XML, HTML, regex, URL); encode and decode (Base64, URL, hex); increment and decrement numbers; align by a separator; swap quotes. Each runs on every selection (multi-caret) as one undo step, is a command with an id on the keys page and in quick search and in the right-click menu, and works in every language.'
  accept: 'A unit test per family on texts with several selections; a UI test finds them in quick search and in the context menu.'
  done: '11-30: moonshine.ide.code.StringManipulation: 42 commands. Case: camelCase, PascalCase, snake_case, SCREAMING_SNAKE_CASE, kebab-case, dot.case, Title Case, Sentence case, UPPER, lower, invert (a selection of code changes each name in it; an empty caret takes the word there). Lines: sort, sort descending, by length, ignoring case, reverse, shuffle, remove duplicates, trim, join, align to columns (at the first of -> = : | , every line has). Escape and unescape: Java, Kotlin, JSON, XML, HTML (numeric and common named entities), regular expression. Encode and decode: Base64, URL, hex (what does not decode is left). Increment and decrement numbers (at the caret or every number selected; leading zeros kept; any size). Swap quotes (the selection, or the string at the caret). Each runs at every selection as one undo step named for it, in every language. On the keys page (context strings, String manipulation; unbound by default), in quick search with the tab''s other commands (runnable only where they apply: a number to step, text to escape), and in the right-click menu as String Manipulation › family › command, only what applies. Tests: StringManipulationTest (a test per family, several selections, undo), CodeContextMenuUiTest (quick search finds and runs To camelCase; the menu''s submenus, To UPPER CASE at the click). Picture: /mnt/project-files/ui/ide-strings/code-context-menu-strings.png. URL escaping is Encode URL (one command, not two).'
- id: IDE-12
  title: 'Animated webp and gif images do not animate in the markdown editor'
  area: ide
  status: done
  owner: cheap-backlog thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  risk: Medium.
  files: moonshine-ide
  spec: '11-26: animated webp/gif don''t work. An animated image in a markdown file shows still (or not at all) in the editor. Find where markdown images are loaded and drawn and make every frame play, on every platform.'
  accept: 'A test that two frames of an animated gif and webp differ over time; picture.'
  done: 'Cause: markdown images were decoded with Image.makeFromEncoded, which gives the first frame only. Now Pictures.decode reads a gif or webp of several frames through Skia''s Codec (Picture: frames, durations as a browser times them, a frame decoded when wanted, kept while all take under 64 MB) and MarkdownView.inlineContent shows each frame its time, round and round, for as long as the image is on screen (the editor''s live view and the preview share it). Tests AnimatedPictureTest (frames and times of a gif and a webp, three colours) and AnimatedImageViewTest (the drawn view shows the frames come one after another).'
  commit: 1ea561139
- id: IDE-13
  title: 'Adding a word to the dictionary does not refresh spell check underlines'
  area: ide
  status: done
  owner: cheap-backlog thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  risk: Low.
  files: toolkit-ui (SpellSession), moonshine-ide (SpellMarks)
  spec: '11-26: adding to dictionary doesn''t refresh spellcheck. SpellMarks.follow watches SpellSession.revision through snapshotFlow, but revision is a plain field, so Compose never sees it change: the underline stays until the text is edited.'
  accept: 'A test that adding or ignoring a word clears its marks with no edit; picture.'
  done: 'Cause: SpellMarks.follow watches SpellSession.revision through snapshotFlow, but revision was a plain @Volatile field, so Compose never saw an add or an ignore and the underline stayed until the text was edited. revision is Compose state now. Tests SpellRefreshUiTest (add and ignore each clear the mark with no edit; fail on the old field).'
  commit: 1ea561139
- id: IDE-MD-CRASH
  title: The IDE ends without a report when opening a markdown file
  area: ide
  status: done
  owner: IDE crashes thread
  done: 'Read on her PC 11-30 (read-only): 12 IDE runs on record since 11-25. 7 ended without shutdown, all on 11-25 06:51-14:36 UTC,
    from four builds; the 5 since (11-25 16:31 to 11-30 14:17 UTC, through the launcher that records JVM crash logs and exit codes)
    all exited 0. None of the 7 left an hs_err, dump or stderr, so no cause can be named from them. The one with a thread dump
    (55384, build 51f77b64f) was frozen, not crashed: the UI thread in CodeShaper.finish, quadratic in a line''s length
    (fixed in e1095fdb6, not in that build). Copies: D:\w\zz-scratch\crash-reports\ide-pc-2026-11-30\ on her PC.
    Her file opened through the IDE window in source, live and preview, caret taken through it (IdeWindowTest
    theMarkdownFileThatEndedTheIdeOnOpenOpensAndDrawsInEveryView): passes on Linux at e1095fdb6^ (2.1 s), at 28f25e76f
    (the build of the deaths, 2.2 s) and at head (3.4 s), so it does not reproduce off Windows.'
  commit: see the commit adding IdeWindowTest theMarkdownFileThatEndedTheIdeOnOpenOpensAndDrawsInEveryView
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  risk: 'High: not reproduced in tests; the cause must be found from her PC''s records, not guessed.'
  files: moonshine-ide; her PC %LOCALAPPDATA%\moonshine (launch records, crash dumps); /mnt/project-files/crash-reports/ide-md-crash-*
  spec: '11-25: "keep crashing opening md files", "project-tenets.md crashes on open". Three IDE processes (9132,
    33132, 41828) ended with no shutdown and no stack ("killed, ran out of memory, or failed where no handler could run").
    Her file is /mnt/project-files/crash-reports/project-tenets.md. The IDE now records each launch and writes a dump on
    a crash (11-25). Read every IDE launch record and dump on her PC since 11-25; where one shows the cause, fix it with a
    test on her file. Where none crashed since the wrap fix (3ea8214), say so with the record count and close the row.'
  accept: Cause named from a record or dump with a failing-then-passing test, or a count of IDE launches since 11-25 with none ended without shutdown.
- id: IDE-14
  title: 'The standalone IDE opens a directory''s README.md as a preview tab'
  area: ide
  status: done
  owner: IDE README and Alt+Space thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  risk: Low.
  files: moonshine-ide-app (Workspace, IdeState)
  spec: '12-02: "standalone IDE should automatically open (soft open) README.md if it is in the root dir". Opening a directory with README.md at its root shows it as a preview tab (ux-standards W13), as VS Code and IntelliJ IDEA do; the next file opened replaces it unless it was kept (clicked in, typed in, double-clicked). A file given at start opens alone.'
  accept: 'Tests: a directory with README.md opens it as a preview in front; the next file opened replaces it; a kept one stays; no README, no tab; a file given at start opens without it.'
  done: '12-02: Workspace.previewReadme opens the directory''s README.md (README.md first, else that name in another case) as a preview tab, keyboard left where it was, when the directory opens with no tab; the next file opened takes its tab while it is an unedited preview (a click in the file pane replaces it as any preview). A file given at start opens alone. Tests ReadmePreviewTest (6).'
  commit: see the commit 'IDE-14, IDE-15, IDE-16'
- id: IDE-15
  title: 'Alt+Space in the standalone IDE opens quick search, not the window menu'
  area: ide
  status: done
  owner: IDE README and Alt+Space thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  risk: 'Medium: Windows window-menu hook shared with the editor (UX-05).'
  files: moonshine-ide-app (IdeWindow, Main), moonshine-ide (document commands), moonshine-ide-editor (EditorCode), toolkit-ui (CustomTitleBar)
  spec: '12-02: "standalone IDE is not overriding alt+space". On Windows Alt+Space opens the window menu in the IDE while in the editor it opens quick search (UX-05, checked on her PC). Cause: the IDE had no command on Alt+Space and never told the shared window-menu hook (CustomTitleBar.keepsWindowMenuKey) that it takes the key. The IDE gets quick search as every moonshine program has it (Alt+Space, Ctrl+K, the menu): the tab''s commands first, the IDE''s menu, the directory''s files; Windows'' window menu stays shut while it is bound. Linux and macOS show the keys their systems hold (decided 12-02).'
  accept: 'Tests: Alt+Space and Ctrl+K open quick search in the IDE window, which finds and runs a code command and opens a file; the IDE claims Alt+Space from the window menu. Check on her PC through the installs thread (no windows, no OS input).'
  done: '12-02: cause: the standalone IDE had no command on Alt+Space and never set the shared window-menu hook, so Windows'' window menu opened. The IDE now has quick search as every moonshine program (Alt+Space, Ctrl+K or Cmd+K, the menu''s first entry): the front tab''s commands first (Markdown formatting, code keys, go to definition and refactorings from moonshine.ide.DocumentCommands, now shared with the editor''s code tabs, string manipulation), the menu, the directory''s files (read off the UI thread); the space Alt+Space types is not typed into the code; Main sets CustomTitleBar.keepsWindowMenuKey. Test IdeWindowTest.altSpaceOpensQuickSearchWhichOpensAFileAndCtrlKRunsACodeCommand. Her-PC check pending (installs thread).'
  commit: see the commit 'IDE-14, IDE-15, IDE-16'
- id: IDE-16
  title: 'The code editor''s status bar drops "Saved" / "Unsaved"'
  area: ide
  status: done
  owner: IDE README and Alt+Space thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 1
  model: opus
  risk: Low.
  files: moonshine-ide (CodeDocuments status bar), moonshine-ide-editor (ShaderPanel)
  spec: '12-02: "is this not entirely redundant? remove?", "the tabs already show save state". The tab''s unsaved mark says it already (ux-standards W8, say context once). Remove the label from the code and shader status bars.'
  accept: 'The status bar no longer shows Saved or Unsaved; the tab''s mark still does; picture.'
  done: '12-02: Saved/Unsaved removed from the code and shader status bars; the tab''s mark shows it.'
  commit: see the commit 'IDE-14, IDE-15, IDE-16'
- id: IDE-17
  title: 'The file panel''s eye menu hides dotfiles and git-ignored files, each on its own'
  area: ide
  status: done
  owner: IDE README and Alt+Space thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  risk: 'Medium: .gitignore rules (nested files, negation, global excludes) and speed on big trees.'
  files: moonshine-ide-app (FileTree), the editor''s file panels
  spec: '12-02: "the file panel needs a floating eye icon in top right visibility settings dropdown menu. We need some level of control to be able to hide dotfiles, as well as git ignored files *separately*: all of these should be hidden by default". A floating eye icon at the file panel''s top right opens a menu with two toggles, dotfiles and git-ignored files, both hidden by default, kept per user. Shared by the IDE and the editor''s file panels. Git ignore read as git reads it: nested .gitignore files, negation, .git/info/exclude, core.excludesFile; fast on large trees.'
  accept: 'Tests: each toggle alone hides and shows its files; ignore rules (nested, negation, directory-only, global excludes) as git check-ignore says; a large tree lists within budget; pictures.'
  done: '12-02: toolkit.files.GitIgnore reads ignore rules as git does (every .gitignore from the work tree''s top, the nearest deciding, last match wins, ! takes back, dir-only /, anchored paths, **, [sets], escapes; an ignored directory hides all under it; .git/info/exclude; core.excludesFile from the repo or user config, else XDG git/ignore), each file read once and again only when changed. toolkit.ui.FileVisibility (shared, kept in preferences, both hidden by default) and FileVisibilityMenu: the eye floats at the IDE file pane''s top right and sits in the editor source panel''s header; its menu ticks Dotfiles and Git-ignored files apart. Tests GitIgnoreTest (26 paths, equal to git check-ignore), FileVisibilityTest, IdeWindowTest.theFilePanesEyeShowsDotfilesOnlyOnceAskedTo, SourceFilesTest. Pictures /mnt/project-files/ide/file-visibility/.'
  commit: see the commit 'IDE-17'
- id: IDE-21
  title: 'A code tab brought forward by Ctrl+Tab, or left by a closed tab, takes the keyboard'
  area: ide
  status: done
  owner: IDE README and Alt+Space thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  risk: Low.
  files: moonshine-ide (CodeView, MarkdownLive, CodeDocumentPanel), moonshine-ide-editor (ShaderPanel)
  spec: 'Coordinator 12-02 (measured in an IdeWindowTest scene): CodeDocumentPanel''s LaunchedEffect(document.reveals) asks for focus before CodeView''s focus node exists, as the node is made inside BoxWithConstraints'' layout; the request is lost on first composition and on Ctrl+Tab. Affects the editor''s code tabs and the standalone IDE. The view asks for the keyboard where its node is made, never after a delay.'
  accept: 'Test: typing after opening a file, after Ctrl+Tab, and after closing a tab reaches the front code.'
  done: '12-02: CodeView and MarkdownLive take a takeKeys count and ask for focus inside their BoxWithConstraints, where the focus node is made; CodeDocumentPanel passes document.reveals where the document takes keys, ShaderPanel likewise. Test IdeWindowTest.aTabBroughtForwardOrLeftByAClosedOneTakesTheKeyboard.'
  commit: see the commit 'IDE-21'
- id: IDE-22
  title: 'Apps stop asking to open file types they already open'
  area: shell
  status: done
  owner: IDE README and Alt+Space thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  risk: Low.
  files: toolkit-shell (FileAssociations)
  spec: '12-02: "it keeps asking me to assign file extensions when they are already assigned to the running app. It''s supposed to check first" (every app). Her registry: the ProgIDs name the launcher as written at registration; the check compared every value byte for byte, so a path written otherwise failed it. Running from the install path (not per-build unpacked copies) is owned by the IDE start thread.'
  accept: 'Tests: a command and icon naming the same program in another case or separator count as held; another copy or other arguments do not; a UserChoice set in Windows leaves the extension''s own class unwanted.'
  done: '12-02: WindowsAssociations compares by meaning (program path ignoring case, separators and ./.., same arguments; Content Type in any case) and leaves the extension''s own class out where a UserChoice names an opener. Don''t ask again was already kept per app.'
  commit: see the commit 'IDE-22'
- id: IDE-18
  title: The file tree compacts only empty middle packages under source roots, as IntelliJ does
  area: ide
  status: done
  owner: Make the IDE Gradle-aware thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  risk: Low.
  files: moonshine-ide-app (FileTree), moonshine-ide (gradle)
  spec: '12-02: the tree joins src.main.kotlin.com.isycat.roshandatingsim.shared and scripts.npc into one row. IntelliJ keeps src / main / kotlin as directories and joins only packages under a source root (com.isycat.roshandatingsim.shared), and only where a package holds nothing but one package. Plain directories are never joined.'
  accept: 'Tests: a Gradle-shaped tree and a plain directory tree give IntelliJ''s rows; picture.'
  done: 'Directories under a source root are packages; a package holding nothing but one package joins it (FileTree.rows). Source roots: the Gradle build''s source directories (GradleBuilds.isCodeRoot), and Gradle''s own layout (src/<set>/kotlin|java) for KMP. Tests FileTreeRowsTest (her layout gives src/main/kotlin + com.isycat.game.shared; scripts/npc stays two directories).'
  commit: 9c2f8c48
- id: IDE-19
  title: The IDE reads the Gradle build (source sets, dependencies, build scripts' classpath) with no cost to typing, start or analysis
  area: ide
  status: done
  owner: Make the IDE Gradle-aware thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  risk: 'High: must not slow the IDE at all (IDE-11 numbers, 537ffca1).'
  files: moonshine-ide (gradle, KotlinAnalysis, KotlinColouring), moonshine-ide-app, moonshine-ide-editor
  spec: '12-02: .gradle.kts files show Unresolved reference pluginManagement/plugins, and project code does not resolve its dependencies (ReplaceReferencesWithLiteral). Standalone and in the editor: the Gradle model read through the Tooling API in the background, cached keyed on the build files, synced only when they change; each file analysed with its source set''s sources and classpath, build scripts with their Kotlin DSL classpath and imports.'
  accept: 'Tests over a multi-module Gradle build: dependency annotations and build scripts resolve; the cached model loads with no Gradle run; IDE-11 typing, start and analysis measured before and after, no worse; compared with IntelliJ.'
  done: 'moonshine.ide.gradle: Tooling API (repo.gradle.org, org.gradle only) reads IdeaProject + KotlinDslScriptsModel on its own thread, kept under the IDE cache by a fingerprint of the build files, read again only when they change (3 s stat check). Files are analysed with their source set''s code and classpath, build scripts with Gradle''s classpath, templates, receivers, imports and SAM-with-receiver/assignment plugins (GradleScriptDefinitions). Editor keeps the engine runtime first. IdeBudgetTest same machine before/after: analysis 337-384 vs 346-353 ms, completion 396-412 vs 405-415, Find Usages 394-429 vs 428-456 (noise). Test GradleBuildsTest (real offline sync, 12 s). Open: project dependencies'' sources share one FIR session (internal visible), one BuildAction instead of three model requests.'
  commit: 9c2f8c48
- id: IDE-25
  title: Usage counts of a file in a Gradle project that uses other projects take under the whole-module check, ideally at once (moonshine-ide-app Main.kt took 90 s warm; dev's code failed in the compiler there)
  area: perf
  status: done
  note: "12-02: ide-app Main.kt usage counts 95 s -> 1.3 s warm (C1-only test JVM; the module check 2.3 s and more). Type reads of unresolved bodies no longer throw (each throw rendered the file); the used projects' sessions are kept between analyses until their sources change, which every analysis (colouring too) now skips remaking."
  owner: Make the IDE Gradle-aware thread
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
- id: IDE-23c
  title: A Kotlin file reopened unchanged shows its colours with the window
  area: perf
  status: done
  owner: warm start thread (JwGJ), from 12-03 19:10
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  risk: 'Low: the stored marks only show until the live analysis replaces them; a key that does not match shows nothing.'
  files: moonshine-ide (KotlinColouring, StoredMarks), moonshine-ide-app (Main --timed)
  spec: 'Coordinator 12-03 (IDE-23 option 1): the first analysis of a file takes 4-8 s at start, ~3 s of it the Kotlin compiler running before the JIT compiles it (JEP 515 profiles already used; less work at start gains 0.2-1.4 s; /mnt/project-files/ide-start/jit-findings-12-03.md). Keep the last analysis'' marks of each file beside the project, keyed by everything they come of (the file, its module''s sources, the classpath and the IDE''s own code), and show them as the file opens; the live analysis then replaces them. Stored marks equal a fresh analysis (test). Nothing in AppData, no process left running.'
  notes: '12-03: StoredMarks keeps each file''s marks in <Gradle root>/.moonshine/cache/kotlin-marks (one small file a source file, replaced whole); a file in no Gradle build gets none (no directory made in a downloads directory). Key: the file''s text, the module''s other sources and their modules, the analysis environment, the stamps (path, size, modified time) of its libraries and Java files as its analysis read them when made, and the IDE''s own classpath and Java. Looked up as the file is made ready, off the analysis thread, so the editor has them for its first frame; the live analysis replaces them. Packaged IDE, cloud: unchanged Main.kt coloured with the window, 1.0-1.2 s (dev: 4.3-4.7 s); KotlinOccurrences.kt 1.0-1.1 s (dev: 7.0-8.0 s); a changed module file shows nothing until the analysis, as before. Window and analysis times within dev''s spread (A/B, 5 runs each). KotlinColouringTest: kept marks equal a fresh analysis; other text, an open file''s other text, a changed library or module file find none.'
  commit: see the commit 'IDE-23c'
- id: IDE-27
  title: 'The IDE starts on every dev head after 082822c (kept Kotlin marks crashed it: HighlightKey.byId index 152, length 106)'
  area: bugs
  status: done
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: 'Coordinator 12-07: installs stuck at 082822c since 12-03, every newer head fails the IDE smoke test. Cause: StoredMarks (IDE-23c) kept each mark''s HighlightKey id, which a process gives in the order it first asks for each key; a process that made fewer or other keys read ids past its own.'
  accept: 'Kept marks name keys by what they are (name and fallback, or layers); StoredMarksTest writes ids past this process''s and reads its own keys back; smokeIde passes twice over kept marks.'
  commit: see the commit 'IDE-27'
- id: IDE-28
  title: 'The IDE is its own editor module on editor-module-api with no moonshine dependency, ready to move to its own repository'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  spec: '12-06 18:25: "properly separated moonshine IDE editor module from moonshine so we can embed it in any app, and the standalone IDE is clean. Ensure it is using the new editor module API. We want to move the IDE to a separate project for a separate agent to manage." moonshine-ide today depends on moonshine-shader-dsl and its compiler; moonshine-ide-editor on the editor engine API, project, assets and tools; moonshine-ide-app on moonshine-brand and moonshine-editor''s logo. Engine-specific parts (shader language, engine project and asset integration) become an extension the engine side adds through the editor module API. Do not create the repository; report when ready.'
  accept: 'The IDE modules'' dependency closure holds no moonshine-* module (a gate check like editorLayers); the standalone IDE and the IDE inside the editor work as before; a list of what moves to the new repository.'
  note: 'Design and state: docs/ide-separation.md. Landed e895568c (composition definitions'' source edits to moonshine-composition-editor), 664aa852 (moonshine-ide no longer depends on the shader language: KotlinDialect seam, moonshine-ide-engine). b4115a94 moonshine-ide-module, the IDE as an engine-free EditorExtension, and the ideLayers gate check; 7db67adc the app names no product, moonshine-ide-dist packages it; b87ebfbc the standalone IDE is editor-module-host with the IDE module (files panel, directory, preview tab, Alt+1); 2f0560b4 the editor''s IDE module builds on moonshine-ide-module (IdeCodeHost); d999b680 the IDE''s tests take no engine data; landing 8 (this) the ready-to-move list in docs/ide-separation.md. Ready to move; the repository is not made.'
- id: IDE-29
  title: 'Ctrl+click and Ctrl+Enter go to a highlighted type in an import or code line in Gradle projects (BaseNPC), with link feedback while Ctrl is held'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: '12-06 18:25: "can''t ctrl+click/enter to navigate to highlighted type in import line or code line, e.g. BaseNPC - Gradle specific issue i believe? There''s no link visual feedback when holding control to do this either."'
  accept: 'Test in a multi-module Gradle fixture: Ctrl+click and the go-to key on a type in an import and in code open its declaration (project source, library source); holding Ctrl over a resolvable name underlines it as a link and shows the hand cursor.'
  note: 'Landed (this commit): going to a definition found a library jar''s declaration only in the IDE''s carried sources, never in the jar''s own sources (beside it, in the Gradle cache, or fetched); now each analysis'' own LibrarySources with its classpath (her BaseNPC from mavenLocal). A project''s other Gradle project already resolved. Ctrl held over a name a click goes from shows it as a link (JetBrains schemes: CTRL_CLICKABLE; VS Code themes: underline) with the hand pointer; Kotlin, Markdown links, Slang. Hover never downloads sources. Tests: GradleBuildsTest (other project and library jar, import and code), CodeViewTest.ctrlHeldOverANameAClickGoesFromShowsItAsALinkAndAClickGoesThere.'
- id: IDE-33
  title: 'New file in the hamburger menu, and the IDE opens with no directory and can make a new file'
  area: ide
  status: done
  commit: dce2d456
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  spec: '12-06 18:25: "add new file option in hamburger"; "add ability to open the app with no dir context and click new file".'
  accept: 'UI test: hamburger New file makes an untitled tab; the IDE started with no directory shows a window with New file and Open; save asks where.'
  notes: '12-07: New and Ctrl+N make Untitled-1 at once (dittoCODE: HostDocuments.newMakesDocument); the start page has New file; Save asks where, then it is that file''s. IdeNewFileTest; real-window Ctrl+N in IdeWindowKeysTest.'
- id: IDE-34
  title: 'Markdown live view shows trailing spaces before the caret'
  area: bugs
  status: done
  commit: 50e98214
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  spec: '12-06 18:25: "md live view: trailing spaces are still merged into the caret making it look like the space isn''t there."'
  accept: 'Test: the caret after typed trailing spaces in the live view sits one space width per space past the text.'
  notes: '12-07: landed 50e98214.'
- id: IDE-41
  title: 'The editor module host in two parts: a headless core (documents, tabs, undo, commands, modules) and an optional standard look (title bar, tab strip, docks, undo buttons)'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: '12-07 14:09: "Could we separate it into 2 pieces so that an app can integrate the undo buttons, title bar, etc. however it wants or decide to just be a generic ditto/moonshine app and get the standard visual, title bar, tab management, etc. for free?"'
  accept: 'A host built on the core alone, drawing its own title bar, tabs and undo, runs a module (test); runEditor and the standard look are unchanged; moonshine editor and the IDE look identical (pictures).'
  note: 'Landed (this commit): editor-module-host is the core (documents, tabs, undo, commands, docks'' layout, settings); editor-module-frame the standard look (runEditor, windows, title bar, tabs, undo buttons, docks drawn, console and history panels). OwnLookTest: a program''s own title, tabs and undo on the core alone. docs/editor-module-api.md section 7a.'
- id: IDE-42
  title: 'The editor module host moves to isycat/ditto-editor-module-host, modules and packages renamed to match; moonshine takes it as artifacts'
  area: ide
  status: in-progress
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: '12-07 14:09: "I have created https://github.com/isycat/ditto-editor-module-host for this: i think its a better name." After IDE-41. 21:17: "It can publish to https://repo.isycat.com/ with github actions. Look at ktox repos for examples on action controls/inputs (manual, automatic on tag etc.) that is how we want things to use it, via gradle(isycat maven repo)". 21:18: "a small onboarding guide md in the repo README.md so I can just link that to dittoCAD later" (the host and the core library). 21:16: dittoCODE onboards first (dogfood), then dittoCAD. 21:19: the standard look is ditto-editor-module-frame; the word she rejected for it is in avoided-words.txt.'
  notes: '12-07: packages are com.isycat.editormodule (802178c0). Design changed to Maven artifacts from repo.isycat.com (group com.isycat.ditto), no submodules (docs/ide-separation.md). Landing 2a build logic as included build ditto-build-logic; 2b the standard look renamed editor-module-frame, its old word avoided. Next: fill the host repository (build, workflows, README), publish, dittoCODE builds from it. 12-07 night plan: the libraries publish to https://repo.isycat.com/ through GitHub Actions (group com.isycat; artifacts editor-module-host and editor-module-frame, renamed in 5d62712c), with a README onboarding guide; dittoCODE takes them first, then moonshine takes the artifacts in place of its copies.'
  accept: 'The repository builds and publishes the API and host; moonshine and the IDE build against the artifacts; no regression in the editor or the IDE (run, pictures).'
- id: IDE-45
  title: 'Alt+1 in the IDE shows and hides the files panel, whatever has the keyboard'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 14:14: "alt+1 in IDE must toggle the directory hierarchy panel". Landing 5 (b87ebfbc) added Command.LEFT_PANELS (Alt+1); check it in her installed IDE with the code editor focused.'
  accept: 'In the installed IDE, Alt+1 with the code, the tree or nothing focused hides and shows the files panel (test plus a running check).'
  note: 'Landed (this commit): with the keyboard in the files, Alt+1 hid them and took the keyboard with them, so the next Alt+1 went nowhere. Hiding the left panels now gives the keyboard to the document in front (EditorDocument.takeKeyboard), as IntelliJ does; the code panel read its reveal count only while it took keys, so a later request was never seen. IdeWindowTest.altOneHidesAndShowsTheFilesWithTheKeyboardInTheFilesOrInTheCode (fails without the fix). Her build 8a23689d had Alt+1; to recheck in her next install.'
- id: IDE-46
  title: 'dittoCODE keeps its settings in ~/.dittocode'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 14:14: "settings must live in ~/.dittocode". With IDE-43 (product id dittocode).'
  notes: '12-07: the IDE''s product id is dittocode (DittoCode), so its settings and keys are in ~/.dittocode, apart from moonshine''s.'
  accept: 'The standalone IDE reads and writes its preferences and keymap only under ~/.dittocode; nothing under ~/.moonshine.'
- id: IDE-47
  title: 'Keybindings scoped per editor module: each module its own context, the same keys doing different things in different modules; the keys page shows each module in its own section'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: '12-07 14:14: "keybinds must support editor modules as separate contexts so we can use same bindings for different stuff across different editor modules (i guess this is a host fix/change as well as moonshine) and keybind editor must show modules in their own sections etc."'
  notes: '12-07: EditorExtension and EngineExtension name the module (name: SourceText); HostExtensions.installing/keySections; the keys page (KeyboardPage sections: List<KeySection>) lists each module''s keys under its name, its contexts beneath, with a Go to crumb; a chord is each context''s own (HostExtensionsTest). Same page in the IDE and moonshine''s editor.'
  accept: 'Two modules bind the same chord to their own commands and each works in its own documents (test); no false clash reported; the keys page in the moonshine editor, the IDE and dittoCAD lists each module in a section of its own.'
- id: IDE-49
  title: 'Opening a recent directory froze dittoCODE'
  area: bugs
  status: done
  commit: e1e19fbd
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 18:45: "opening recent directory cad-planning has just frozen the app, nothing is happening".'
  accept: 'Test: a directory with a README of large pictures and hundreds of files opens from the start page; every frame comes, nothing fails, the README shows.'
  notes: 'Landed e1e19fbd. Cause (tested): the first open made the shared file-view settings (FileVisibility.shared) on the reading thread; the frame composing the file tree read state newer than its snapshot, failed, and the window was never drawn again. Fix: made on the interface thread. Test IdeOpeningTest fails before, passes after.'
- id: IDE-50
  title: 'Markdown view flickers on every key: pictures stand at no size for one frame'
  area: bugs
  status: done
  commit: 50e98214
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 18:38: "typing anything makes the entire md view flicker"; 18:39 "i think it renders for 1 frame with the images taking up 0 space".'
  accept: 'Test: the frame after each typed key draws every picture whole (failed before: 0 of its pixels).'
  notes: 'Landed 50e98214. Cause (tested): a block drawn again started each picture at no size until its read came back; a picture read before now takes its room in the first frame.'
- id: IDE-51
  title: 'The "Files" bar above dittoCODE''s file tree goes'
  area: ide
  status: done
  commit: dce2d456
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 18:37: "this wasteful bar was never ever approved, not would it be.. ever". Added by b87ebfbc (IDE-28 landing 5), when the IDE''s files became a docked panel and the dock drew its tab strip.'
  accept: 'dittoCODE draws no bar above its files; the moonshine editor''s docks look as before (capture).'
  notes: '12-07: a host program''s dock of one panel draws no tab strip (DockedPanels loneTabs = false in HostScreen); the moonshine editor''s docks keep theirs.'
- id: IDE-52
  title: 'dittoCODE pinned to the taskbar shows its own icon and its windows group on the pin'
  area: bugs
  status: done
  commit: '44c3c13e, 2e5467a0'
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 18:44: "when i drag ditto code onto task bar it shows moonshine icon and doesn''t group on the icon".'
  accept: 'ditto-ide.exe carries dittoCODE''s icon; its windows run in ditto-ide.exe''s own process with no explicit AppUserModelID, so a pin made by dragging the exe groups them (the smoke test prints the program and id; nothing writes to Explorer, the registry or shortcuts).'
  notes: '12-07: the icon part done: ditto-ide.exe (single file and its launcher) wears dittoCODE''s mark (DittoCodeIcons; package-for --icon-name), checked in the built Windows exe: every size of dittocode.ico in it, moonshine''s not. Its windows already claim their own id, isycat.ditto-ide, not moonshine''s. A pin made by dragging the exe carries no app id, so Windows does not match it to the windows of the launcher the exe unpacks: the same for every moonshine app, ED-02. 12-07 eve: fixed for every single-file app without touching Explorer: the single file runs the app''s Java in a second run of itself (toolkit-single-native java.h, as jpackage''s launcher does from the same .cfg), so the windows are the exe''s, and the app claims no explicit id there (AppUserModel.id null; TaskbarEntry sets only groups). Check on her PC: the installed smoke test''s line "program ...ditto-ide.exe (the single file), ..., taskbar id none". 12-07 night: smoke-verified on her PC with 2e5467a0.'
- id: IDE-53
  title: 'Opening a file makes its directory the one dittoCODE works in'
  area: ide
  status: done
  commit: dce2d456
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 18:44: "opening a file is also not setting the current dir to its dir".'
  accept: 'Test: with no directory open, opening a file opens its directory too; the file shows in front.'
  notes: '12-07: with no directory open and nothing else open, a file opened makes its directory the one worked in (HostDocuments.worksWhereOpened). IdeOpeningTest.'
- id: IDE-54
  title: 'A new empty file is not marked for saving'
  area: bugs
  status: done
  commit: ff05ea36
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 20:55: "a brand new empty file is marked for saving, that feels off. Unless we put something in it, theres nothing to save. we should still be able to deliberately save an empty file tho".'
  accept: 'Tests: a new Untitled file shows no unsaved mark until it has text; Ctrl+S on it still offers Save as and writes the empty file.'
  notes: '12-07: the host counts a document unsaved only where it is dirty: a new Untitled file as empty as it began closes without asking; Save still asks where and writes it empty (IdeNewFileTest, HostWithoutEngineTest).'
- id: IDE-55
  title: 'Every app can hide the search bar in its settings, shown by default'
  area: ide
  status: done
  commit: ff05ea36
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 20:56: "also all apps need to be able to hide the search bar in settings, default shown".'
  accept: 'Test: the hosts interface settings have the row; turned off, no search bar is drawn; default shown. Shared by every app on the host.'
  notes: '12-07: InterfaceSettings.searchBar (shared preferences, default shown) and its row on every program''s General page; toolkit.ui.SearchBar.shown read by the host, the moonshine editor and AppShell (InterfaceSearchBarTest, IdeBarTest).'
- id: IDE-56
  title: 'The jobs button is a modules, not the hosts'
  area: ide
  status: done
  commit: ff05ea36
  owner: 'Moonshine IDE thread (cmsg_011vLU1RpVjNhfjJp4ypqeNQJfx2QUSp6X3aZm1LSRUDbE)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-07 20:56: "should jobs be in here? standalone IDE, generic editor host? Feel like it should be a moonshine-specific insert or something?"'
  accept: 'Tests: the host draws the jobs button only where a module contributes jobs; dittoCODE shows none unless it has real jobs; the moonshine editor keeps it, looks unchanged.'
  notes: '12-07: EditorExtensionHost.barItem: a module adds its signs to the bar; the generic host draws only those, so dittoCODE shows no jobs sign (it runs no jobs). The moonshine editor keeps its own jobs sign, looks unchanged (IdeBarTest).'
- id: IDE-59
  title: 'A source file opened by itself opens with its build''s root'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: opus
  spec: '12-08 00:34: a .kt file opened directly in dittoCODE, iff its path shows an obvious src/main|test layout, opens with the Gradle root (a submodule without a build file goes up to the one with it); the same for Java and other languages whose build tools give their layout away in the path.'
  accept: 'ProjectRootTest: Gradle (settings, build file, module without one), Maven, Cargo crate and workspace, Go module and workspace, Node and Python packages; files with no layout open with their own directory.'
  done: 'dittoCODE abd8b6a; moonshine b6d7983b (ditto.ide.module.ProjectRoot, used by the start; the host''s HostDocuments.directoryOf for files opened later, host de7a5d7).'
- id: IDE-60
  title: 'dittoCODE''s standalone app is never published to Maven'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 1
  model: sonnet
  spec: '12-08 01:37: ''We need the IDE core, the editor module, to be multiplatform and native BTW. Moonshine and the host etc need to support this. The host and frame need to also be multiplatform. We need editor modules to be native or JVM and/or multiplatform and moonshine and other apps using the host setup need to support that as well. Some of apps (e.g. Dittocad) are multiplatform including webassembly. Moonshine should also consume the editor module via gradle repo.isycat.com. The standalone is obviously a standalone app and that part must not be published to maven''. Only libraries publish: ditto-ide-app (the standalone program) has no Maven publication; its exe ships from packaging.'
  accept: 'dittoCODE publish lists every module but ditto-ide-app; a test or check fails if the app gains a publication.'
  done: 'dittoCODE b356edc: ditto-ide-app gets no maven-publish; the build fails if it ever does.'
- id: IDE-62
  title: 'Host and frame are Kotlin Multiplatform: JVM and wasm'
  area: ide
  status: done
  done: 'Host 0.4.0 (KMP jvm+wasm, CI green, browser pictures /mnt/project-files/ide/ide-62/); moonshine a6055ede; dittoCODE dev 4046142.'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: '12-08 01:37: ''We need the IDE core, the editor module, to be multiplatform and native BTW. Moonshine and the host etc need to support this. The host and frame need to also be multiplatform. We need editor modules to be native or JVM and/or multiplatform and moonshine and other apps using the host setup need to support that as well. Some of apps (e.g. Dittocad) are multiplatform including webassembly. Moonshine should also consume the editor module via gradle repo.isycat.com. The standalone is obviously a standalone app and that part must not be published to maven''. editor-module-api, editor-module-host and editor-module-frame build for jvm() and wasmJs, platform-free code in commonMain (documents, history, keymap, docking, commands), platform seams per target (files, windows, clipboard, dialogs). toolkit-text and toolkit-widgets already build for both.'
  accept: 'Both targets compile and their unit tests pass in CI; a minimal wasm host app shows a module in a browser (screenshot).'
- id: IDE-67
  title: 'dittoCODE stops freezing: one frame scheduler on every platform'
  area: ide
  status: in-progress
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P0
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: 'Her 12-08 18:04: dittoCODE froze with File > Open recent open (Windows). Dumps: frames back to back drawing nothing. Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Steps 1 and 3: read the trigger from her crash context and fix it; FrameScheduler and RefreshClock in common code, the JVM host and native loops on it; idle checks in the gate.'
  accept: 'No frame runs faster than the refresh whatever it drew; idle, menus and submenus open, a hidden window with a redraw pending: 0 frames and about 0% CPU, checked in the gate on each CI platform; her freeze trigger named and fixed.'
  done: 'Partly: host cc1e80d (paced, hidden windows outside the frame, trigger recorded), 128f3fc (toolkit-frames common scheduler, JVM on it; on screen Linux idle 0 frames 0.0% CPU, submenu 0, hidden window pending 0, frame clock loop 60/s at 1.3% where it was 16,586/s at 94%). Left: publish, her trigger, native loops.'
- id: IDE-68
  title: 'Every menu entry works on every target; nothing unsaved is lost'
  area: ide
  status: in-progress
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: sonnet
  spec: 'Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Step 2: native close through quit (asks about unsaved work); web beforeunload; Preferences and shortcuts shown on web and native; Open in its own window only where windows exist.'
  accept: 'Each menu entry the frame offers does something on that target (feature table test); closing with unsaved work asks on every target.'
  done: 'Browser part: host afcfc62. Native part on the native-frame branch.'
- id: IDE-69
  title: 'One key and text order on every target; text fields owned per window'
  area: ide
  status: open
  paused: 'usage 12-10'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Step 4: InputRouter in common code: host commands that act anywhere, then what has focus, then the rest; text ownership per window (today a field in window A keeps Delete, Copy and Undo while window B is focused).'
  accept: 'The same chord does the same on JVM, native and web (common tests); a field in one window never takes another window''s keys.'
- id: IDE-70
  title: 'One editor session and one close path on every target'
  area: ide
  status: open
  paused: 'usage 12-10'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Step 5: EditorSession(program, modules, platform) builds documents, settings, log, recovery; HostPlatform.finish suspends; recovery and log stores for native and browser.'
  accept: 'All targets build their programs through EditorSession; crash recovery and the unsaved prompt work on native and web.'
- id: IDE-70b
  title: 'macOS native window close button asks the program (Quit path)'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  model: opus
  done: 'host 6fb6eba + 0846b45; macOS CI CloseAsksTest 1 test 0 failures (12-10)'
- id: HOST-CI-YARN-LOCK
  title: 'Host Windows CI: kotlinWasmStoreYarnLock finds no yarn.lock'
  area: build
  status: done
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  model: opus
  spec: 'Cause tested 12-10: yarn 1.22.17 waiting on --mutex network exits 0 without installing after ~89 s; npm install waited on tooling setup. Fix: tooling setup mustRunAfter npm install.'
  done: 'host 6e4fed6; Build run 48533468972 green on 3 OSes (12-10)'
- id: HOST-CI-APPWINDOWS-DRAG
  title: 'Host Linux CI: AppWindowsTest drag step flaky'
  area: build
  status: done
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  model: opus
  spec: 'Cause tested 12-10: the window manager answer to the first move arrived after the second and put the window back. Fix: wait for componentMoved before the next move.'
  done: 'host d1dfd2e; 100/100 under load; Build run 48533468972 green (12-10)'
- id: GRADLE-BUILDS-ISOLATED
  title: 'GradleBuildsTest flake under load: another test''s Gradle read counted among its own'
  area: tests
  status: pushed
  owner: 'cheap tasks thread (B1mq)'
  priority: P1
  model: opus
  spec: 'Coordinator 12-15 04:24: GradleBuildsTest failed under the whole build''s load ("nothing asked Gradle", 13 vs 14). Find the race and fix it properly, no retries, no longer timeouts; 20 runs under full-build load.'
  progress: '12-15: cause tested: GradleBuildsTest turns GradleBuilds.reads on for the whole process; it ran beside other test classes (CONCURRENT), and a Kotlin colouring test analysing a file of the dittoCODE repository itself had the repository''s build created while reads were on (logged: KotlinColouring.storedMarks -> sourceSetOf -> GradleBuilds.buildOf), so Gradle was asked once more and its model publish moved revisions other tests count (KotlinColouringTest''s "another build''s model analyses nothing" 1 vs 2 is the same cause). Fix: GradleBuildsTest is @Isolated. Whole jvmTest suite under 4 busy loops: repository builds made with reads on 0, GradleBuildsTest passed in all 20.'
  done: 'c051cbf (pushed 12-15); waits for her installed exe'
- id: KOTLIN-RENAME-ONE-STEP
  title: 'Kotlin rename: one step to undo from Enter on, not only once the other files are written'
  area: editor
  status: pushed
  owner: 'cheap tasks thread (B1mq)'
  priority: P1
  model: opus
  spec: 'Coordinator 12-15 06:10: KotlinRenameTest failed under load (B.kt still renamed after undo). Wait on the rename''s completion signal, no sleeps; where the rename is not one atomic step, fix the product. 20 runs under load.'
  progress: '12-15: product bug: KotlinRename tied the step (SharedStep) only after the files not open were written off the interface''s thread, so an undo in between (a person''s Ctrl+Z, or the test reading B.kt as written) undid the open file only and left the others renamed. Fix: the step is tied at Enter with each file not open as its part (OnDisk), written once its text is renamed; an undo or redo before that is followed (undone first, it is not written; redone, it is), each under one lock. The same for KotlinRename.rename. Tests wait on the rename''s last line ("Renamed ..."), and a new one undoes at once after Enter and redoes. KotlinRenameTest 20 of 20 under 4 busy loops, and clean in 13 whole-suite runs under load (the old code failed it in 3 of 7). RustDocumentTest renameInPlaceOfAModuleRenamesItsFile failed once in 20 suite runs: the same race in RustRename (step tied after the server''s edits and the file move), reported, not this row.'
  done: '6eb81c0 (pushed 12-15); waits for her installed exe'
- id: HOST-JVM-BESIDE
  title: 'Native dittoCODE on the host''s JvmBeside and iconBeside'
  area: build
  status: pushed
  owner: 'cheap tasks thread (B1mq)'
  priority: P2
  model: sonnet
  spec: 'Coordinator 12-15 03:22: JvmPart and WindowIcon move onto host 0.26.0''s JvmBeside and iconBeside; delete dittoCODE''s copies, raise the host to 0.26.0; looks and start time unchanged (first frame about 0.15 s).'
  progress: '12-15: JvmPart is the host''s JvmBeside("ditto-ide", headless), the window icon the host''s iconBeside("dittocode.png"); dittoCODE''s copies and LaunchTest (the host''s JvmLaunchTest covers it) deleted; host 0.23.3 -> 0.26.0. Checked in the cloud, linuxX64 release program under Xvfb, README.md, interleaved 6 each: first frame median 185 ms before (dev a7f843f) and after (160-200 vs 170-260); the window''s pictures identical but the caret''s blink. Build: one JVM test, GradleBuildsTest (13 vs 14 Gradle asks), failed under the whole build''s load and passes alone twice with the change and on dev. Waits for her installed exe.'
- id: WATCHER-AT-PC
  title: 'Install watcher gives way while she uses the PC'
  area: build
  status: pushed
  owner: 'cheap tasks thread (B1mq)'
  priority: P0
  model: opus
  spec: 'Coordinator 12-14 16:46 (her PC froze): install-watcher.ps1 ran its job at normal priority and 50% CPU whatever she did. Same rule as moonshine''s holder: input in the last 10 min = Below Normal, 25%, no off-screen ditto-ide --timed or start checks; away = current caps (normal, 50%); a game = Below Normal, 20%, no GPU, smoke or timing. Builds still start at once.'
  progress: '12-14: Share has three modes (game 20%, at the PC 25% Below Normal, away 50% normal) from GetLastInputInfo. Builds and their packaging (with its class cache start, ditto-ide --off-screen --timed) start at once at the current share (coordinator 16:55: fresh exes never wait for her to step away); the smoke and the warm start wait until she has been away 10 min with no game, and her return or a game ends them to run again; a game holds a build start as before. Mode logic tested in pwsh 7.4 with a stub JobHost. Needs the watcher restarted on her PC (installs) to take effect.'
- id: HOST-CI-APPWINDOWS-NOWM
  title: 'Host Linux CI: AppWindowsTest drag step failed again (no window manager)'
  area: build
  status: done
  owner: 'cheap tasks thread (B1mq)'
  priority: P1
  model: opus
  spec: 'Failed 12-14 on host dev 95c1915, run 49258976837: expected 20 but was 0. CI''s display has no window manager; d1dfd2e was proven with Openbox. Cause tested 12-14: with no window manager AWT reports a resize or move at once (XDecoratedPeer.reshape) and takes each X server answer''s place as the window''s (handleConfigureNotifyEvent, getNewLocation NO_WM); the answer to the resize, handled after the second move, put the window back at x 0. Reproduced exactly by holding the answers back until the second move. Fix: the test waits with Robot.waitForIdle until the X server has answered and AWT handled it, after the resize and after the first move.'
  done: 'host ed390f6; 20/20 with no window manager under load, 10/10 with Openbox; Build run 49272856321 green on 3 OSes, Linux AppWindowsTest tests=1 skipped=0 (12-14)'
- id: HOST-STALL-1210
  title: 'dittoCODE stall reports on her PC 12-10 (16 at start)'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P0
  model: opus
  spec: 'All 16 reports: interface thread in SceneWindow.show (window scene made and first composed, classes loaded from jars) over 2 s at start while a frame asked before it waited. Not a hang. FrameWatch timed that ask.'
  done: 'host 36e9fd7 (FrameWatch: a window setting up and asks before its frame untimed; test fails without). Ships in host 0.11.1.'
- id: IDE-71
  title: 'One frame for desktop JVM, native and web'
  area: ide
  status: open
  paused: 'usage 12-10'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: 'Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Step 6: HostWindows, RunEditor.desktopNative and BrowserFrame become one common EditorFrame; save prompt, Preferences, keys page, quick search, crash notice common.'
  accept: 'One frame in common code; the JVM, native and browser programs draw the same picture.'
- id: IDE-72
  title: 'A window system seam; Windows runs the native host'
  area: ide
  status: open
  paused: 'usage 12-10'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  spec: 'Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Step 7: WindowSystem adapter (AWT first, then X11, Win32, AppKit, browser canvas); mingwX64 in the Compose modules (Skia for mingw).'
  accept: 'The native host runs on Windows, Linux and macOS through one seam; each adapter passes one conformance suite.'
- id: IDE-73
  title: 'The module API splits into declarations and content'
  area: ide
  status: open
  paused: 'usage 12-10'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P2
  roadmap: P2 IDE (code editors)
  difficulty: 4
  model: opus
  spec: 'Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Step 8: editor-module-api (data and suspend, no Compose) and editor-module-api-ui (Compose); API version check; one way to save.'
  accept: 'moonshine and dittoCODE on the split API in one host minor version; a module of a mismatched API version is refused by name.'
  progress: '12-10 (B1mq): the split API and refusal by name are on dev (868803baf; host a7ccf69, HostExtensions leaves out a module built for another API version, naming it). Not done: moonshine is on host 0.7.1 and dittoCODE on 0.9.0, not one host minor; it closes when moonshine takes host 0.9.0 with ditto-ide 0.3.0.'
- id: IDE-74
  title: 'A native host runs JVM modules (bridge prototyped and measured)'
  area: ide
  status: open
  paused: 'usage 12-10'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P2
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  spec: 'Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Step 9: prototype the bridge for another runtime (embedded JVM in a native host vs a module process), measure start time, memory and view latency, then build the chosen one with the Kotlin analysis behind dittoCODE as the real case. Web takes multiplatform modules only.'
  accept: 'A native host opens, edits, saves and closes a document of a JVM module; measured costs in docs/frames.md.'
- id: IDE-75
  title: 'toolkit-ui keeps only the desktop JVM adapter'
  area: ide
  status: blocked
  owner: B1mq
  priority: P3
  roadmap: P2 IDE (code editors)
  difficulty: 2
  model: sonnet
  spec: 'Host design (Fable review /mnt/project-files/ide/frame-scheduling/review.md, design host docs/frames.md). Her 12-08 19:05-19:09: run with the review; host and frame multiplatform (web, native, JVM; macOS, Linux, Windows), modules native or JVM in any host, dittoCAD deploys to web. Step 10: Compose interface with no system call moves to toolkit-widgets common; toolkit-ui holds the AWT adapter and system calls behind seams.'
  accept: 'toolkit-ui has no Compose interface code that another target could use.'
  notes: 'Split 12-10 (coordinator): about 4,000 lines on three JVM-only things; done as IDE-75a, 75b, 75c.'
- id: IDE-75b
  title: 'Spelling''s core in toolkit-widgets common'
  area: ide
  priority: P3
  roadmap: P2 IDE (code editors)
  deps: IDE-75
  status: done
  owner: B1mq
  difficulty: 2
  model: sonnet
  spec: 'SpellWords, SpellLexicon, SpellChecker, SpellChecking, Squiggle (about 560 lines) to common: its word lists read as
    resources on every target, no java.util.concurrent or java.util.zip; the system spellers (Windows, macOS, library) stay
    behind toolkit-ui''s seams.'
  accept: 'The spelling core compiles for JVM, linuxX64, mingwX64, macosArm64 and wasmJs; its tests pass; toolkit-ui keeps
    only the system spellers.'
  done: 'host 0fc1d47 (12-10): spelling core in toolkit-widgets common, word lists per target (useSpellLists off the JVM); system spellers in toolkit-ui SystemSpelling.kt. Consumers bumping host import toolkit.ui.spell.installSystem and learnProject.'
  built: 'moonshine 7ad9b50bf installed on her PC 12-10 16:06 UTC, checked there: moonshine-cli editor <project> fileBugReport:directory=... exit 0, report.json version 7ad9b50bf with its screenshots (library b1mq-check-bugreport-*); dittoCODE b552bcc in her installed dittoCODE 28e06752 (15:46), smoke run exit 0.'
- id: IDE-75a
  title: 'The bug report card and its markup in toolkit-widgets common'
  area: ide
  priority: P3
  roadmap: P2 IDE (code editors)
  deps: IDE-75
  status: done
  owner: B1mq
  difficulty: 3
  model: sonnet
  spec: 'BugReportLayer and Markup* (about 1,700 lines) to common, after IDE-75b: toolkit-bugs multiplatform, coroutines for
    AWT EventQueue, threads and CompletableFuture, KeyCodes for AWT key codes, Skia bitmap access on every skiko target.'
  accept: 'The card and markup compile for every target; MarkupTest, MarkupUiTest, BugReportLayerTest pass; toolkit-ui keeps
    no part of them.'
  done: 'host 40e714c (12-10): BugReportLayer and Markup* in toolkit-widgets common, toolkit-bugs multiplatform (BugFiler), coroutines for EventQueue and threads. BugReporter now takes scope, capture, filer, source, reveal and spelling.'
  built: 'moonshine 7ad9b50bf installed on her PC 12-10 16:06 UTC, checked there: moonshine-cli editor <project> fileBugReport:directory=... exit 0, report.json version 7ad9b50bf with its screenshots (library b1mq-check-bugreport-*); dittoCODE b552bcc in her installed dittoCODE 28e06752 (15:46), smoke run exit 0.'
- id: IDE-75ab-consumers
  title: 'dittoCODE and moonshine on the host release with IDE-75a and IDE-75b'
  area: ide
  priority: P3
  roadmap: P2 IDE (code editors)
  deps: IDE-75a, IDE-75b
  status: done
  owner: B1mq
  difficulty: 1
  model: sonnet
  spec: 'Once a host release carrying 0fc1d47 and 40e714c is served (after 0.10.3, which is fecdf07), raise dittoCODE''s and
    moonshine''s catalogs to it: import toolkit.ui.spell.installSystem and learnProject where SpellChecking''s system calls
    are used, and build BugReporter with its new constructor (scope, capture, filer, source, reveal, spelling).'
  accept: dittoCODE CI green on the bump; moonshine landed with land.sh and its check passed.
  done: 'dittoCODE 1309e54 on host 0.11.0 (CI green); ditto-ide 0.6.0 published from it; moonshine 25d269629 on host 0.11.0 + ditto-ide 0.6.0 (gate passed, landed 12-10).'
  built: 'moonshine 7ad9b50bf installed on her PC 12-10 16:06 UTC, checked there: moonshine-cli editor <project> fileBugReport:directory=... exit 0, report.json version 7ad9b50bf with its screenshots (library b1mq-check-bugreport-*); dittoCODE b552bcc in her installed dittoCODE 28e06752 (15:46), smoke run exit 0.'
- id: HOST-0111-BUMP
  title: 'dittoCODE and moonshine on host 0.11.1 (stall watch fix, native prefetch)'
  area: ide
  priority: P2
  roadmap: P2 IDE (code editors)
  status: done
  owner: B1mq
  difficulty: 1
  model: sonnet
  spec: Raise both catalogs from host 0.11.0 to the patch 0.11.1, which fits ditto-ide 0.6.0.
  accept: dittoCODE CI green; moonshine landed with land.sh.
  done: 'dittoCODE dba745d (CI green); moonshine 7ad9b50bf (gate passed, landed 12-10).'
  built: 'moonshine 7ad9b50bf installed on her PC 12-10 16:06 UTC, checked there: moonshine-cli editor <project> fileBugReport:directory=... exit 0, report.json version 7ad9b50bf with its screenshots (library b1mq-check-bugreport-*); dittoCODE b552bcc in her installed dittoCODE 28e06752 (15:46), smoke run exit 0.'
- id: IDE-75c
  title: 'The file picker, file browser and opening card in toolkit-widgets common'
  area: ide
  priority: P3
  roadmap: P2 IDE (code editors)
  deps: IDE-75
  status: open
  difficulty: 4
  model: opus
  spec: 'FilePicker, FileBrowser, FileVisibility, OpeningCard (about 2,700 lines) written on java.nio Path, java.time, the AWT
    clipboard and toolkit.shell places: a common file seam over toolkit-files'' FileStore (dates, watching, places), then the
    move.'
  accept: 'They compile for every target and their tests pass; toolkit-ui has no Compose interface code another target could use.'
- id: IDE-66
  title: 'The IDE shows no false unresolved code in its own sources'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: 'Coordinator 12-08 14:48: the PLAT-09 Linux smoke picture of the IDE (/mnt/project-files/platforms/plat-09-ide-linux.png, dev 281036a4b) shows red unresolved-code squiggles across its test project''s Kotlin (ditto-ide-app/src, IdeTestWindow.kt). Zero unresolved is her rule (BUILD TOOLS, 12-02). Find the cause (tested) and fix it.'
  accept: 'The smoke picture shows no false problems, and smokeIde fails where its Kotlin file has any unresolved reference.'
  done: '12-08: cause tested with the packaged IDE''s smoke: Gradle failed to read moonshine''s build for the IDE ("Cannot query the value of this provider ... compileKotlinJvm destinationDirectory"): the model script read every project''s compilations from each project''s model builder, which made other projects'' tasks unconfigured. The script now reads only its own project; which classpath files a project makes is matched in IdeModelText from each project''s own makes lines (IdeModelTextTest). Unchanged otherwise, the smoke''s file then resolves fully (/mnt/project-files/ide/ide-66/ide-smoke-linux.png). Also: while a build''s model is still to come a file shows no problems and is analysed again when it comes; a file is analysed again only for its own build''s model (KotlinColouringTest.anotherBuildsModelAnalysesNothing, the theme test''s flake); smokeIde waits for the model and fails on any error the IDE finds in its file.'
- id: IDE-63
  title: 'Editor modules can be JVM, native or multiplatform'
  area: ide
  status: done
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 3
  model: opus
  spec: '12-08 01:37: ''We need the IDE core, the editor module, to be multiplatform and native BTW. Moonshine and the host etc need to support this. The host and frame need to also be multiplatform. We need editor modules to be native or JVM and/or multiplatform and moonshine and other apps using the host setup need to support that as well. Some of apps (e.g. Dittocad) are multiplatform including webassembly. Moonshine should also consume the editor module via gradle repo.isycat.com. The standalone is obviously a standalone app and that part must not be published to maven''. The module API is common code; a module built for any target the app has is loaded on it: JVM by ServiceLoader, native and wasm by the app''s build linking the module in (no reflection). moonshine and dittoCAD support all three kinds.'
  accept: 'Tests: a commonMain-only module, a JVM-only module and a native module each load in a host on their targets.'
  done: '12-08: host 0.5.0 (ed197d6, CI green on Linux, Windows and macOS). Compose modules build for macosArm64 (Compose''s only native desktop), toolkit-text/-files/-shell also for linuxX64 and mingwX64; NativeHost with NativeFileStore and toolkit.shell.Outside (Finder, FileManager1 over D-Bus, Explorer). editor-module-host tests: CommonModuleTest (commonMain-only module), JvmModuleTest (JVM-only, ServiceLoader), NativeModuleTest (native-only on C stdio, run on the macOS runner) each open, edit, save and close a document. moonshine and dittoCODE (29a0c3c) on 0.5.0. Native Linux/Windows desktop programs: IDE-64.'
- id: IDE-64
  title: 'Host and frame run as Kotlin/Native desktop programs'
  area: ide
  status: in-progress
  progress: '12-08: design https://github.com/isycat/ditto-editor-module-host/blob/dev/docs/editor-module-native.md (f2b68dc, reviewed): Compose''s own UI and Skia built for linuxX64 and mingwX64 (published for macOS only; skiko has no mingw), the only path that can be pixel-identical to the JVM host; moonshine-compose''s UI is held to 2/255, not identical. Steps: macOS native frame picture hash vs JVM, then Linux, then Windows (Skia as skiko''s Windows release builds it, behind a C interface).'
  owner: 'Moonshine IDE thread (Jfx2)'
  priority: P1
  roadmap: P2 IDE (code editors)
  difficulty: 5
  model: opus
  spec: '12-08 01:37: ''We need the IDE core, the editor module, to be multiplatform and native BTW. Moonshine and the host etc need to support this. The host and frame need to also be multiplatform. We need editor modules to be native or JVM and/or multiplatform and moonshine and other apps using the host setup need to support that as well. Some of apps (e.g. Dittocad) are multiplatform including webassembly. Moonshine should also consume the editor module via gradle repo.isycat.com. The standalone is obviously a standalone app and that part must not be published to maven''. Compose Multiplatform''s UI has no Windows or Linux native target (JVM, Android, iOS, web only), so a native desktop host needs its own drawing path. Design first (docs/editor-module-native.md): Compose runtime with a native renderer (as moonshine-compose does) versus skiko on native; choose by measured start time and looks (pixel-identical to the JVM host).'
  accept: 'Design reviewed; the chosen path draws the host''s standard look on linuxX64, mingwX64 and macosArm64 identical to the JVM picture.'
- id: IDE-94
  title: The game engine's tests of ditto-ide features move here, run on dittoCODE's own fixtures
  area: ide
  status: open
  priority: P1
  difficulty: 2
  model: sonnet
  risk: Coverage must not drop between the two repositories; the engine deletes its copies only after these pass in dittoCODE CI.
  deps: none
  files: 'From the engine''s moonshine-ide-editor/src/test (named here only in this row): KotlinCompletionTest, KotlinExtractFunctionUiTest, KotlinInlineUiTest, KotlinIntentionsUiTest, KotlinIntroduceVariableUiTest, IntroduceVariableScreenTest, KotlinRenameTest, MarkdownPreviewUiTest, ProjectFindTest, CodeContextMenuUiTest, CodeBenchmark -> ditto-ide / ditto-ide-module tests'
  spec: '12-10: the engine integrates dittoCODE only through published artifacts. These tests check ditto-ide behaviour (completion, refactoring UIs, rename, Markdown preview, Find in Files, context menu, typing cost) through the engine''s editor session. Port each onto dittoCODE''s fixtures (CodeScene, OffScreenScene, a host session as ditto-ide-module''s tests make it), same cases and assertions, no engine names (productFree). Then the engine deletes its copies.'
  accept: 'Every case of the listed tests runs in dittoCODE (:ditto-ide:test or :ditto-ide-module:test) and passes in CI on 3 systems; productFree passes; the engine''s copies deleted.'
- id: PKG-1
  title: 'The installed exe is self-contained: nothing it loads comes from a build directory'
  area: packaging
  status: done (not reproduced, 12-10)
  priority: P1
  difficulty: 2
  model: sonnet
  risk: Low.
  deps: none
  files: ditto-ide-app/build.gradle.kts, host ditto-build-logic ClassArchive, Packaging
  spec: 'Coordinator 12-10: the installed exe loads lwjgl from D:/w/dittoCODE-package/... instead of its own unpacked copy.'
  progress: '12-10 measured on her PC (installed 80b90dc2, and 9c7afa13 before): a running ditto-ide loads lwjgl.dll from its own <apps>/ditto-ide-<hash>/app/, nothing from dittoCODE-package; the cfg has no build path (-Dorg.lwjgl.librarypath=$APPDIR). What does name the build directory: ditto-ide.aot records the training class path, 104-109 absolute jar paths under D:\w\dittoCODE-package\ditto-ide-app\build\image\ditto-ide\app. The JVM maps them to the installed directory (longest common prefix substitution, all jars ok, AOT-linked classes true), so the cache is valid when moved. The report came from the pipeline check without more evidence; nothing loads from the build directory. Closed.'
  accept: 'Process modules of a running installed exe, with the build directory absent or renamed, all under its own apps directory; a start with D:/w/dittoCODE-package removed draws and uses its cache.'
- id: PKG-2
  title: The class cache is trained on a private desktop without toolkit-desktop.exe, and its size is checked
  area: packaging
  status: built
  priority: P1
  difficulty: 3
  model: opus
  risk: The cache is every start's speed; a smaller cache that holds fewer classes is a regression.
  deps: PKG-1
  files: host ditto-build-logic ClassArchive, toolkit-ui PrivateDesktop (startThere), ditto-ide-app/build.gradle.kts
  spec: 'Coordinator 12-10: the installed exe''s class cache is 163 MB against 16.8 MB from a build outside the private desktop; packaging should train it on a private desktop without relying on toolkit-desktop.exe.'
  progress: '12-10 a546839 (host 0.12.1, ClassArchive.train runs the start through the toolkit''s desktop program and fails where it restarted): built on her PC from her normal desktop, training passed, no restart message, ditto-ide.aot 163,708,928 B (was 16.7 MB from that desktop), packageIde plus singleIde 3 m 5 s. The watcher tried a546839 before 0.12.1 was served and failed; the next dev head installs it. Child assembly failure on the private desktop ("failed to map relocation bitmap") not investigated: with one JVM it does not occur. Installed 12-10 20:00:46: 33719aa (record ditto-installed.txt, exe ditto-ide.exe 218,794,772 B, 19:56:38), warm start ran; includes a546839. Watcher now retries a failed head with backoff (holder.ps1). 12-10 CAUSE FOUND (tested on her PC, installed 80b90dc2 copied to scratch, training start from her desktop with --off-screen): the start runs again on a private desktop (PrivateDesktop.startThere), so two JVMs hold the same -XX:AOTCacheOutput. The child (18,387 classes) ends first and its cache assembly fails ("failed to map relocation bitmap", no .aot written); the parent on her desktop (1,723 classes) then writes the cache: 16.7 MB, 16.2 MB in a second run. So the 16.8 MB cache is the defective one (about 1.7k classes), and 163 MB is the correct full cache, which a build run whole on a private desktop (one JVM, no restart) makes. Not yet known: why the child''s assembly fails. Fix: the training start is one JVM on a private desktop, and ClassArchive.train fails where the cache holds far fewer classes than the start loaded. Earlier: installed ditto-ide.aot 163,250,176 B (9c7afa13) and 163,905,536 B (80b90dc2), same file in the build output. 12-02 notes had 17,878 classes served from a cache; a cache of that many classes (Compose, Kotlin analysis) is expected to be large, so 163 MB may be the full cache and 16.8 MB the odd one. Hypothesis to test: a training start off the private desktop restarts itself through PrivateDesktop.startThere with the same -XX:AOTCacheOutput, and the waiting first JVM writes its small cache over the child''s. Needs a measured 16.8 MB case (classes count via -Xlog:aot) before any change.'
  accept: 'One training start on a private desktop, no helper program from the product; the cache holds the classes of a start (count from -Xlog:class+load source: shared objects file, same as 12-07''s 17.8k) and its size is recorded here.'
- id: PKG-3
  title: 'The install watcher lives in the repository, product-free'
  area: packaging
  status: in-progress (owner: install watcher thread 12-11)
  priority: P1
  difficulty: 3
  model: opus
  risk: It builds and installs every dev head on her PC; a rewrite must keep the live behaviour (CPU and memory caps, game hold, smoke, warm start, retry with backoff).
  deps: none
  files: scripts/install-watcher.ps1, scripts/install-watcher.cs (new); on her PC D:\w\zz-scratch\installs\holder.ps1 (its ditto mode retired)
  spec: '12-10: the watcher that builds and installs each dev head is holder.ps1 on her PC, in no repository, and it holds another product''s install loop and paths (19 lines name it), so it cannot be committed here (productFree). It needs dittoCODE''s own: its own install directory, its own source of the desktop program, its own start and restart, its own lock and log. The retry with backoff (a failed head is retried 1, 2, 4, 8, then every 10 minutes while it is dev''s head; a new head replaces it) is in the live file since 12-10 20:01.'
  accept: 'scripts/install-watcher.ps1 passes productFree, runs the same job on her PC with the old holder retired, a new dev head is built and installed by it with no step by anyone, and install-watcher.ps1 -Check exits 1 while the install is behind.'
  progress: '12-11 cause of the missed heads (tested from the holder''s logs and the installs session''s transcript): dittoCODE was built only by a child of the other product''s holder. At 18:00:53 that session stopped its holder over PC load (dota2 running, another agent''s cargo build), which killed a25a979''s build mid-way (its build.log ends at singleIde, no process of the job after 18:00:43); its restart at 18:01:56 was refused by the session''s auto-mode classifier, so nothing followed dev until she asked at 19:11. Fix: dittoCODE''s own watcher in this repository, its own job and lock, a status line every 10 s and a -Check that fails when behind; holder.ps1''s ditto mode retired (its child only waits). Proof 12-11: 13ca0e1 pushed 19:39, installed 19:44:47 with no step by anyone (the old child built it; the new watcher, running since 19:39, left it to that builder); then 6be2209, dc282ac and 5949b00 the same, each within 6 min of its push; -Check prints current. Fixed on the way: $script:state overwrote $State (dc282ac), and the watcher now gives a head up when the old builder starts it after it (5949b00; both had smoked dc282ac at once). Smoke in the watcher''s own clone alone: 43 s. Left: the old child (holder 11756''s, started by the other installs session) ends when that holder restarts, which no longer starts it; from then the new watcher builds every head itself. 12-13/12-14: the watcher died with each session that started it (12-11 21:07, 12-12 19:33, 12-14 04:15 and 14:23), leaving dev heads unbuilt for hours. ee75e03: install-watcher.ps1 -Start starts it outside the session''s process tree, tied to the Claude app''s process in its kill-on-close job (her 12-14 answer: it must not run outside Claude). Switched 16:53 (watcher 38300, tied to the app''s 37280); ee75e03 itself installed 16:55:57 by it.'
- id: HOST-CI-TARGETS
  title: 'The host''s Build jobs check their own system''s targets, in parallel'
  area: ci
  status: pushed
  priority: P1
  difficulty: 3
  model: opus
  risk: A target is checked only where its job runs; the Linux job compiles every target''s main code and checks the ABI, and publishing builds all.
  deps: none
  files: 'isycat/ditto-editor-module-host: build.gradle.kts (ditto.system), .github/workflows/build.yml, .github/scripts/start-times.sh'
  spec: 'Coordinator 12-10: the host''s Build macOS job built every target on a 3-core runner and took 17 to 55 minutes; aim 10 minutes per job on every system, no check dropped (moving checks to a daily run needs her OK).'
  progress: '12-10 host, all green. Per job minutes, before (d72b2fc) to after: Linux 21 to 4 (9 on a run with changed code); Windows 28 to 7 (JVM tests) plus 14.5 (native links and tests; 5 when cached); macOS over 30 (killed) to 5 (JVM tests), 5 (native), 4 (picture), 4 (start) (86d113e, run 48662075577: every job 4 to 5.5 min, all 7 jobs). Cached numbers are for a run whose sources did not change since the last run on dev (Gradle build cache hits); a run with changed code takes what 662cb04 took: Linux 9, Windows 7 and 14.5, macOS build 15.5 (before its split), start 11, picture 4.5. Commits: 82dabeb (-Pditto.system, macOS split into build, picture, start), 3ab831c (Windows split in -Pditto.part=jvm and native; Gradle build cache written on dev: setup-gradle wrote it only on the default branch main, which dev is not, so no run reused another''s compiles and links), c64e32b (the native part still builds the JVM tests'' classes), 662cb04 (LinuxLibraries.install synchronized: parallel module tasks threw OverlappingFileLockException), 86d113e (macOS build in jvm and native parts). Not mine, one line: X11HiddenTest (toolkit-ui integrationTest on Xvfb) failed once, capture 320x240 against 639x479, and passed on rerun and on 82dabeb: a flake to fix by its owner. Left: a change that touches the root of the module graph rebuilds everything and takes the uncached times, Windows native 14.5 and macOS 15 being the longest; next cut would be to split the native links by module, or a larger runner.'
  accept: 'Every job of a Build run under 10 minutes on the 3-core macOS runner and on Windows, every check still run in some job.'
- id: HOST-X11HIDDEN-FLAKE
  title: 'X11HiddenTest failed once: the capture was 320x240, the scene laid out 639x479'
  area: ci
  status: open
  priority: P2
  difficulty: 3
  model: opus
  risk: A test of the hidden-window capture on X11; if the cause is in Egl.Window.deviceSize it also shows as a wrong-size first frame.
  deps: none
  files: 'isycat/ditto-editor-module-host: toolkit-ui src/integrationTest X11HiddenTest, toolkit-ui host/Egl.kt (Window.deviceSize, known), host/SceneWindow.kt (render, fit)'
  spec: 'Coordinator 12-10: find the cause of the flake and fix it with no retries or sleeps. Seen once, in the Linux job of 662cb04 (toolkit-ui:integrationTest): "the capture is the surface whole expected:<(639, 479)> but was:<(320, 240)>"; the rerun of the job and the run of 82dabeb passed.'
  progress: '12-10 not reproduced. Host 5376901 and 0f7994e: the failure message now lists the window, canvas, surface and laid-out sizes and the picture''s, and a dispatch of build.yml with inputs[repeat]=<module>:<task>:<class>:<count> runs one test over and over, with every core busy beside it. 40 runs unloaded: 0 failures; 120 runs with every core busy (run 48668358525): 0 failures. Hypothesis, untested: Egl.Window.deviceSize caches the X server''s geometry (XGetGeometry) in known and drops it only on AWT''s componentResized, which Java posts when it sets the bounds, before the server has applied them, so a read right then keeps the old size; the picture (320x240, read after fit) and the later laid-out size (639x479) then differ. The next failure carries the sizes that confirm or refute it. A test that forces the ordering was considered and not written: the order in question is between AWT''s request, buffered on AWT''s own connection (XConfigureWindow, flushed when AWT next syncs), and a read on the toolkit''s connection, and nothing in a test controls either (XGrabServer from a third connection holds the read itself back, so the stale read cannot be seen). Reading the size from AWT''s own bounds, or invalidating on the server''s ConfigureNotify, would remove the dependence on the order, but is not made until a failing run''s sizes show this is the cause.'
  accept: 'The cause named from a failing run''s sizes, fixed without retries or sleeps, and 120 runs under load with 0 failures.'
- id: NATIVE-WHITE-START
  title: 'No white window as dittoCODE opens'
  area: looks
  status: built
  priority: P0
  difficulty: 2
  model: opus
  risk: The window is held off the screen until its first frame; one that never draws it must still show.
  deps: none
  files: 'isycat/ditto-editor-module-host: compose-native ui (ComposeWindow.desktopNative/mingw/linux)'
  spec: '12-13: "we are flashing white at the start of the big window"; "We should avoid showing blank, but if we ever have to it needs to match system dark/light mode".'
  progress: '12-14 installed 8ca199dc (host 0.19.3, compose-native 1.12.2-8): the first frame is painted on the window with GDI before it is shown (host 54be855). Before: white, then on her desktop the grey fill at every start (the card''s swap of a cloaked window does not reach it; glFinish was not enough). Hidden desktop, 6 starts: the first picture seen is the interface. A hidden desktop is not composited, so only her own look shows what her screen shows.'
  accept: 'Frame captures of her installed ditto-ide.exe from a private desktop: the first visible picture is the interface, no white picture.'

- id: UNDO-HISTORY-ARROWS
  title: 'Undo and redo list their steps, in every host program'
  area: ux
  status: done (installed db517a60, 12-14 02:31 her time, checked on her PC)
  priority: P1
  difficulty: 1
  model: sonnet
  risk: none known; the arrows were dittoCAD's (undoSteps, off by default), dittoCODE never turned them on.
  deps: none
  files: 'isycat/ditto-editor-module-host: editor-module-frame HostParts.kt (UndoButtons), EditorProgram.undoSteps removed'
  spec: '12-13: "the undo/redo buttons don''t have the nice dropdown menu and dropdown indicator ... they need it. seems solveable at host level".'
  progress: '12-14 host 0.19.3+ (6629f06): the arrow beside undo and redo is always drawn for every host program (opt-in removed). Checked in her installed exe db517a60 on a private desktop with a scratch home: both arrows greyed with no edits; after 3 edits the undo arrow lists the steps newest first, choosing the second undoes two, redo lists them back.'
  accept: 'Her installed ditto-ide.exe, captured on a private desktop with a scratch home: an arrow beside undo and redo; with edits made it lists the steps, choosing one takes that many.'
- id: NO-HOME-TAB
  title: 'No home tab while a directory is open'
  area: ux
  status: done (installed e068cfcb, 12-14 13:18 her time, checked on her PC: no home tab with a directory open, empty middle #121317 = empty .kt editor; no-directory start page then still panel grey, fixed 12-14 (the owner: right pane background still wrong); host untouched, so dittoCAD and moonshine are unchanged)
  priority: P1
  difficulty: 2
  model: sonnet
  risk: The home tab is the host's (dittoCAD and moonshine use it); dittoCODE must drop it without changing them. What the old JVM dittoCODE showed with no directory open is checked before deciding that case.
  deps: none
  files: 'isycat/ditto-editor-module-host: editor-module-frame; dittoCODE native program'
  spec: '12-14: "what is this home tab?"; "should it even be there while we have a dir open? no". An empty house-icon tab shows before the file tabs in the installed ditto-ide.exe, with an empty editor area when selected.'
  progress: '12-14 cause: the host's start tab (EditorProgram.startTab, default true), which the program's own start page and its empty middle sat behind, on the JVM program too. ideProgram now sets startTab = false (host 0.20.0) and its empty middle takes the code theme's background. Also in scope (12-14): the empty editor panel''s background colour is wrong; it must match an empty code editor.'
  accept: 'Her installed ditto-ide.exe, captured on a private desktop: no home tab with a directory open; the empty panel is the colour of an empty code editor; the no-directory case matches what the old program showed; dittoCAD and moonshine unchanged.'
- id: MIDDLE-AUTOSCROLL
  title: Middle mouse autoscroll in every view that scrolls
  area: ux
  status: built, checked (in her installed exe 0637544, 12-15 14:18; dittoCODE 080ab6b on host 0.26.3)
  owner: 'middle mouse thread (12-15)'
  priority: P1
  difficulty: 3
  model: opus
  deps: none
  files: 'isycat/ditto-editor-module-host: toolkit-widgets MiddleButtonAutoScroll.kt (used in ScrollColumn, QuickSearch, ConsolePanel, HistoryPanel, FilePicker); dittoCODE: MarkdownView, MarkdownLive, FileTree, popups, CodeView + MiddleButton setting'
  spec: '12-15: "we don''t have middle mouse scrolling aaah!" Then: "it should do the same as all of our other apps: toggle, hold, drag, scroll at reasonable rate that makes sense based on distance"; "dont touch the multiselect! This only applies to views like full preview markdown"; "add this as an option ... in settings: middle mouse toggle scroll|multi text select". "We don''t yolo fork compose": built on Compose''s public scroll API only, compost''s middle_button_autoscroll ported (speed curve, click toggles, hold and drag, wheel or any press ends it).'
  accept: 'Her installed ditto-ide.exe, on a private desktop with a scratch home: a middle click or hold-and-drag scrolls the Markdown preview, the file tree and the settings pages; the code editor still selects columns, and autoscrolls when Preferences ▸ Code ▸ Middle button says so.'
  progress: '12-15: a first try changed compose-native''s window (wheel injection); stopped before any publish, reverted, never on dev. Redone as a per-view modifier in the host (published in 0.26.3) and dittoCODE 50ba18d, 080ab6b. Installed 0637544 checked on a private desktop with a scratch home: the native dll holds the setting and the modifier; a 300-line Markdown file and a .txt start clean (exit 0, first frame 290 and 266 ms). 12-15 14:40 checked by hand in installed 0637544 (private desktop, posted window messages, captured frames): click toggles in Preview and Live (first heading 1 to 16 to 25, a left click stops it); hold and drag up scrolls up and stops on release (3 of 3); code editor default selects columns lines 6-14, no scroll. Then (14:50): cursor read with GetCursorInfo is the up/down one (SIZENS) while active in Preview, file tree and language picker, the arrow after; file tree (150 files) and language picker scroll and stop on a left click. Not proven: smoothness, Go to symbol, Find in files, editor set to autoscroll. No origin mark is drawn where the middle click was (browsers draw one). 12-15 her rule: one global choice for every code editor; a module may override it for its own editors (LanguageModule.middleButtonAutoscroll, 46fbb35; no module does yet).'
```
