#include "ditto_script.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#ifdef _WIN32
#include <windows.h>
#endif

#include "quickjs.h"

struct ditto_script {
    JSRuntime *runtime;
    JSContext *context;
    char *pack;
    size_t pack_size;
    char *out;
    size_t out_size;
    /* When the call under way is stopped, in milliseconds of now(). */
    double deadline;
    int timed_out;
};

static double now(void) {
#ifdef _WIN32
    return (double)GetTickCount64();
#else
    struct timespec time;
    clock_gettime(CLOCK_MONOTONIC, &time);
    return (double)time.tv_sec * 1e3 + (double)time.tv_nsec / 1e6;
#endif
}

static int interrupted(JSContext *context, void *opaque) {
    ditto_script *script = opaque;
    (void)context;
    if (now() < script->deadline) return 0;
    script->timed_out = 1;
    return 1;
}

/* The source of module [name] in the pack; null where it has none. */
static const char *source_of(const ditto_script *script, const char *name, size_t *size) {
    const char *at = script->pack;
    const char *end = script->pack + script->pack_size;
    size_t length = strlen(name);
    while (at < end) {
        const char *line = memchr(at, '\n', (size_t)(end - at));
        const char *space = line ? memchr(at, ' ', (size_t)(line - at)) : NULL;
        if (!space) return NULL;
        size_t bytes = (size_t)strtoul(space + 1, NULL, 10);
        if (bytes > (size_t)(end - line - 1)) return NULL;
        if ((size_t)(space - at) == length && memcmp(at, name, length) == 0) {
            *size = bytes;
            return line + 1;
        }
        at = line + 1 + bytes;
    }
    return NULL;
}

static JSModuleDef *load(JSContext *context, const char *name, void *opaque) {
    size_t size;
    const char *source = source_of(opaque, name, &size);
    if (!source) {
        JS_ThrowReferenceError(context, "no module '%s'", name);
        return NULL;
    }
    /* QuickJS reads a source up to a zero after it. */
    char *text = malloc(size + 1);
    if (!text) {
        JS_ThrowOutOfMemory(context);
        return NULL;
    }
    memcpy(text, source, size);
    text[size] = 0;
    JSValue compiled = JS_Eval(context, text, size, name, JS_EVAL_TYPE_MODULE | JS_EVAL_FLAG_COMPILE_ONLY);
    free(text);
    if (JS_IsException(compiled)) return NULL;
    JSModuleDef *module = JS_VALUE_GET_PTR(compiled);
    JS_FreeValue(context, compiled);
    return module;
}

ditto_script *ditto_script_open(const char *pack, size_t size, size_t memory, size_t stack) {
    ditto_script *script = calloc(1, sizeof(ditto_script));
    if (!script) return NULL;
    script->pack = malloc(size + 1);
    script->runtime = JS_NewRuntime();
    script->context = script->runtime ? JS_NewContext(script->runtime) : NULL;
    if (!script->pack || !script->context) {
        ditto_script_close(script);
        return NULL;
    }
    memcpy(script->pack, pack, size);
    script->pack[size] = 0;
    script->pack_size = size;
    JS_SetMemoryLimit(script->runtime, memory);
    JS_SetMaxStackSize(script->runtime, stack);
    JS_SetInterruptHandler(script->runtime, interrupted, script);
    JS_SetModuleLoaderFunc(script->runtime, NULL, load, script);
    return script;
}

/* Keeps [value]'s text as the call's, and lets go of [value]. */
static void keep(ditto_script *script, JSValue value) {
    JSContext *context = script->context;
    size_t size = 0;
    const char *text = JS_ToCStringLen(context, &size, value);
    /* A text of the value itself can throw, or find no memory: the call then gives an empty one. */
    if (!text) JS_FreeValue(context, JS_GetException(context));
    script->out = text ? malloc(size + 1) : NULL;
    if (script->out) {
        memcpy(script->out, text, size);
        script->out[size] = 0;
        script->out_size = size;
    }
    if (text) JS_FreeCString(context, text);
    JS_FreeValue(context, value);
}

/* Runs what waits until [value] is settled; its value, or an exception. Lets go of [value]. */
static JSValue settled(ditto_script *script, JSValue value) {
    JSContext *context = script->context;
    if (JS_IsException(value) || !JS_IsPromise(value)) return value;
    while (JS_PromiseState(context, value) == JS_PROMISE_PENDING) {
        JSContext *job;
        int ran = JS_ExecutePendingJob(script->runtime, &job);
        if (ran > 0) continue;
        JS_FreeValue(context, value);
        if (ran < 0) return JS_EXCEPTION;
        return JS_ThrowInternalError(context, "the promise is never settled");
    }
    JSValue result = JS_PromiseResult(context, value);
    int rejected = JS_PromiseState(context, value) == JS_PROMISE_REJECTED;
    JS_FreeValue(context, value);
    return rejected ? JS_Throw(context, result) : result;
}

int ditto_script_call(ditto_script *script, const char *module, const char *function, const char *argument, size_t argument_size, int milliseconds, const char **out, size_t *out_size) {
    JSContext *context = script->context;
    free(script->out);
    script->out = NULL;
    script->out_size = 0;
    /* The stack's limit counts from here: the call before may have run on another thread. */
    JS_UpdateStackTop(script->runtime);
    script->deadline = now() + milliseconds;
    script->timed_out = 0;

    JSValue global = JS_GetGlobalObject(context);
    JSValue called = JS_GetPropertyStr(context, global, function);
    if (!JS_IsFunction(context, called)) {
        JS_FreeValue(context, called);
        called = JS_UNDEFINED;
        JSValue loaded = settled(script, JS_LoadModule(context, "", module, JS_UNDEFINED));
        if (JS_IsException(loaded)) called = JS_EXCEPTION;
        else called = JS_GetPropertyStr(context, global, function);
        JS_FreeValue(context, loaded);
    }
    JSValue result;
    if (JS_IsException(called)) {
        result = JS_EXCEPTION;
    } else {
        JSValue text = JS_NewStringLen(context, argument, argument_size);
        result = settled(script, JS_Call(context, called, global, 1, &text));
        JS_FreeValue(context, text);
    }
    JS_FreeValue(context, called);
    JS_FreeValue(context, global);

    int state = DITTO_SCRIPT_OK;
    if (JS_IsException(result)) {
        result = JS_GetException(context);
        state = script->timed_out ? DITTO_SCRIPT_TIMED_OUT : DITTO_SCRIPT_THREW;
    }
    /* The text is made whatever the time: only the script's own work is limited. */
    script->deadline = now() + 1000;
    keep(script, result);
    *out = script->out ? script->out : "";
    *out_size = script->out_size;
    return state;
}

void ditto_script_close(ditto_script *script) {
    if (!script) return;
    if (script->context) JS_FreeContext(script->context);
    if (script->runtime) JS_FreeRuntime(script->runtime);
    free(script->pack);
    free(script->out);
    free(script);
}
