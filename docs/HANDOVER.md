# dittoCODE handover

Everything a new owner needs to run dittoCODE alone: what it is, where its parts live, how to build, test, publish and
ship it, how her installed exe is made, the architecture, the owner's standing rules and the open work. Written 12-10
for an owner with no earlier context, who takes full responsibility for every part of dittoCODE, including the editor
module host it stands on and publishing the editor module. Read [AGENTS.md](../AGENTS.md) (the rules for every change)
and [backlog.md](backlog.md) (every task) beside it.

The owner owns the product. She judges only what she runs: the exe installed on her PC.

## 1. What dittoCODE is

- A code editor: Kotlin (full analysis, refactorings, completion, usages), Java read by the Kotlin analysis, Rust
  (rust-analyzer), Slang (slangd), JSON, YAML, TOML, CSV/TSV tables, Markdown (live view styled as GitHub), with Gradle
  builds read the way a terminal in the project's directory would read them.
- One program, `ditto-ide` (`ditto-ide.exe` on Windows), built from this repository only. The same editors are also an
  editor module (`ditto-ide-module`) that any program on the editor module host embeds.
- Targets: Windows, Linux and macOS alike. Her machine is Windows; she judges by her installed exe.
- Goal now (P0): the program becomes a Kotlin/Native program that shows a usable window in under 0.5 s on her PC
  (section 9).

## 2. Repositories and how they relate

| Repository / place | What it holds | Branch |
|---|---|---|
| `isycat/dittoCODE` (this one) | the code editors, the editor module, the program and its packaging | `dev` |
| `isycat/ditto-editor-module-host` ("the host") | the editor module API, host (documents, tabs, undo, commands, modules), frame (windows, tab bar, menus), toolkit (files, keys, text, crash reports, packaging, Gradle build logic), the module bridge, and `compose-native/` (Compose UI + Skia built for Linux and Windows native) | `dev` |
| https://repo.isycat.com | the Maven repository every `com.isycat` artifact is published to and read from | |
| her PC | where her exe is built and installed (section 6) | |

- dittoCODE takes the host from repo.isycat.com at the version in `gradle/libs.versions.toml` (`editor-module-host`),
  never as a source copy or submodule. A change dittoCODE needs in the host goes to the host's `dev`, is published,
  then the catalog here is raised.
- The host also publishes the Gradle plugins `com.isycat.native` and `com.isycat.packaging` (in `ditto-build-logic`)
  at the same version; `settings.gradle.kts` reads both versions from the catalog.
- `com.isycat.compose:<module>-<target>` (version `1.12.2-<revision>`, today 1.12.2-2) is Compose Multiplatform 1.12.2
  built from source for linuxX64 and mingwX64, which JetBrains does not publish. `ditto.gradle.ComposeNativeVariants`
  (host build logic, applied by `com.isycat.native`) adds those variants to `org.jetbrains.compose.*` so a common
  `implementation(compose...)` resolves natively.
- Other programs consume the published `ditto-ide-module` and the host. dittoCODE never names them, never holds their
  code and is never built by them: `./gradlew productFree` (part of `check`, list in `product-free.txt`) fails on any
  file here naming one. Their languages plug in from outside through `KotlinDialect` (a ServiceLoader interface).
- Local clones used so far (cloud): host at `/home/user/host-dev`, dittoCODE at `/home/user/code-extract`. Clone fresh
  in a new container; `gh` works only through `gh api` (REST).

### Host modules worth knowing

- `editor-module-api` (declarations: EditorModule, FileType, DocumentModel, TextModel; all targets),
  `editor-module-api-ui` (content: EditorExtension, FileDocumentType, EditorDocument, DocumentContext). Version
  string `EditorModuleApi.VERSION`, checked when a host loads a module. Design: host `docs/module-api-split.md`.
- `editor-module-host` (headless core), `editor-module-frame` (the standard look: windows, tab bar, menus; JVM, wasm,
  native via `composeNativeMain`), `editor-module-desktop-app` (the `notes` native sample program),
  `editor-module-browser-app` + `editor-module-sample` (browser page, unpublished).
