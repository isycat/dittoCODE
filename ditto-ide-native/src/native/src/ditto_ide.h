/* dittoCODE's native IDE library called through C, for Kotlin/Native (c.rs). Texts are UTF-8, with their sizes in bytes. */
#ifndef DITTO_IDE_H
#define DITTO_IDE_H

#include <stddef.h>
#include <stdint.h>

/*
 * The first and last line (from 0) of each fold rust-analyzer finds in the Rust text, one after another, how many numbers in
 * count; NULL where the text is not UTF-8 or the folding failed. The caller gives them back to ditto_ide_free_lines.
 */
int32_t *ditto_ide_line_folds(const uint8_t *text, size_t size, size_t *count);

/*
 * The TOML text formatted by Taplo: '0' and the text, or '1' and why it could not be, its size in size; NULL where a text
 * is not UTF-8 or the formatter failed. path, and config with config_dir, may be NULL. Given back to ditto_ide_free_text.
 */
uint8_t *ditto_ide_format_toml(
    const uint8_t *text, size_t text_size, const uint8_t *path, size_t path_size, const uint8_t *indent, size_t indent_size,
    const uint8_t *config, size_t config_size, const uint8_t *config_dir, size_t config_dir_size, size_t *size);

/*
 * The schema a Taplo configuration gives the file at path: 'n' none, 'o' schemas off, 'u' and a URL, 'p' and a path, 'e'
 * and why the configuration could not be read; NULL where a text is not UTF-8. Given back to ditto_ide_free_text.
 */
uint8_t *ditto_ide_toml_schema(
    const uint8_t *path, size_t path_size, const uint8_t *config, size_t config_size, const uint8_t *config_dir, size_t config_dir_size, size_t *size);

/*
 * The SVG drawn by resvg, to fit width by height (0: as wide or tall as it is) and never larger than it is, density device
 * pixels to each of its own: '0', its width and height (floats), the picture's width and height in pixels (uint32), all
 * little-endian, and its pixels, premultiplied RGBA; or '1' and why it could not be drawn. NULL where the drawing failed.
 * directory, where the files it names are read, may be NULL. Given back to ditto_ide_free_text.
 */
uint8_t *ditto_ide_draw_svg(
    const uint8_t *data, size_t data_size, const uint8_t *directory, size_t directory_size, float width, float height, float density, size_t *size);

void ditto_ide_free_lines(int32_t *lines, size_t count);
void ditto_ide_free_text(uint8_t *text, size_t size);

#endif
