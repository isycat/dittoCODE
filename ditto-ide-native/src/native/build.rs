//! Compiles QuickJS (ditto-ide-quickjs's sources, as the native targets compile them) into the JVM's library, for script.rs.

#[cfg(not(feature = "jvm"))]
fn main() {}

#[cfg(feature = "jvm")]
fn main() {
    let sources = "../../../ditto-ide-quickjs/src/nativeInterop/quickjs";
    println!("cargo::rerun-if-changed={sources}");
    let mut build = cc::Build::new();
    for file in ["quickjs", "libregexp", "libunicode", "dtoa", "ditto_script"] {
        build.file(format!("{sources}/{file}.c"));
    }
    build.include(sources).define("_GNU_SOURCE", None).define("WIN32_LEAN_AND_MEAN", None).warnings(false);
    // Its atomics are C11's, which Microsoft's compiler still calls an experiment.
    if build.get_compiler().is_like_msvc() {
        build.flag("/std:c11").flag("/experimental:c11atomics");
    }
    build.compile("quickjs");
}
