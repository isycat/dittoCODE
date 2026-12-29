//! The IDE's native library: Rust read as rust-analyzer reads it, for the code editors: called through JNI on the JVM
//! ([jni]), through C on Kotlin/Native and in a page ([c]).
//!
//! Folding is rust-analyzer's own (`folding_ranges`, over its own parser), given as the lines a client that folds whole
//! lines folds, as rust-analyzer's language server gives them to VS Code (`to_proto::folding_range` with
//! `line_folding_only`, and no collapsed text, which VS Code does not ask for).
//!
//! TOML is formatted by Taplo's formatter, as VS Code's Even Better TOML formats it ([toml_format]). SVG is drawn by
//! resvg ([svg]).

// rust-analyzer's as it is: the kinds of fold it names (comment, imports, region) serve VS Code's commands that fold
// one kind at once, which the IDE does not have.
#[allow(dead_code)]
mod folding_ranges;
#[cfg(not(feature = "jvm"))]
mod c;
#[cfg(feature = "jvm")]
mod jni;
mod nesting;
mod node_ext;
#[cfg(feature = "jvm")]
mod script;
#[cfg(feature = "svg")]
pub mod svg;
pub mod toml_format;

use std::path::Path;
use syntax::{Edition, SourceFile, TextRange, TextSize};

/// The first and last line (counted from 0) of each fold rust-analyzer finds in [text], in the order it finds them;
/// none where it nests deeper than is parsed ([nesting]), as the YAML editor's folding has none of such a text.
pub fn line_folds(text: &str) -> Vec<(u32, u32)> {
    if nesting::rust(text) > nesting::MAX_RUST {
        return Vec::new();
    }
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

/// The parse's stack (not in a page, which has one thread and the browser's own stack): 4 KB for each level that is parsed ([nesting]; the deepest measured take 1 KB). Only what is used takes memory.
#[cfg(not(target_family = "wasm"))]
const PARSE_STACK: usize = 4 * 1024 * nesting::MAX_RUST;

/// [work] on a thread of its own with a large stack, as rust-analyzer parses: deeply nested code recurses deep, and a
/// stack overflow would end the program, where a panic only fails this work (none).
#[cfg(not(target_family = "wasm"))]
fn parsed<T: Send + 'static>(work: impl FnOnce() -> T + Send + 'static) -> Option<T> {
    std::thread::Builder::new().stack_size(PARSE_STACK).spawn(work).ok()?.join().ok()
}

/// [work] where it is asked, as a page has one thread: a panic or a stack too deep ends the module, which the page then
/// starts anew (ParserLibrary.wasmJs.kt).
#[cfg(target_family = "wasm")]
fn parsed<T>(work: impl FnOnce() -> T) -> Option<T> {
    Some(work())
}

/// [line_folds] of the UTF-8 [text], as first and last lines one after another; none where it is not UTF-8 or the
/// folding failed.
fn folds_answer(text: Vec<u8>) -> Option<Vec<i32>> {
    let text = String::from_utf8(text).ok()?;
    parsed(move || line_folds(&text).into_iter().flat_map(|(start, end)| [start as i32, end as i32]).collect())
}

/// The UTF-8 text formatted by [toml_format::format], with the file's path, the indent, and the configuration's text and
/// directory where there is one; the answer is `0` and the text formatted, or `1` and why it could not be; none where a
/// text is not UTF-8 or the formatter failed.
fn format_answer(text: Vec<u8>, path: Option<Vec<u8>>, indent: Vec<u8>, config: Option<(Vec<u8>, Vec<u8>)>) -> Option<Vec<u8>> {
    let text = String::from_utf8(text).ok()?;
    let indent = String::from_utf8(indent).ok()?;
    let path = path.map(String::from_utf8).transpose().ok()?;
    let config = match config {
        Some((config, dir)) => Some((String::from_utf8(config).ok()?, String::from_utf8(dir).ok()?)),
        None => None,
    };
    let result = parsed(move || {
        toml_format::format(&text, path.as_deref().map(Path::new), &indent, config.as_ref().map(|(c, d)| (c.as_str(), Path::new(d.as_str()))))
    })?;
    Some(match result {
        Ok(formatted) => tagged(b'0', &formatted),
        Err(why) => tagged(b'1', &why),
    })
}

/// The schema a Taplo configuration (its text and directory) gives the file at [path], all UTF-8 (`toml_format::config_schema`):
/// `n` none, `o` schemas off, `u` and a URL, `p` and a path, `e` and why the configuration could not be read; none where a text is not UTF-8.
fn schema_answer(path: Vec<u8>, config: Vec<u8>, config_dir: Vec<u8>) -> Option<Vec<u8>> {
    let path = String::from_utf8(path).ok()?;
    let config = String::from_utf8(config).ok()?;
    let dir = String::from_utf8(config_dir).ok()?;
    Some(match parsed(move || toml_format::config_schema(Path::new(&path), &config, Path::new(&dir)))? {
        Ok(toml_format::ConfigSchema::None) => b"n".to_vec(),
        Ok(toml_format::ConfigSchema::Off) => b"o".to_vec(),
        Ok(toml_format::ConfigSchema::Url(url)) => tagged(b'u', &url),
        Ok(toml_format::ConfigSchema::Path(path)) => tagged(b'p', &path),
        Err(why) => tagged(b'e', &why),
    })
}

/// [svg::draw] of the SVG, the files it names read beside it in [directory] (UTF-8): `0`, the picture's size and its
/// pixels, or `1` and why it could not be drawn; none where the directory is not UTF-8 or the drawing failed.
#[cfg(feature = "svg")]
fn svg_answer(data: Vec<u8>, directory: Option<Vec<u8>>, width: f32, height: f32, density: f32) -> Option<Vec<u8>> {
    let directory = directory.map(String::from_utf8).transpose().ok()?;
    let drawn = parsed(move || svg::draw(&data, directory.as_deref().map(Path::new), width, height, density))?;
    Some(match drawn {
        Ok(picture) => picture.answer(),
        Err(why) => tagged(b'1', &why),
    })
}

fn tagged(tag: u8, text: &str) -> Vec<u8> {
    [&[tag], text.as_bytes()].concat()
}
