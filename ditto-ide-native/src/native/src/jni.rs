//! The library's calls on the JVM (`ditto.ide.library.Jni`).

use jni_sys::{JNIEnv, jbyte, jbyteArray, jclass, jfloat, jintArray, jsize};

/// `Jni.lineFolds`: [crate::folds_answer], null where there is none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_library_Jni_lineFolds(env: *mut JNIEnv, _class: jclass, utf8: jbyteArray) -> jintArray {
    unsafe {
        let Some(lines) = bytes(env, utf8).and_then(crate::folds_answer) else { return std::ptr::null_mut() };
        let jni = &**env;
        let out = (jni.v1_1.NewIntArray)(env, lines.len() as jsize);
        if !out.is_null() {
            (jni.v1_1.SetIntArrayRegion)(env, out, 0, lines.len() as jsize, lines.as_ptr());
        }
        out
    }
}

/// `Jni.formatToml`: [crate::format_answer], null where there is none; a null `config` is no configuration.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_library_Jni_formatToml(
    env: *mut JNIEnv, _class: jclass, text: jbyteArray, path: jbyteArray, indent: jbyteArray, config: jbyteArray, config_dir: jbyteArray,
) -> jbyteArray {
    unsafe {
        let (Some(text), Some(indent)) = (bytes(env, text), bytes(env, indent)) else { return std::ptr::null_mut() };
        array(env, crate::format_answer(text, bytes(env, path), indent, bytes(env, config).zip(bytes(env, config_dir))))
    }
}

/// `Jni.tomlSchema`: [crate::schema_answer], null where there is none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_library_Jni_tomlSchema(env: *mut JNIEnv, _class: jclass, path: jbyteArray, config: jbyteArray, config_dir: jbyteArray) -> jbyteArray {
    unsafe {
        let (Some(path), Some(config), Some(dir)) = (bytes(env, path), bytes(env, config), bytes(env, config_dir)) else { return std::ptr::null_mut() };
        array(env, crate::schema_answer(path, config, dir))
    }
}

/// `Jni.drawSvg`: [crate::svg_answer], null where there is none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_library_Jni_drawSvg(
    env: *mut JNIEnv, _class: jclass, data: jbyteArray, directory: jbyteArray, width: jfloat, height: jfloat, density: jfloat,
) -> jbyteArray {
    unsafe {
        let Some(data) = bytes(env, data) else { return std::ptr::null_mut() };
        array(env, crate::svg_answer(data, bytes(env, directory), width, height, density))
    }
}

/// The bytes of [array]; none for a null one.
pub(crate) unsafe fn bytes(env: *mut JNIEnv, array: jbyteArray) -> Option<Vec<u8>> {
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

/// [bytes] as a Java array; null for none.
unsafe fn array(env: *mut JNIEnv, bytes: Option<Vec<u8>>) -> jbyteArray {
    unsafe {
        let Some(bytes) = bytes else { return std::ptr::null_mut() };
        let jni = &**env;
        let out = (jni.v1_1.NewByteArray)(env, bytes.len() as jsize);
        if !out.is_null() {
            (jni.v1_1.SetByteArrayRegion)(env, out, 0, bytes.len() as jsize, bytes.as_ptr() as *const jbyte);
        }
        out
    }
}