- `editor-module-bridge`: `ModuleBridge(javaHome).service(codec, ServicePart.Jvm(classPath, impl))`; a native program
  calls JVM code (the Kotlin analysis) through it. Today the JVM starts in the same process over JNI on the first call
  (JNI_CreateJavaVM 30-35 ms, 3.5-4.2 us a call); a separate worker process can replace it behind the same API. Design:
  host `docs/module-bridge.md`.
- `toolkit-frames` (FrameScheduler: one frame scheduler in common code, platform gives only a clock and a pump; idle
  time after a frame runs lazy-list prefetch), `toolkit-ui` (desktop JVM adapter: SceneWindow, FrameWatch stall
  reports), `toolkit-widgets` (common widgets: tab bar, bug report card, spelling core, IdlePrefetch),
  `toolkit-files` (FilePath, FileStore on every target: JVM, native POSIX/Windows, browser), `toolkit-model` (keys,
  keymap, undo), `toolkit-text` (Fluent strings), `toolkit-crash` (crash and stall reports), `toolkit-package`
  (single-file launcher: one exe that unpacks once beside itself), `toolkit-shell` (`Outside`: the only way to start
  another program for the person; tests are refused), `toolkit-app-shell`.
- Design docs in the host: `docs/frames.md` (frame scheduling rules and landings), `docs/multiplatform.md`,
  `docs/editor-module-native.md` (native host and Compose native), `docs/module-bridge.md`, `docs/partial-redraw.md`
  (IDE-77, blocked).

## 3. Process

- All work on `dev` in both repositories. Commit small, push each commit once its tests pass. Never force-push `dev`,
  never `git add -A` (add by path), no long-lived branches. A branch other than `dev` gets no CI unless you dispatch
  `build.yml` with `ref=<branch>`.
- Gate here: the changed modules' tests (`./gradlew :ditto-ide:jvmTest`, `:ditto-ide-module:test`, ...), then
  `./gradlew build`, push, then watch the CI run (`gh api repos/isycat/dittoCODE/actions/runs?head_sha=<sha>`) and
  fix or revert a red one at once. Same in the host (its CI also runs `platformCode`, `outsidePrograms` and
  `productFree`, and the ABI check).
- Work has three states only: in progress, pushed, built. Built = in the exe installed on her PC and checked there.
  "If it's not in a user-testable binary, it has NOT been delivered AT ALL" (12-10). Do not stop at "pushed"
  or "published": confirm the installed commit, check it there, then mark the row done with `built`.
- Run times: "10 mins is heavy, 45 minutes is illegal". A run over 10 min is a problem to fix; stop any run at 45.
- Report a cause only after testing it (change that one thing, see the difference). Never say "works" without having
  looked at the result as she will see it.
- Status messages name the exact commit, step, measured progress and next action. No vague status.
- Only work on backlog rows; new feedback becomes a row. Keep the row state current.
- Never run two Gradle builds at once in one container (memory cgroup OOM kills). Stop daemons before a long check.

## 4. Building and testing

