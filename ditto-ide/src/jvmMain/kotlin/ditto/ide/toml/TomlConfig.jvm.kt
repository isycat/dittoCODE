package ditto.ide.toml

import toolkit.files.FilePath
import toolkit.files.path

internal actual fun tomlConfigSchema(file: FilePath): TomlConfigSchema? = TomlFormat.configSchema(file.path)
