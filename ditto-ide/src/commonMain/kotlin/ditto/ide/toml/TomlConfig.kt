package ditto.ide.toml

import ditto.ide.schema.SchemaUri
import toolkit.files.FilePath

/** What a Taplo configuration says of a file's schema: [off], or the schema it names ([uri]; null where none). */
class TomlConfigSchema(val off: Boolean, val uri: SchemaUri?)

/**
 * What the nearest Taplo configuration says of [file]'s schema, as Taplo reads it; null where there is no configuration or
 * it cannot be read. Taplo is the Rust crate the JVM program carries; natively the host has not got it yet, so no
 * configuration is read (IDE-NATIVE-START).
 */
internal expect fun tomlConfigSchema(file: FilePath): TomlConfigSchema?
