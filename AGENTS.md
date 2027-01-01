# Working on dittoCODE

These rules apply to every change, by people and agents alike. Read this file before any other work, then
[docs/HANDOVER.md](docs/HANDOVER.md): the repositories, building, publishing, her exe, the architecture and the open work.

## What it is

- dittoCODE: a code editor (Kotlin, Rust, JSON, YAML, Markdown, Gradle builds read as a terminal would) that runs as
  its own program, `ditto-ide`, and as an editor module any program on the
  [editor module host](https://github.com/isycat/ditto-editor-module-host) embeds as its module.
- Modules: `ditto-ide` (the code editors; multiplatform: common code in `commonMain` builds for the JVM and natively,
  the JVM-only parts in `jvmMain`, its tests in `jvmTest`), `ditto-ide-analysis` (the Kotlin analysis, the Gradle model and ktlint, on the JVM, with what the editor asks them in common code: it depends on no editor code, as the native library made of it takes up to 40 minutes to build, so what only the editor needs goes in `ditto-ide`), `ditto-ide-<language>` (a language module each, IDE-137: csv, markdown, slang, makefile, shell, go, java, c, cpp, typescript, html, css, mermaid, svg), `ditto-ide-quickjs` (the JavaScript engine Mermaid runs in), `ditto-ide-images` (the image viewer, an editor module of dittoCODE's program, IDE-146), `ditto-ide-testing` (the off-screen scene tests share, published as
  `com.isycat:ditto-ide-test-fixtures` for other programs' tests of their editors), `ditto-ide-native` (Rust's parser and TOML's formatter, a crate built with Cargo: called through JNI on the JVM, linked into the native program), `ditto-ide-module` (the
  editor module), `ditto-ide-program` (the standalone dittoCODE's program, brand and start page in common code, and its
  native `main` on the host's native frame, linked as `ditto-ide`), `ditto-ide-program-library` (that program as the
  Windows library `ditto-ide.dll`, which the single-file launcher runs) and `ditto-ide-app` (the standalone dittoCODE on the
  JVM: its `main`, its General page and its packaging).
  `ditto-ide`, `ditto-ide-analysis`, `ditto-ide-kotlin`, `ditto-ide-kotl`, `ditto-ide-csv`, `ditto-ide-markdown`, `ditto-ide-slang`, `ditto-ide-makefile`, `ditto-ide-shell`, `ditto-ide-go`, `ditto-ide-python`, `ditto-ide-java`, `ditto-ide-c`, `ditto-ide-cpp`, `ditto-ide-typescript`, `ditto-ide-html`, `ditto-ide-css`, `ditto-ide-mermaid`, `ditto-ide-svg`, `ditto-ide-quickjs`, `ditto-ide-native` and `ditto-ide-module` publish to https://repo.isycat.com as `com.isycat:<module>`.
  The standalone app is never published: there is one IDE program, dittoCODE's `ditto-ide`, built from this repository.
- No product's code lives here, and no product builds dittoCODE. Another program's languages plug in from outside,
  through the module API (`KotlinDialect`), never as code in this repository. `./gradlew productFree` (part of `check`)
  fails on any file here that names another product.

## Work

- All work lives on `dev`. Commit small, push each commit as soon as it builds and its tests pass. No long-lived
  branches; unpushed work is pretend work. Push fast-forward only. `main` takes `dev` as one squash commit
  per batch, and `dev` is then reset to it: the only force-push there is, of `dev` alone.
- The gate for a change: the changed modules' tests (`./gradlew :ditto-ide:jvmTest`, with `:ditto-ide-analysis:jvmGradleTest` and
  `:ditto-ide:jvmRustTest` for those that start Gradle, rust-analyzer or Cargo, `:ditto-ide-module:test`, ...) before
  pushing, then Build (`.github/workflows/build.yml`) on the pushed commit: every test, and the packaged program started,
  on Linux, Windows and macOS. Look at your commit's run, and fix or revert at once what it breaks. The repository is
  public, so GitHub's standard runners are free: use those only, never larger ones. Its jobs are
  `./gradlew <tasks> -Pditto.system=<system> -Pditto.part=<jvm|native>`, to run one of them yourself. The Windows job keeps
  its `ditto-ide.exe`, with its commit and SHA-256, as the run's artifact `ditto-ide-windows`.
