//! The library's calls through C, for Kotlin/Native and a page (ditto_ide.h says what each takes and gives).

use std::slice;

/// [crate::folds_answer].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ditto_ide_line_folds(text: *const u8, size: usize, count: *mut usize) -> *mut i32 {
    unsafe { given(crate::folds_answer(taken(text, size).unwrap_or_default()), count) }
}

/// [crate::format_answer].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ditto_ide_format_toml(
    text: *const u8, text_size: usize, path: *const u8, path_size: usize, indent: *const u8, indent_size: usize,
    config: *const u8, config_size: usize, config_dir: *const u8, config_dir_size: usize, size: *mut usize,
) -> *mut u8 {
    unsafe {
        let config = taken(config, config_size).zip(taken(config_dir, config_dir_size));
        given(crate::format_answer(taken(text, text_size).unwrap_or_default(), taken(path, path_size), taken(indent, indent_size).unwrap_or_default(), config), size)
    }
}

/// [crate::schema_answer].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ditto_ide_toml_schema(
    path: *const u8, path_size: usize, config: *const u8, config_size: usize, config_dir: *const u8, config_dir_size: usize, size: *mut usize,
) -> *mut u8 {
    unsafe {
        let text = |data, size| taken(data, size).unwrap_or_default();
        given(crate::schema_answer(text(path, path_size), text(config, config_size), text(config_dir, config_dir_size)), size)
    }
}

/// [crate::svg_answer].
#[cfg(feature = "svg")]
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ditto_ide_draw_svg(
    data: *const u8, data_size: usize, directory: *const u8, directory_size: usize, width: f32, height: f32, density: f32, size: *mut usize,
) -> *mut u8 {
    unsafe { given(crate::svg_answer(taken(data, data_size).unwrap_or_default(), taken(directory, directory_size), width, height, density), size) }
}

/// Room for [size] bytes, which a page writes what it asks with into; given back with [ditto_ide_free_text].
#[cfg(target_family = "wasm")]
#[unsafe(no_mangle)]
pub extern "C" fn ditto_ide_room(size: usize) -> *mut u8 {
    Box::into_raw(vec![0u8; size].into_boxed_slice()) as *mut u8
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn ditto_ide_free_lines(lines: *mut i32, count: usize) {
    unsafe { freed(lines, count) }
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn ditto_ide_free_text(text: *mut u8, size: usize) {
    unsafe { freed(text, size) }
}

/// The [size] bytes at [data]; none where it is null.
unsafe fn taken(data: *const u8, size: usize) -> Option<Vec<u8>> {
    if data.is_null() { None } else { Some(unsafe { slice::from_raw_parts(data, size) }.to_vec()) }
}

/// [values] handed to the caller, how many in [count], until [freed]; null for none.
unsafe fn given<T>(values: Option<Vec<T>>, count: *mut usize) -> *mut T {
    let Some(values) = values else { return std::ptr::null_mut() };
    unsafe { *count = values.len() };
    Box::into_raw(values.into_boxed_slice()) as *mut T
}

/// Takes back what [given] handed out.
unsafe fn freed<T>(values: *mut T, count: usize) {
    if !values.is_null() {
        drop(unsafe { Box::from_raw(std::ptr::slice_from_raw_parts_mut(values, count)) });
    }
}
