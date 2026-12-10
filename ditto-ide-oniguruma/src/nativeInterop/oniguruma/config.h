/* Oniguruma's configuration for the systems dittoCODE runs on: 64-bit Linux, macOS and Windows (mingw-w64). */
#define HAVE_STDINT_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_STDLIB_H 1
#define HAVE_STRING_H 1
#define HAVE_SYS_TYPES_H 1
#define HAVE_SYS_STAT_H 1
#define HAVE_MEMORY_H 1
#define STDC_HEADERS 1
#ifndef _WIN32
#define HAVE_UNISTD_H 1
#define HAVE_STRINGS_H 1
#define HAVE_SYS_TIME_H 1
#define HAVE_SYS_TIMES_H 1
#define HAVE_ALLOCA_H 1
#endif
#define HAVE_ALLOCA 1
#define SIZEOF_INT 4
#ifdef _WIN32
#define SIZEOF_LONG 4
#else
#define SIZEOF_LONG 8
#endif
#define SIZEOF_LONG_LONG 8
#define SIZEOF_VOIDP 8
