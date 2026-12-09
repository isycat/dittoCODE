# dittoCODE

dittoCODE is a code editor for Kotlin, Rust, JSON, YAML and Markdown, with Gradle builds read as a terminal in the
project's directory would read them. It runs as a program of its own (`ditto-ide`) and as a module that any program
on the [editor-module host](https://github.com/isycat/ditto-editor-module-host) can embed.

| Module             | Artifact                         | What it is                                                                  |
|--------------------|----------------------------------|-----------------------------------------------------------------------------|
| `ditto-ide`        | `com.isycat:ditto-ide`           | The code editors: text, colouring, Kotlin analysis, Markdown, Gradle model. |
| `ditto-ide-native` | `com.isycat:ditto-ide-native`    | The native IDE library (Rust's parser and folding) for every desktop.       |
| `ditto-ide-module` | `com.isycat:ditto-ide-module`    | The IDE as an editor module: code tabs, the Files panel, Find in Files.     |
| `ditto-ide-program` | `com.isycat:ditto-ide-program`  | The IDE as a program: `runIde(args, product)`, `IdeProduct`, dittoCODE's product and mark. |
| `ditto-ide-app`    | (never published)                | dittoCODE, the standalone program: its `main` and its packaging.            |

## Running it

```
./gradlew :ditto-ide-app:run --args="path/to/project"
```

`ditto-ide <directory or file>` opens the directory (a file opens its directory, with the file in front). With
nothing given, it opens on its start page. Its settings are in `~/.dittocode`.

## Embedding the IDE in a program

Take the module from https://repo.isycat.com beside the host:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { maven("https://repo.isycat.com") }
            filter { includeGroupAndSubgroups("com.isycat") }
        }
        google()
        mavenCentral()
    }
}
```

```kotlin
// build.gradle.kts
dependencies {
    implementation("com.isycat:ditto-ide-module:0.1.0")
}
```

`ditto.ide.module.IdeModule` is listed as an `EditorExtension` service, so a host that installs the extensions on its
class path (`HostExtensions`) finds it with nothing more to write.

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

The Publish workflow publishes every module to https://repo.isycat.com. Pushing a tag `release-<version>` starts it,
and so does running it by hand with a version, a commit and public or private. It builds the native library on Linux,
Windows and macOS (Apple silicon and Intel) and publishes one jar that carries all of them. It needs the repository
secret `ISYCAT_REPO_MASTER_TOKEN`.
