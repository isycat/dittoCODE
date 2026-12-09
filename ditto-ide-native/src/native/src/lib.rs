//! The IDE's native library: Rust read as rust-analyzer reads it, for the JVM's code editors.
//!
//! Folding is rust-analyzer's own (`folding_ranges`, over its own parser), given as the lines a client that folds whole
//! lines folds, as rust-analyzer's language server gives them to VS Code (`to_proto::folding_range` with
//! `line_folding_only`, and no collapsed text, which VS Code does not ask for).
//!
//! The structure view's outline is rust-analyzer's own (`file_structure`), as its language server gives VS Code's
//! Outline its document symbols, locals left out.
//!
//! TOML is formatted by Taplo's formatter, as VS Code's Even Better TOML formats it ([toml_format]).

// rust-analyzer's as it is: the kinds of fold it names (comment, imports, region) serve VS Code's commands that fold
// one kind at once, which the IDE does not have.
#[allow(dead_code)]
mod folding_ranges;
mod file_structure;
mod node_ext;
pub mod toml_format;

use jni_sys::{JNIEnv, jbyte, jbyteArray, jclass, jint, jintArray, jsize};
use std::path::Path;
use syntax::{Edition, SourceFile, TextRange, TextSize};

/// The first and last line (counted from 0) of each fold rust-analyzer finds in [text], in the order it finds them.
pub fn line_folds(text: &str) -> Vec<(u32, u32)> {
    let file = SourceFile::parse(text, Edition::CURRENT).tree();
    let newlines: Vec<TextSize> = text.match_indices('\n').map(|(i, _)| TextSize::from(i as u32)).collect();
    let line = |offset: TextSize| newlines.partition_point(|&n| n < offset) as u32;
    folding_ranges::folding_ranges(&file, false)
        .into_iter()
        .map(|fold| {
            let range = fold.range;
            // A line folded whole hides what follows the fold on its last line, so a fold with more on that line ends
            // a line before it.
            let more = text[TextRange::new(range.end(), TextSize::of(text))]
                .chars()
                .take_while(|it| *it != '\n')
                .any(|it| !it.is_whitespace());
            let end = line(range.end());
            (line(range.start()), if more { end.saturating_sub(1) } else { end })
        })
        .collect()
}

/// The parse's stack: rust-analyzer's own threads' size.
const PARSE_STACK: usize = 8 * 1024 * 1024;

/// `RustSyntax.lineFolds`: [line_folds] of the UTF-8 text given, as first and last lines one after another; null where
/// the text is not UTF-8 or the folding failed.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_code_rust_RustSyntax_lineFolds(env: *mut JNIEnv, _class: jclass, utf8: jbyteArray) -> jintArray {
    unsafe {
        let jni = &**env;
        let length = (jni.v1_1.GetArrayLength)(env, utf8);
        let mut bytes = vec![0u8; length as usize];
        (jni.v1_1.GetByteArrayRegion)(env, utf8, 0, length, bytes.as_mut_ptr() as *mut jbyte);
        let Ok(text) = String::from_utf8(bytes) else { return std::ptr::null_mut() };
        // On a thread of its own with a large stack, as rust-analyzer parses: deeply nested code recurses deep, and a
        // stack overflow would end the JVM, where a panic only fails this folding.
        let folding = std::thread::Builder::new().stack_size(PARSE_STACK).spawn(move || line_folds(&text));
        let Ok(Ok(folds)) = folding.map(|thread| thread.join()) else { return std::ptr::null_mut() };
        let lines: Vec<jint> = folds.into_iter().flat_map(|(start, end)| [start as jint, end as jint]).collect();
        let out = (jni.v1_1.NewIntArray)(env, lines.len() as jsize);
        if !out.is_null() {
            (jni.v1_1.SetIntArrayRegion)(env, out, 0, lines.len() as jsize, lines.as_ptr());
        }
        out
    }
}

/// The outline rust-analyzer's language server gives VS Code for [text] (`file_structure`, locals left out), each node
/// as little-endian 32-bit numbers: its parent's index (-1 for none), its kind (SymbolKind's order, then 15 for an
/// extern block and 16 for a region), its name's range and its own (UTF-8 offsets), 1 where deprecated; then its label
/// and its detail, each as its length in bytes (-1 for no detail) and its UTF-8 bytes. The count of nodes comes first.
pub fn structure(text: &str) -> Vec<u8> {
    use file_structure::{FileStructureConfig, StructureNodeKind};
    let file = SourceFile::parse(text, Edition::CURRENT).tree();
    let nodes = file_structure::file_structure(&file, &FileStructureConfig { exclude_locals: true });
    let mut out = Vec::new();
    let int = |out: &mut Vec<u8>, value: i32| out.extend_from_slice(&value.to_le_bytes());
    int(&mut out, nodes.len() as i32);
    for node in nodes {
        int(&mut out, node.parent.map_or(-1, |it| it as i32));
        int(&mut out, match node.kind {
            StructureNodeKind::SymbolKind(kind) => kind as i32,
            StructureNodeKind::ExternBlock => 15,
            StructureNodeKind::Region => 16,
        });
        for offset in [node.navigation_range.start(), node.navigation_range.end(), node.node_range.start(), node.node_range.end()] {
            int(&mut out, u32::from(offset) as i32);
        }
        int(&mut out, node.deprecated as i32);
        int(&mut out, node.label.len() as i32);
        out.extend_from_slice(node.label.as_bytes());
        match node.detail {
            Some(detail) => {
                int(&mut out, detail.len() as i32);
                out.extend_from_slice(detail.as_bytes());
            }
            None => int(&mut out, -1),
        }
    }
    out
}