- Before every push that touches Kotlin, run `./gradlew :ditto-ide:compileCommonMainKotlinMetadata` (and
  `:ditto-ide-module:compileCommonMainKotlinMetadata` where that module changed), online, not `--offline`. The JVM and
  linuxX64 compiles pass on JVM- or native-only API in `commonMain` (`MatchGroup.range`, `java.*`, a target's own
  declarations); only the common metadata compile, which CI runs, fails on it.
- A run over 10 minutes is a problem to fix; stop any run before 45.
- Never `git add -A`: add files by path. No secrets in the repository: the publish workflow reads
  `ISYCAT_REPO_MASTER_TOKEN` from the repository's secrets.
- The editor module host comes from repo.isycat.com at the version in `gradle/libs.versions.toml`
  (`editor-module-host`). The host has its own owners: dittoCODE only uses it. A change it needs is a request to them,
  and the catalog is raised here once their release is served. Never copy host code into this repository.
- Work has three states only: in progress, pushed, built. Built means in the installed exe: until it is in a binary a
  person can try, it is not delivered. The
  thread drives its commit there: it confirms the commit was built and installed on the local machine (commit, time) and checks it
  there. A backlog item is marked done only with the installed commit.

## Publishing

- Only CI publishes (`.github/workflows/publish.yml`), never a person's computer or a cloud container. It builds
  `ditto-ide-native`'s JVM library on each system and merges them into one jar; its native targets build on the Mac with
  the rest.
- Every push to `dev` publishes the snapshot of `version=` in `gradle.properties`, over the last one.
- A release is the tag `release-<x.y.z>` on a commit of `main`; on any other commit it is refused. It publishes the
  modules as that version, whatever the file says, and CI then moves the file past it. The same tag starts
  `release.yml`: the signed programs for Windows, macOS and Linux on a GitHub release, public only with all three, which
  installed programs update themselves from, and the page for browsers, which no push to `dev` changes. Then the release
  before it updates itself to it, off GitHub, on all three systems (`update.yml`, which can be run by hand too). A version
  typed into `publish.yml` publishes the modules alone.
- The secret `RELEASE_KEY` signs the programs and is given to that one step only. The updater has its public half and the next
  key's built in, so a key is changed by a new version of the host. Never delete an old release: a copy that missed a
  change of keys comes to the newest version through it.
- A publish is all or nothing (the Gradle plugin `com.isycat.enhanced-maven-publish`). A published release is never
  replaced or deleted.
- Host programs embedding the IDE module raise their catalog to the new version once it is served
  (`https://repo.isycat.com/com/isycat/ditto-ide-module/maven-metadata.xml`).

## The bar

- Flawless, professional, performant software, better than the industry's tools in looks, speed and UX. Compare with
  VS Code and IntelliJ, measure, and write down what "good" means before starting.
- No hacks, ever: ask "could this be considered a hack?" of every change. A revert is a stopgap, never the fix.
- No regressions: existing looks stay pixel-identical unless a change is asked for. A regression that landed is
  reverted first, then fixed properly.
- Report a cause only after testing it. Never say "works" without having looked at the result as the person will.
- Tests: no realtime waits used as a crutch; fix speed, never split around limits. No test puts another program's
  window on the screen: what a program starts for the person goes through `toolkit.shell.Outside`.

## Platforms and files

- Windows, Linux and macOS alike from the first commit of every feature; one system's own APIs only behind a seam with
  an implementation for each of the three. `./gradlew platformCode` (part of `check`) fails on new single-system code
  and checks [platform-code.txt](platform-code.txt), whose gaps and untested systems only shrink.
- Per-user data only in the visible `~/.dittocode` (`Product.home`), no large files there, nothing in AppData, no
  cleanup schemes. A project's cache is `.<product id>/cache` in the project.
- Build tools are never configured in the IDE: a build runs as a terminal in its directory would run it (its wrapper,
  its Java). Every file of a project resolves, with zero false errors.

## Words

- The product is dittoCODE, its program `ditto-ide`, its packages `ditto.ide`. Say "directory" (in code "dir"), never
  the other word for it. Code comments and messages are short, plain and technical.

## Backlog

- The backlog is on dittoSPACE, project `dittocode`: every task is an item there, and nowhere else.
  Work only on a task you were given; keep its item current as it happens (state, `thread`, a log comment
  for each step, `delivery` pushed/built/installed with the commit). New feedback becomes an item.
