plugins {
    `java-library`
    id("com.isycat.native")
}

/*
 * dittoCODE's native IDE library: Rust read as rust-analyzer reads it, with its own parser and folding, and TOML
 * formatted by Taplo (the crate in src/native), built for the host platform with the Rust its rust-toolchain.toml pins into a jar of its own, which
 * ditto-ide loads from the class path.
 */

val nativeLibrary by tasks.registering(ditto.gradle.CargoLibrary::class) {
    description = "Builds dittoCODE's native IDE library (Rust, rust-analyzer's parser and folding; Taplo's TOML formatter) for this platform."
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

/**
 * The libraries the jar carries: this machine's, or, where the build names a directory of them (`ditto.ide.natives`, as
 * the Publish workflow does with each system's built on that system), every one there, so the published jar loads on
 * Windows, Linux and macOS alike.
 */
val prebuilt = providers.gradleProperty("ditto.ide.natives").orNull
sourceSets.main { resources.srcDir(if (prebuilt != null) files(prebuilt) else files(nativeLibrary)) }
