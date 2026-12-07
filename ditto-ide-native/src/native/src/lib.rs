//! moonshine's native IDE library: Rust read as rust-analyzer reads it, for the JVM's code editors.
//!
//! Folding is rust-analyzer's own (`folding_ranges`, over its own parser), given as the lines a client that folds whole
//! lines folds, as rust-analyzer's language server gives them to VS Code (`to_proto::folding_range` with
//! `line_folding_only`, and no collapsed text, which VS Code does not ask for).

// rust-analyzer's as it is: the kinds of fold it names (comment, imports, region) serve VS Code's commands that fold
// one kind at once, which moonshine does not have.
#[allow(dead_code)]
mod folding_ranges;
mod node_ext;

use jni_sys::{JNIEnv, jbyte, jbyteArray, jclass, jint, jintArray, jsize};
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
