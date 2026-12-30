<p align="center"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/title-dark.svg"><img alt="dittoCODE, alpha" src="docs/readme/title-light.svg" width="838"></picture></p>

<h3 align="center">Opens in 144 ms. Runs the real Kotlin compiler, even in a browser tab.<br>Free, and yours to embed in your own app.</h3>

<p align="center">
  <a href="https://github.com/isycat/dittoCODE/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/button-download-dark.svg"><img alt="Download" src="docs/readme/button-download-light.svg"></picture></a>&nbsp;&nbsp;<a href="https://ditto.tools/"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/button-ditto-tools-dark.svg"><img alt="ditto.tools" src="docs/readme/button-ditto-tools-light.svg"></picture></a>
</p>

<p align="center"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/app-dark.webp"><img alt="Completing a Kotlin property in dittoCODE" src="docs/readme/app-light.webp" width="838"></picture></p>

**It's there when you click it.** 144 ms is the median from a cold start to the first editor frame, opening a Markdown
file on Windows.

**K2 runs inside the page.** Errors, completion and usages in the browser come from the Kotlin compiler itself, compiled
to WebAssembly, with no server behind it. The desktop app has the same analysis.

**You can ship it.** The whole IDE is also a library. Put it in a tab of your own program, or in
[a window you already have](#embedding-the-ide-in-a-program).

**It costs nothing.** There is no subscription and no paid edition.

[What each language does](docs/languages.md) · [Plugins](docs/plugins.md) · [AGPL-3.0](LICENSE)

## Modules

| Module             | Artifact                         | What it is                                                                  |
|--------------------|----------------------------------|-----------------------------------------------------------------------------|
| `ditto-ide`        | `com.isycat:ditto-ide`           | The code editors: text, colouring, Kotlin analysis, Markdown, Gradle model. |
| `ditto-ide-native` | `com.isycat:ditto-ide-native`    | The native IDE library (Rust's folding, TOML's formatter), JVM and native.  |
| `ditto-ide-module` | `com.isycat:ditto-ide-module`    | The IDE as an editor module: code tabs, the Files panel, Find in Files.     |
| `ditto-ide-app`    | (never published)                | dittoCODE, the one IDE program (`ditto-ide`): brand, start page, packaging. |

## Running it

```
./gradlew :ditto-ide-app:run --args="path/to/project"
```

`ditto-ide <directory or file>` opens the directory (a file opens its directory, with the file in front). With
nothing given, it opens on its start page. Its settings are in `~/.dittocode`.

## Embedding the IDE in a program

The IDE is published as an editor module, `com.isycat:ditto-ide-module`. A program shows it in one of two ways:

1. **On the editor-module host's window** (easy): the host gives your program its window, tabs, menu, Preferences,
   keyboard shortcuts and quick search. You write a `main` of a few lines.
2. **In a window of your own** (harder): you already have a Compose Desktop window, and the IDE takes a part of it.
   You make the host's session yourself and draw its screen where you want it.

Both need the same setup first.

### What you need

- JDK 21, and Kotlin 2.4.21 with its Compose compiler plugin (`org.jetbrains.kotlin.plugin.compose`).
- A desktop JVM program. Compose Multiplatform 1.12.2 comes in with the module.
- On Linux, the system's EGL, which the interface draws with: `sudo apt install libegl1 libegl-mesa0` on Debian and
  Ubuntu. Without it, the program stops with a message that names the missing `libEGL.so.1`.
- Matching versions. `ditto-ide-module` 0.10.0 was built on the editor-module host 0.26.0, so the examples below use
  0.26.0 for `editor-module-frame`. Each module's latest version is listed in its `maven-metadata.xml`, for example
  https://repo.isycat.com/com/isycat/ditto-ide-module/maven-metadata.xml. The host version a release was built on
  is the `editor-module-api-ui` version in that release's
  [POM](https://repo.isycat.com/com/isycat/ditto-ide-module/0.10.0/ditto-ide-module-0.10.0.pom).

### Repositories

The module pulls libraries from four repositories, and Gradle finds them only if `settings.gradle.kts` lists them all:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        // dittoCODE and the editor-module host, from here alone.
        exclusiveContent {
            forRepository { maven("https://repo.isycat.com") }
            filter { includeGroupAndSubgroups("com.isycat") }
        }
        // Compose's AndroidX libraries.
        google()
        // The Gradle Tooling API, which the IDE reads Gradle builds with, is published only here.
        exclusiveContent {
            forRepository { maven("https://repo.gradle.org/gradle/libs-releases") }
            filter { includeGroup("org.gradle") }
        }
        mavenCentral()
    }
}
```

Without `repo.gradle.org`, Gradle cannot resolve `org.gradle:gradle-tooling-api`.

### 1. On the editor-module host's window (easy)

```kotlin
// build.gradle.kts
plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.compose") version "2.4.21"
    application
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation("com.isycat:ditto-ide-module:0.10.0")     // the IDE, as an editor module
    implementation("com.isycat:editor-module-frame:0.26.0")  // the host's window: tabs, menu, Preferences, keys
    // Compose's native drawing library: one for each system you ship to.
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-linux-x64:0.150.2")
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-windows-x64:0.150.2")
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-macos-arm64:0.150.2")
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-macos-x64:0.150.2")
}

