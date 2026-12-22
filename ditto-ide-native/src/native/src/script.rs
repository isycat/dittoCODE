//! `ScriptEngine` on the JVM: QuickJS through dittoCODE's few calls over it (ditto_script.h, ditto-ide-quickjs), compiled into
//! this library by build.rs.

use crate::jni::bytes;
use jni_sys::{JNIEnv, jbyte, jbyteArray, jclass, jint, jintArray, jlong, jsize};
use std::ffi::{CString, c_char, c_int};

#[repr(C)]
struct Script {
    _private: [u8; 0],
}

unsafe extern "C" {
    fn ditto_script_open(pack: *const c_char, size: usize, memory: usize, stack: usize) -> *mut Script;
    fn ditto_script_call(
        script: *mut Script,
        module: *const c_char,
        function: *const c_char,
        argument: *const c_char,
        argument_size: usize,
        milliseconds: c_int,
        out: *mut *const c_char,
        out_size: *mut usize,
    ) -> c_int;
    fn ditto_script_close(script: *mut Script);
}

/// `QuickJs.open`: an engine over the pack given; 0 where there is no memory for it.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_script_QuickJs_open(env: *mut JNIEnv, _class: jclass, pack: jbyteArray, memory: jlong, stack: jlong) -> jlong {
    unsafe {
        let Some(pack) = bytes(env, pack) else { return 0 };
        ditto_script_open(pack.as_ptr() as *const c_char, pack.len(), memory as usize, stack as usize) as jlong
    }
}

/// `QuickJs.call`: the text the call gave, and how it ended in `state`; null where a name holds a zero.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_script_QuickJs_call(
    env: *mut JNIEnv,
    _class: jclass,
    engine: jlong,
    module: jbyteArray,
    function: jbyteArray,
    argument: jbyteArray,
    milliseconds: jint,
    state: jintArray,
) -> jbyteArray {
    unsafe {
        let name = |array| bytes(env, array).and_then(|bytes| CString::new(bytes).ok());
        let (Some(module), Some(function), Some(argument)) = (name(module), name(function), bytes(env, argument)) else {
            return std::ptr::null_mut();
        };
        let mut out: *const c_char = std::ptr::null();
        let mut size = 0usize;
        let ended = ditto_script_call(
            engine as *mut Script,
            module.as_ptr(),
            function.as_ptr(),
            argument.as_ptr() as *const c_char,
            argument.len(),
            milliseconds,
            &mut out,
            &mut size,
        );
        let jni = &**env;
        (jni.v1_1.SetIntArrayRegion)(env, state, 0, 1, &(ended as jint));
        let text = (jni.v1_1.NewByteArray)(env, size as jsize);
        if !text.is_null() {
            (jni.v1_1.SetByteArrayRegion)(env, text, 0, size as jsize, out as *const jbyte);
        }
        text
    }
}

/// `QuickJs.close`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_ditto_ide_script_QuickJs_close(_env: *mut JNIEnv, _class: jclass, engine: jlong) {
    unsafe { ditto_script_close(engine as *mut Script) }
}