/// `RustSyntax.structure`: [structure] of the UTF-8 text given; null where the text is not UTF-8 or reading it failed.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_code_rust_RustSyntax_structure(env: *mut JNIEnv, _class: jclass, utf8: jbyteArray) -> jbyteArray {
    unsafe {
        let Some(Ok(text)) = bytes(env, utf8).map(String::from_utf8) else { return std::ptr::null_mut() };
        // On a thread of its own with a large stack, as the folding is read.
        let reading = std::thread::Builder::new().stack_size(PARSE_STACK).spawn(move || structure(&text));
        let Ok(Ok(found)) = reading.map(|thread| thread.join()) else { return std::ptr::null_mut() };
        let jni = &**env;
        let out = (jni.v1_1.NewByteArray)(env, found.len() as jsize);
        if !out.is_null() {
            (jni.v1_1.SetByteArrayRegion)(env, out, 0, found.len() as jsize, found.as_ptr() as *const jbyte);
        }
        out
    }
}

/// The bytes of [array]; none for a null one.
unsafe fn bytes(env: *mut JNIEnv, array: jbyteArray) -> Option<Vec<u8>> {
    unsafe {
        if array.is_null() {
            return None;
        }
        let jni = &**env;
        let length = (jni.v1_1.GetArrayLength)(env, array);
        let mut bytes = vec![0u8; length as usize];
        (jni.v1_1.GetByteArrayRegion)(env, array, 0, length, bytes.as_mut_ptr() as *mut jbyte);
        Some(bytes)
    }
}

/// `TomlFormat.taplo`: the UTF-8 text formatted by [toml_format::format], with the file's path, the indent, and the
/// configuration's text and directory where there is one (null where not); the answer is `0` and the text formatted, or
/// `1` and why it could not be; null where a text is not UTF-8 or the formatter failed.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_toml_TomlFormat_taplo(
    env: *mut JNIEnv, _class: jclass, text: jbyteArray, path: jbyteArray, indent: jbyteArray, config: jbyteArray, config_dir: jbyteArray,
) -> jbyteArray {
    unsafe {
        let string = |array: jbyteArray| bytes(env, array).map(String::from_utf8);
        let (Some(Ok(text)), Some(Ok(indent))) = (string(text), string(indent)) else { return std::ptr::null_mut() };
        let path = match string(path) { Some(Ok(p)) => Some(p), None => None, Some(Err(_)) => return std::ptr::null_mut() };
        let config = match (string(config), string(config_dir)) {
            (Some(Ok(c)), Some(Ok(d))) => Some((c, d)),
            (None, _) => None,
            _ => return std::ptr::null_mut(),
        };
        let formatting = std::thread::Builder::new().stack_size(PARSE_STACK).spawn(move || {
            toml_format::format(&text, path.as_deref().map(Path::new), &indent, config.as_ref().map(|(c, d)| (c.as_str(), Path::new(d.as_str()))))
        });
        let Ok(Ok(result)) = formatting.map(|thread| thread.join()) else { return std::ptr::null_mut() };
        let answer = match result {
            Ok(formatted) => [b"0".as_slice(), formatted.as_bytes()].concat(),
            Err(why) => [b"1".as_slice(), why.as_bytes()].concat(),
        };
        let jni = &**env;
        let out = (jni.v1_1.NewByteArray)(env, answer.len() as jsize);
        if !out.is_null() {
            (jni.v1_1.SetByteArrayRegion)(env, out, 0, answer.len() as jsize, answer.as_ptr() as *const jbyte);
        }
        out
    }
}

/// The schema a Taplo configuration (its text and directory) gives the file at [path], all UTF-8 (`toml_format::config_schema`):
/// `n` none, `o` schemas off, `u` and a URL, `p` and a path, `e` and why the configuration could not be read; null where a text is not UTF-8.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_toml_TomlFormat_schema(env: *mut JNIEnv, _class: jclass, path: jbyteArray, config: jbyteArray, config_dir: jbyteArray) -> jbyteArray {
    unsafe {
        let string = |array: jbyteArray| bytes(env, array).map(String::from_utf8);
        let (Some(Ok(path)), Some(Ok(config)), Some(Ok(dir))) = (string(path), string(config), string(config_dir)) else { return std::ptr::null_mut() };
        let reading = std::thread::Builder::new().stack_size(PARSE_STACK).spawn(move || toml_format::config_schema(Path::new(&path), &config, Path::new(&dir)));
        let Ok(Ok(result)) = reading.map(|thread| thread.join()) else { return std::ptr::null_mut() };
        let answer = match result {
            Ok(toml_format::ConfigSchema::None) => b"n".to_vec(),
            Ok(toml_format::ConfigSchema::Off) => b"o".to_vec(),
            Ok(toml_format::ConfigSchema::Url(u)) => [b"u".as_slice(), u.as_bytes()].concat(),
            Ok(toml_format::ConfigSchema::Path(p)) => [b"p".as_slice(), p.as_bytes()].concat(),
            Err(why) => [b"e".as_slice(), why.as_bytes()].concat(),
        };
        let jni = &**env;
        let out = (jni.v1_1.NewByteArray)(env, answer.len() as jsize);
        if !out.is_null() {
            (jni.v1_1.SetByteArrayRegion)(env, out, 0, answer.len() as jsize, answer.as_ptr() as *const jbyte);
        }
        out
    }
}