application { mainClass.set("MainKt") }
```

```kotlin
// src/main/kotlin/Main.kt
import com.isycat.editormodule.frame.runEditor
import com.isycat.editormodule.host.EditorProgram
import toolkit.ui.Label

fun main(args: Array<String>) {
    // Your product and company: the person's choices are kept under this name.
    toolkit.files.Product.start("myeditor", "mycompany")
    val program = EditorProgram(
        id = "myeditor",       // lowercase letters, digits and hyphens
        name = "My Editor",    // the window's title
        directories = true,    // works in a directory: the IDE's Files panel shows at the left
    ) {
        // What the window shows while no file is open.
        Label("Open a file or a directory")
    }
    runEditor(program, args)
}
```

To try it, run `./gradlew run --args="path/to/project"`.

`runEditor` finds every editor module on the class path through `java.util.ServiceLoader`. `ditto-ide-module` lists
`ditto.ide.module.IdeModule` in `META-INF/services/com.isycat.editormodule.extension.EditorExtension`, so the IDE is
installed without being named. If your packaging drops `META-INF/services` (a fat jar that does not merge service
files, for example), pass the modules yourself: `runEditor(program, args, modules = listOf(ditto.ide.module.IdeModule()))`.

The program accepts `[--off-screen] [--quit-after <seconds>] [--timed] [file or directory ...]`. It keeps the
person's keys, window and recent files, and recovers unsaved work after a crash. It ends the process when its last
window closes. The parameters in `EditorProgram` (menu entries, Preferences pages, colours, an icon) and in `runEditor`
add to that.

#### The caret's place, encoding, line ends and language in your own status line

By default they float in a pill at the bottom right of each document. A program with a status line can say them there
instead, each with its menu. `body` turns the pill off in the main window, and `statusBar` draws the line under it:

```kotlin
EditorProgram(
    id = "myeditor",
    name = "My Editor",
    body = { content -> CompositionLocalProvider(LocalStatusPill provides false) { content() } },
    statusBar = { documents ->
        Row(Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 7.dp), Arrangement.End, Alignment.CenterVertically) {
            // Your own facts at the left. Nothing shows here while no code is in front.
            (documents.front as? IdeTab)?.let { tab -> DocumentStatus(tab.document) { documents.keysToFront = true } }
        }
    },
) { Label("Open a file or a directory") }
```

`LocalStatusPill` and `DocumentStatus` are in `ditto.ide`, `IdeTab` in `ditto.ide.module`. The status line is the main
window's alone, so a tab dragged out to a window of its own keeps the pill there.

### 2. In a window of your own (harder)

Use this path when your program already owns its window and the IDE is one part of it. Use the same repositories and
dependencies as above. Instead of `runEditor`, make an `EditorSession` and draw its `EditorWindow` where you want the
IDE:

```kotlin
// src/main/kotlin/Main.kt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.frame.EditorWindow
import com.isycat.editormodule.frame.LayerWindows
import com.isycat.editormodule.frame.SystemDialogs
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.EditorSession
import com.isycat.editormodule.host.InputRouter
import com.isycat.editormodule.host.sessionHome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import toolkit.files.Product
import toolkit.files.filePath
import toolkit.ui.EditorTheme
import toolkit.ui.Label
import toolkit.ui.TextFocus
import java.nio.file.Path
import java.util.ServiceLoader

