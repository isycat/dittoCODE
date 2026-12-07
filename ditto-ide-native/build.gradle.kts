plugins {
    `java-library`
    id("moonshine.native")
}

/*
 * moonshine's native IDE library: Rust read as rust-analyzer reads it, with its own parser and folding (the crate in
 * src/native), built for the host platform with the Rust its rust-toolchain.toml pins into a jar of its own, which
 * ditto-ide loads from the class path.
 */

val nativeLibrary by tasks.registering(moonshine.gradle.CargoLibrary::class) {
    description = "Builds moonshine's native IDE library (Rust, rust-analyzer's parser and folding) for this platform."
    crate.set(layout.projectDirectory.dir("src/native"))
    // The crate, not what Cargo builds of it where it is run there by hand (target/).
    sources.from(fileTree("src/native") { exclude("target/**") })
    crateLibrary.set("ditto_ide")
    library.set("ditto-ide")
    resourcePath.set("ditto/ide/native")
    output.set(layout.buildDirectory.dir("native"))
    targetDirectory.set(layout.buildDirectory.dir("cargo"))
}

java.toolchain.languageVersion.set(JavaLanguageVersion.of(21))

sourceSets.main { resources.srcDir(nativeLibrary) }

/**
 * The library for every system the editor and the IDE are made for from this machine (moonshine.tools.Players.packaged),
 * at its resource paths: this machine's, and where the build makes every desktop's (`moonshine.native.targets=all`, as
 * the cloud's Windows installs do) Windows' from any other system, which needs MinGW-w64's linker there.
 */
val playerNatives by configurations.creating {
    isCanBeConsumed = true
    isCanBeResolved = false
}
artifacts.add(playerNatives.name, nativeLibrary.flatMap { it.output })
if (moonshine.gradle.NativeTargets.allDesktops(project) && !moonshine.gradle.ZigToolchain.platform().startsWith("windows")) {
    val windowsLibrary by tasks.registering(moonshine.gradle.CargoLibrary::class) {
        description = "Builds moonshine's native IDE library for Windows from this machine (Rust's MinGW target)."
        crate.set(layout.projectDirectory.dir("src/native"))
        sources.from(fileTree("src/native") { exclude("target/**") })
        crateLibrary.set("ditto_ide")
        library.set("ditto-ide")
        resourcePath.set("ditto/ide/native")
        platform.set("windows-x86_64")
        output.set(layout.buildDirectory.dir("native-windows"))
        targetDirectory.set(layout.buildDirectory.dir("cargo"))
    }
    artifacts.add(playerNatives.name, windowsLibrary.flatMap { it.output })
}