- JDK 21 for the build (the packaged program ships its own Java 25, downloaded once into Gradle's home). Rust comes
  from rustup at the version `ditto-ide-native/src/native/rust-toolchain.toml` pins.
- `./gradlew build` (every module, the native library, unit tests), `./gradlew integrationTest` (real windows; on
  Linux the build starts its own Xvfb, `ditto.gradle.HeadlessDisplay`: never wrap Gradle in `xvfb-run`, the
  configuration cache keeps the dead DISPLAY; if that happened, `rm -rf .gradle/configuration-cache`),
  `./gradlew timingBudgets` (alone on the machine only). Benchmarks are opt-in: `-Pditto.ide.bench=true`.
- Run: `./gradlew :ditto-ide-app:run --args="<dir> [file]"`. Packaged: `:ditto-ide-app:packageIde` (app directory
  `ditto-ide-app/build/image/ditto-ide`), `:ditto-ide-app:singleIde` (`build/package/ditto-ide(.exe)`, one file that
  unpacks once beside itself), `:ditto-ide-app:smokeIde` (starts the package, opens its sources, checks it drew and
  analysed them; up-to-date cached, use `--rerun`). `smokeRustAnalyzer`, `smokeSlangd` check the bundled servers.
- The package carries a class cache (AOT) trained on a start with `<repo dir> <Main.kt>`. A copied image loses the
  cache unless copied with `cp -a` (modified times).
- CI: no Linux or Windows Actions jobs (the owner, 12-15: her Actions minutes are spent). Linux builds and tests run in
  the cloud: `./gradlew productFree build integrationTest` in the "dittoCODE" environment. Windows is checked on her PC
  (install watcher). `.github/workflows/build.yml` is macOS only (`smokeRustAnalyzer`) and runs only when dispatched: no workflow in any isycat repo runs on a push, pull request or tag (she has no Actions minutes).
  Publish.yml has no Build-run gate: build and test the exact commit in the cloud first, then dispatch.
- Kotlin/Native native test failures in CI show `AssertionError at null:-1` with no message: put a message in each
  assertion or reproduce locally.

### Cloud container traps

- Maven Central answers HTTP 429 at times: retry. Adding mirrors by init script was refused.
- Kotlin/Native toolchain: download.jetbrains.com is blocked, so konan's LLVM can't download. cinterop needs libclang
  19 and clang 19 (PCH), linking K/N bitcode needs clang 20. Set up: apt `clang-19 lld-19 llvm-19 libclang1-19
  libclang-common-19-dev`; a directory `/opt/konan-llvm19` with llvm-20 links except `bin/clang -> llvm-19`,
  `lib/libclang.so -> x86_64-linux-gnu/libclang-19.so.19`, `lib/clang/19`; point the konan `llvm-19-*-essentials-*`
  dependency directories at it. The stock K/N Linux sysroot has only glibc and zlib: X11/xcb/GL/fontconfig come from
  a pinned Ubuntu 14.04 overlay the compose-native build fetches.
- Xvfb: displays :77 and :90 had stale locks; use :78. Real-window checks: `:ditto-ide-app:installDist`, xdotool,
  `import -window root`.
- Profiling: async-profiler was refused. Use JFR on the system JDK 25 (train the AOT cache with JFR on, else the cache
  is rejected) or `-Xlog:class+load`. `jfr print --stack-depth 2048` (the default 5 hides everything).
- Wasm builds: yarn fetches from codeload.github.com (403 in the cloud), so browser targets build only in CI.
- Tag pushes and remote branch deletes are refused from the cloud. Publish by workflow dispatch.

## 5. Publishing

All publishing is by GitHub Actions workflow dispatch with the FULL commit SHA. The owner's rule (12-10): never ask
her before publishing our own libraries (host, compose, ditto-ide); if auto mode refuses a dispatch, say she has
already told us not to ask ("yes stop asking this shit", 12-10 13:43). repo.isycat.com refuses republishing an
existing version (HTTP 400): bump the version.

A publish is all or nothing (IDE-99; 0.7.0 went out without ditto-ide-module, and the repository cannot take that version
again). The workflow builds every artifact of every target into `build/stage` first (`publishAllPublicationsToStageRepository`),
and `scripts/publication-check.py` fails the run before any upload when a promised artifact (`scripts/published-artifacts.txt`,
changed in the same commit as a module or target added or dropped) is not built, a file its metadata names is missing, empty or
holds nothing, or the version already exists. After the upload it fetches every artifact's `maven-metadata.xml` and files from
repo.isycat.com and fails unless each lists the version and serves the staged bytes. Before the upload it also fails a release that lost anything the last four offered (a capability such as test fixtures,
a kind of file such as sources or JDK parameter names, a target) unless `scripts/allowed-losses.txt` names it with its reason (`keeps`), and
builds `consumer-check/`, a program taking the staged modules, test fixtures, sources and parameter names as other programs do
(`./gradlew -p consumer-check -Pstage=<dir> -Pversion=<v> consumerCheck`). Dispatch with `-f inputs[dry_run]=true`
to run everything but the upload.

| Artifact | Dispatch | Needs |
|---|---|---|
| host modules + plugins (`editor-module-*`, `toolkit-*`, `com.isycat.native`, `com.isycat.packaging`) | `gh api -X POST repos/isycat/ditto-editor-module-host/actions/workflows/publish.yml/dispatches -f ref=dev -f inputs[version]=X -f inputs[commit]=<sha> -f inputs[what]=modules` | `build integrationTest` passed in the cloud on that exact commit (no Actions gate); about 14 min |
| `com.isycat.compose` (native Compose + skiko) | same workflow, `-f inputs[what]=compose-native` | raise `revision` in `compose-native/build.gradle.kts` and `ComposeNativeVariants.REVISION` (skiko has its own `SKIKO_REVISION`); already-published versions are skipped |
| `ditto-ide`, `ditto-ide-native`, `ditto-ide-module` (+ `ditto-ide-services`, `-textmate`, `-oniguruma`) | `gh api -X POST repos/isycat/dittoCODE/actions/workflows/publish.yml/dispatches -f ref=dev -f inputs[version]=X -f inputs[commit]=<sha>` | builds `ditto-ide-native` on each OS and merges them into one jar; about 20 min. Secret `ISYCAT_REPO_MASTER_TOKEN` |

- Served versions: `https://repo.isycat.com/com/isycat/<artifact>/maven-metadata.xml` (compose:
  `/com/isycat/compose/<module>-linuxx64/maven-metadata.xml`). On 12-10: host 0.12.0 (caf4db8: FileStore
  modified/realPath/temporaryDirectory/copy/walk; dittoCODE's catalog still names 0.11.1), ditto-ide 0.6.0, compose 1.12.2-2.
- ABI check (host): Kotlin's built-in ABI validation on every published module (`api/<m>.api`, `api/<m>.klib.api`).
  `./gradlew updateKotlinAbi` rewrites the dumps (~2 min); commit them with the change. Removing or changing public
  API, or adding an abstract member to an interface others implement (FileStore), is a minor version bump.
- Release order when the host's API changes: publish the host, raise `editor-module-host` here, publish ditto-ide on
  it; consumers raise host and ditto-ide in one change. A ditto-ide built on an older host can fail in a newer one
  with NoSuchMethodError (seen 12-09).
- Her rule (12-10 13:43): a ditto-ide release is published only after the dittoCODE exe built from that commit (or a
  later one) is installed on her PC.
- The program (`ditto-ide-program`, `ditto-ide-program-library`, `ditto-ide-app`) is never published. `ditto-ide-program` 0.2.0 on the repository was
  a mistake, unused; the module of that name now (12-11) is the program's common code and native main.

## 6. Her exe: build, install, measure

- Her PC builds and installs the exe itself; nothing is built in the cloud for her. An installs agent on her PC (a
  Remote Control session) builds `:ditto-ide-app:singleIde` and `:singleIdeNative` from every new `dittoCODE` dev head
  at once, installs the native program (`build/package-native/ditto-ide.exe`) as `ditto-ide.exe` (since 12-13; the JVM
  program, `build/package/ditto-ide.exe`, is built for its smoke and not installed), starts it once hidden (so the antivirus scan and the one-time unpack happen before her click), then smoke-tests it
  (`ditto-ide --smoke --off-screen <dir>`: opens a project, analyses and draws a Kotlin file, exits 0). It records each
  install's commit and time; ask for that record to know which commit she has.
- The watcher is `scripts/install-watcher.ps1` (job object: `scripts/install-watcher.cs`), dittoCODE's own:
  `install-watcher.ps1 -Start`, from any Claude Code session, starts it outside that session's process tree, tied to
  the Claude app's process in its own kill-on-close job: it lives while the Claude app is open, whatever session ends,
  and dies with everything it started when she quits Claude (her 12-14 answer: "it's not supposed to fucking run
  outside of claude anyway"). No other program's installs stopping ends it. It builds in its own clone `D:\w\dittoCODE-watch` (a head another builder works
  on in `D:\w\dittoCODE-package` is left to it), installs to `D:\w\dittoCODE-install`, where her taskbar shortcut
  points (her install of record is wherever her shortcut points; never another program's `build\package`, 12-12),
  records the installed commit in `D:\w\zz-scratch\installs\ditto-installed.txt`, its state every 10 s in
  `ditto-watch.txt` and its log in `ditto-watch.log` there. `install-watcher.ps1 -Check` prints whether the installed
  commit is dev's head and exits 1 when it is behind: no watcher running (state older than 2 min), or dev's head not
  installed 20 min after the watcher saw it. A request to spare her PC never stops the watcher: it already drops to
  Below Normal and 20% while a game runs and holds a start then, and to Below Normal and 25% while she has used the PC
  in the last 10 minutes; the build and its packaging (with its class cache start, `--off-screen --timed`) start at once
  at that share, while the smoke and the warm start wait only for a game or a full-screen application, not for her to be away (12-15).
- Her rules for her PC: never open windows on her desktop, no focus stealing, no real OS input, every process we
  start dies with Claude (the session, or for the install watcher the Claude app; nothing scheduled, nothing outside
  Claude), capped at 50% CPU and 16 GB while she is away; Below Normal and 25% CPU, no smoke or warm start,
  while she has used the PC in the last 10 minutes; while a game runs, Below Normal and 20% CPU, no GPU work, install
  when the game closes. Freshness: a new dev head is built at once
  ("2 hours is CRAZY stale"); builds never queue behind another product's.
- Start timings are written by the program to `~/.dittocode/editor/ide-opening-times.txt` (lines "Starting", "Opening"
  in ms). Stall reports (frames stopped over 2 s, `FrameWatch`) and crash reports go to `~/.dittocode/crashes`.
- Measuring a start: warm runs on an idle PC, several starts, a real project directory (with a README, whose preview
  costs 0.2-0.35 s). Her real start 12-10 16:02Z (exe 28e06752): Starting 723 ms, Opening 685 ms.

## 7. Architecture

- `ditto-ide`: code editors. Packages under `ditto.ide`: `code` (CodeView, colouring, themes from VS Code and
  JetBrains schemes, Find in Files, formatters), `code.kotlin` (Kotlin Analysis on the embedded compiler 2.3.20 FIR
  API: KotlinAnalysis, KotlinColouring, completion, intentions, refactorings, import index, JDK parameter names, Java
  sources), `code.rust` (rust-analyzer + own parser via JNI), `code.slang` (slangd), `gradle` (the Gradle model, below),
  `markdown` (commonmark parse; live view; GitHub look), `textmate` (moving to `ditto-ide-textmate`), `toml`, `yaml`,
  `schema`, `table` (CSV/TSV), `keys` (keymap presets: docs/keymap-presets.md).
- `ditto-ide-module`: the IDE as an editor module (code tabs, Files panel, Find in Files), listed as an
  `EditorExtension` service. `ditto-ide-app`: the program (`ditto.ide.app.DittoCodeKt` main, brand, start page,
  splash, packaging tasks). `ditto-ide-native`: Rust library (Cargo). `ditto-ide-services`: what a native host calls
  of ditto-ide through the module bridge (Kotlin checks), proven JVM direct and linuxX64 through the bridge
  (KotlinChecksTest). `ditto-ide-textmate`: the TextMate engine in common code. `ditto-ide-oniguruma`: Oniguruma
  6.9.5_rev1 (VS Code's version): JVM via onig.wasm in Chicory, native as C compiled per target.
- Gradle model: the Tooling API (org.gradle:gradle-tooling-api, only on repo.gradle.org) with an own init script
  (`ditto-ide-model.gradle`) that writes text lines per source set (lenient per configuration, KMP source sets with
  dependsOn, compiler plugins, included builds, generated classes). Kept at `<build root>/build/ditto/ide-gradle.model`,
  re-read when the build files' fingerprint changes. Gradle runs as a terminal there would: the build's wrapper (or
  the nearest above; PATH `gradle` if none), its `org.gradle.java.home` / daemon JVM properties, else JAVA_HOME, else
  PATH java. Daemons the IDE started stop when it ends. Headless check: `ditto-ide --check-resolution <dir> [report]`.
- Frames: one scheduler (host `toolkit-frames`, rules in host `docs/frames.md`): nothing drawn at rest, idle time
  prefetches. Make state-holding singletons on the UI thread before launching IO (a state first made on an IO thread
  killed the recomposer once: IDE-49). A test whose composition fails breaks the shared recomposer for later tests in
  that JVM.
- Settings: per-user data only in `~/.dittocode`; a project's cache in `.<product id>/cache` in the project. Code
  editor settings and keys may come from the embedding program or from dittoCODE's own.
- Analysis heap: a large project's check fits 2 GB (IDE-89).

## 8. The owner's standing rules for dittoCODE

- The bar: "We make flawless, professional, performant software ... better than the industry". Compare with VS Code
  and IntelliJ and measure. No hacks: ask "could this be considered a hack?" of every change. A revert is a stopgap.
- Existing looks stay pixel-identical unless she asks for a change. No regressions.
- No "Files" title or tab bar above the file tree (removed 12-07, she was furious when it came back). No new panels or
  chrome without her approval; new panels open by key or the View menu.
- No features she did not request (the structure view, IDE-91, was reverted 12-09). Gaps found by comparing with other
  tools are not requests.
- Markdown looks like GitHub (github-markdown-css 5.9.0, Chromium's baselines).
- Say "directory" ("dir" in code), never the other word for it. Short, plain, technical language in code, docs and messages.
- Disk: nothing in AppData, no temp files left, no hidden per-user files, no large files in `~/.dittocode`, no cleanup
  schemes ("we don't fill it up in the first place"). One exe that unpacks once into a visible directory beside it.
- Build tools are never configured in the IDE: inferred like a terminal at that location. Every file of her projects
  resolves with zero false errors.
- No backwards compatibility: nothing has shipped; convert once, delete the old, no migrations.
- Start must be instant: usable window under 0.5 s in her installed exe, on her PC. "we shouldn't be scared of
  native" (12-10).
- Do not ask her for operational or technical choices ("do your job"); decide by these rules. Ask only true product
  questions, explained plainly. Never ask her to run commands or route messages.
- Anything sent outside (upstream bug reports, proposals to JetBrains/skiko) needs her OK first.
- Usage: cheap models for drudge work (Sonnet), Opus for design, deep debugging and performance. Never Fable unless
  she asks. On 12-10 usage was at 88% of the week: stay focused.

## 9. The native start (IDE-NATIVE-START, P0)

Decided by her 12-10 14:36: dittoCODE becomes a real Kotlin/Native program on the host's native frame; only the Kotlin
analysis and the Gradle model stay on the JVM, behind the module bridge. Not a stand-in window.

- Why: the JVM program on her PC: main at ~0.6 s, window drawn ~1.5 s, presented ~1.9 s (warm, loaded PC); cloud JVM
  to main 0.30-0.53 s, window 1.4-1.8 s. The `notes` native sample program draws its first frame in 140-170 ms
  (cloud Xvfb). Everything tried on the JVM path (class cache variants, fonts ahead, training flags) is measured and
  recorded in `ide-performance.md` and the IDE-23/IDE-31 rows; native is the only route under 0.5 s.
- Steps (rows IDE-NATIVE-START-a..d):
  - a1 keys as the host's KeyChord/KeyCodes: done (9534095), built in her exe 28e06752.
  - a2 paths and file I/O through `toolkit-files` FileStore with suspend callers: open. Host side added
    modified/realPath/temporaryDirectory/copy/walk on every store (host 1136b6d, 705a949, caf4db8; published as
    host 0.12.0 on 12-10). Next:
    raise the catalog to 0.12.0 and port `ditto/ide/code` first, then the rest (about 60 files use java.nio/java.io;
    `code/kotlin` and `gradle` stay JVM). Trap: `FilePath == Path` compiles and is always false; grep comparisons.
  - b commonmark-java ported to common Kotlin (`ditto-commonmark`): core 04a5638 (all 652 spec examples match) and
    extensions 7342e88 on dev; switching ditto-ide onto the port is in progress.
  - c the native main on the host's `runEditor`, packaged as `ditto-ide.exe` by the single-file launcher: open.
  - d Kotlin analysis and the Gradle model served from the JVM through the bridge: open.
  - Done for c/d's base: TextMate engine common (`ditto-ide-textmate`, b45a67de, runs on JVM and linuxX64),
    Oniguruma (`ditto-ide-oniguruma` 981fcce, fixes 0379e3d4 and 8af261a: its macOS C compile runs only on a Mac).
    CI on 8af261a: green (Build on Linux, rust-analyzer check on all 3 systems), checked 12-10.
  - State at the 12-10 handover, numbers and traps: rows IDE-NATIVE-START (fields numbers, traps) and
    IDE-NATIVE-START-c (progress: what is pushed, next steps in order). Next in order: the code view to common after
    a2's path work, the Markdown view on `ditto-commonmark`, then the native `ditto-ide-app` main packaged into her exe
    and measured on her PC.
- Host work it needs (rows IDE-71, IDE-72, IDE-74, IDE-75c in this backlog): a frame on every target, DPI change when a
  window moves between monitors on Windows (compose-native revision 3; Win32 scale is global today), native file
  dialogs (Linux xdg-desktop-portal `PortalDialogs`, untested; Windows), the single-file launcher starting a native
  program, the bridge's worker process if isolation proves needed. Done: Windows GUI subsystem for native programs
  (host e7d3642, `ditto.gradle.WindowedProgram`), native lazy-list prefetch (compose 1.12.2-2, host 143a35f).
- Native traps: Kotlin/Native per-OS stat field widths (st_mode, st_size) differ: per-OS actuals; mingw lacks some Win32
  enum members (call through GetProcAddress); macOS posix klib has no spawn.h; Linux binaries link `-lfontconfig` and
  need `disableNativeCache` for skiko's nested archives; native locks are atomicfu `SynchronizedObject`; Windows' temp
  path can be 8.3 (RUNNER~1): use the real path. Run `allMetadataJar` locally before pushing native common code.
  `platformCode` (host) refuses single-OS code: a seam lands with all three systems, listed in `platform-code.txt`.
- Accept: her installed exe, warm, real project, usable window under 500 ms over 5 starts; every view pixel-identical
  to the JVM build; Kotlin colours and problems arrive from the JVM side.

## 10. Open work and where decisions are recorded

- [backlog.md](backlog.md): every row, open and done (done rows hold the reasons). Its page:
  https://claude.ai/artifact/WkL2n8QqLq7HM8e2QLgFJV, made by `scripts/backlog-page.py` (58e9ffe). Every backlog push
  runs it and republishes the page. P0: IDE-NATIVE-START and its
  steps, IDE-23 (warm start), IDE-24 (all code resolves). P1: IDE-11 (performance targets against VS Code and
  IntelliJ), IDE-30/31 (Gradle resolution and start analysis), IDE-40 (giant files), IDE-92/92b (Markdown Page Down),
  IDE-65 (core multiplatform), host IDE-67..75. Blocked: IDE-77 (animated pictures cost: needs skiko RenderNode
  bounds upstream, draft proposal waits for her OK), IDE-83 (own shader editor, parked by her).
- Docs here: `ide-performance.md` (the first seconds of a Gradle project), `ide-performance-targets.md` (targets
  against VS Code and IntelliJ, measured with `scripts/ide-bench.py`), `keymap-presets.md`, `languages.md`,
  `rust-support.md`, `table-view.md`, `toml.md`. Host docs in section 2.
- Waiting on her: the Kotlin Analysis API choice and the JetBrains agreement (IDE-11's IntelliJ column), the skiko
  upstream proposal (IDE-77).