fun main(args: Array<String>) {
    Product.start("mytool", "mycompany")
    // Sets up drawing as the host does: OpenGL, and popups as windows of their own.
    toolkit.ui.InterfaceSetup.prepare()
    application {
        val scope = rememberCoroutineScope()
        val program = remember {
            EditorProgram(id = "mytool", name = "My Tool", directories = true) { Label("Open a file or a directory") }
        }
        val session = remember {
            EditorSession(
                program,
                modules = ServiceLoader.load(EditorExtension::class.java).toList(), // finds ditto.ide.module.IdeModule
                scope = scope,
                dialogs = SystemDialogs, // the system's Open and Save dialogs
                home = sessionHome(Product.home().resolve(program.id).filePath, program.id, CoroutineScope(Dispatchers.IO)),
                onQuit = ::exitApplication, // runs once Quit has nothing left unsaved
            ).also { it.open(args.map { arg -> Path.of(arg).toAbsolutePath().filePath }) }
        }
        val keys = remember { InputRouter(session.documents, TextFocus(), onSearch = {}) }
        // Closing the window asks about unsaved files first.
        Window(onCloseRequest = session.documents::quit, title = "My Tool") {
            EditorTheme {
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(220.dp)) { Label("Your program's own panel") }
                    Box(Modifier.weight(1f)) {
                        EditorWindow(
                            session.documents, program,
                            windows = LayerWindows, // Preferences and the save prompt open as layers in this window
                            keys = keys, composeKeys = true, // the IDE's shortcuts come through Compose
                            search = {}, searching = false, onSearched = {},
                        )
                    }
                }
            }
        }
    }
}
```

The session gives you the IDE's documents, its modules, the person's keys and preferences, and crash recovery. The
rest is your program's work:

- **Closing.** Send your window's close to `session.documents.quit()`, which asks about unsaved files, and leave
  through `onQuit`. If you leave another way, unsaved work is lost.
- **Keys.** `composeKeys = true` sends shortcuts through Compose, so they reach the IDE only while focus is inside
  the part `EditorWindow` draws.
- **Quick search.** `search = {}` turns it off. To have it, keep a `searching` state, set it from `search` and
  `InputRouter`'s `onSearch`, and clear it in `onSearched`.
- **What the host window has that this one does not.** Tabs dragged into windows of their own, panels moved out of
  the window, and remembering where the window was. `HostWindows` in `editor-module-frame` is the host's own version
  of this code (its sources are published beside the jar): copy from it what you need.
- **Theme.** `EditorTheme` gives the IDE its colours and type. Draw it inside the theme, as above.

## Building

JDK 21. Rust is installed by rustup on first use, at the version `ditto-ide-native/src/native/rust-toolchain.toml` pins.

```
./gradlew build                 # every module, the native library, the unit tests
./gradlew integrationTest       # the tests that open windows (on Linux, on a private Xvfb display, which the build starts)
./gradlew timingBudgets         # the timed tests, which mean something only alone on the machine
```

## Packaging

The program as it ships, for the system the build runs on, with its own Java (25, downloaded once into Gradle's home)
and its class cache:

```
./gradlew :ditto-ide-app:singleIde   # build/package/ditto-ide.exe on Windows, ditto-ide on Linux, ditto-ide.app on macOS
./gradlew :ditto-ide-app:smokeIde    # starts the packaged program, opens its sources and checks it drew and analysed them
```

`:ditto-ide-app:packageIde` alone makes the app directory, `ditto-ide-app/build/image/ditto-ide`.

## Publishing

The Publish workflow publishes every module to https://repo.isycat.com. Pushing a tag `release-<version>` on a
commit of `main` starts it, and so does running it by hand with a version, a commit and public or private. It builds the native library on Linux,
Windows and macOS (Apple silicon and Intel) and publishes one jar that carries all of them. It needs the repository
secret `ISYCAT_REPO_MASTER_TOKEN`.

The same tag starts the Release workflow, which puts the signed programs for Windows, macOS and Linux on a GitHub
release, where installed ones find their updates, and the page for browsers on its site.
