/*
 * QuickJS as dittoCODE runs it: a pack of JavaScript modules, and one of their functions called with a text for a text.
 * The script has nothing but the language: no files, no network, no clock but Date, a limit on its memory and its time.
 */
#ifndef DITTO_SCRIPT_H
#define DITTO_SCRIPT_H

#include <stddef.h>

typedef struct ditto_script ditto_script;

/** What a call gave: the function's text, or why it gave none. */
enum { DITTO_SCRIPT_OK = 0, DITTO_SCRIPT_THREW = 1, DITTO_SCRIPT_TIMED_OUT = 2 };

/**
 * An engine over [pack]: modules one after another, each a line `<name> <bytes>` and that many bytes of its source.
 * The pack is copied. Null where there is no memory for it. One thread at a time may use it, any thread.
 */
ditto_script *ditto_script_open(const char *pack, size_t size, size_t memory, size_t stack);

/**
 * Calls the global [function] that module [module] (read the first time) sets, with [argument], waiting out the promise
 * it may give. [out] is its text or the error's, UTF-8, [out_size] bytes, the engine's until the next call.
 */
int ditto_script_call(ditto_script *script, const char *module, const char *function, const char *argument, size_t argument_size, int milliseconds, const char **out, size_t *out_size);

void ditto_script_close(ditto_script *script);

#endif
